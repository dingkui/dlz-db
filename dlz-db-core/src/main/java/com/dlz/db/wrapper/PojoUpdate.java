package com.dlz.db.wrapper;

import java.util.HashMap;
import java.util.Map;
import com.dlz.db.internal.items.JdbcItem;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.inf.ICondAddByLambda;
import com.dlz.db.internal.inf.IExecutorUDI;
import com.dlz.db.internal.inf.ISqlQuery;
import com.dlz.db.model.BatchResult;
import com.dlz.db.internal.para.APojoQuery;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.bean.IdInfo;
import com.dlz.kit.exception.ValidateException;
import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.fn.DlzFn2;
import com.dlz.kit.util.system.FieldReflections;

import java.lang.reflect.Field;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 更新语句生成器
 *
 * @author dk
 *
 */
public class PojoUpdate<T> extends APojoQuery<PojoUpdate<T>, T, TableUpdate> implements
        ISqlQuery<PojoUpdate<T>>,
        ICondAddByLambda<PojoUpdate<T>, T>,
        IExecutorUDI {

    public PojoUpdate(Class<T> beanClass) {
        super(beanClass);

        setPm(new TableUpdate(getTableName()));
    }

    /** 保留显式 SET/WHERE，Bean 产生的字段和条件只用于当前 SQL。 */
    @Override public JdbcItem jdbcSql() {
        Map<String, Object> explicit = new HashMap<>(getPm().updateSets);
        Map<String, Object> mapped = new HashMap<>(getPm().mappedValues);
        com.dlz.db.internal.condition.Condition where = getPm().where();
        try {
            getPm().updateSets.clear();
            getPm().mappedValues.clear();
            getPm().where(where);
            generatWithBean();
            // Bean 自动字段让位于直接赋值，随后恢复调用者的 Map 值。
            getPm().mappedValues.keySet().removeAll(explicit.keySet());
            getPm().updateSets.putAll(explicit);
            getPm().mappedValues.putAll(mapped);
            return getPm().jdbcSql();
        } finally {
            getPm().updateSets.clear();
            getPm().mappedValues.clear();
            getPm().updateSets.putAll(explicit);
            getPm().mappedValues.putAll(mapped);
            getPm().where(where);
        }
    }
    @Override
    protected void wrapValues(List<Field> fields, T bean) {
        Map<String, Object> values = new HashMap<>();
        for (Field field : fields) {
            values.put(PojoCache.getDbName(field), FieldReflections.getValue(bean, field));
        }
        getPm().set(values);
    }


    public PojoUpdate<T> set(DlzFn<T, ?> column, Object value) {
        getPm().set(column, value);
        return this;
    }
    public PojoUpdate<T> set(String column, Object value) {
        getPm().set(column, value);
        return this;
    }

    public PojoUpdate<T> set(T bean) {
        this.valueBean = bean;
        return this;
    }

    /**
     * 以原生 SQL 片段更新字段，形如 "col = expr"。
     * 内部等价于 {@code set(col, "sql:" + expr)}，复用 sql: 前缀分支。
     * <p>⚠️ expr 为原生 SQL，严禁拼接外部输入。
     * <pre>
     *   .setSql("score = score + 10")
     *   .setSql("view_count = view_count + 1")
     * </pre>
     */
    public PojoUpdate<T> setSql(String sqlFragment) {
        if (sqlFragment == null || sqlFragment.trim().isEmpty()) {
            return this;
        }
        int eq = sqlFragment.indexOf('=');
        if (eq <= 0) {
            throw new ValidateException("setSql 需要 'col = expr' 形式: " + sqlFragment);
        }
        String col = sqlFragment.substring(0, eq).trim();
        String expr = sqlFragment.substring(eq + 1).trim();
        getPm().set(col, "sql:" + expr);
        return this;
    }

    public PojoUpdate<T> ignore(DlzFn2<String, Object,Boolean> ignore) {
        getPm().ignore(ignore);
        return this;
    }



    @Override
    public PojoUpdate<T> me() {
        return this;
    }

    public BatchResult batch(List<T> valueBeans) {
        return batch(valueBeans, 1000);
    }

    public BatchResult batch(List<T> valueBeans, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(), batchSize);
        if (valueBeans.isEmpty()) {
            return result.build();
        }
        final Class<T> beanClass = getBeanClass();
        String dbName = PojoCache.getTableName(beanClass);
        final IdInfo idInfo = PojoCache.getIdInfo(beanClass);
        final List<Field> fields = PojoCache.getBeanFields(beanClass);
        if(idInfo==null){
            throw new DbParameterException("未找到主键字段:"+dbName);
        }
        valueBeans.forEach(bean -> {
            Object id = idInfo.getValue(bean);
            if(id==null){
                throw new DbParameterException("未设置主键值，无法更新");
            }
        });
        if (valueBean != null || queryBean != null) {
            throw new DbParameterException("批量更新不支持同时设置 Bean 值或 Bean 条件，请显式指定 WHERE");
        }
        final JdbcItem filter = WrapperBuildUtil.buildBatchWhere(getPm());
        String sql = WrapperBuildUtil.buildUpdateSql(dbName, fields, idInfo.getDbName()) + filter.sql;
        for (int start = 0; start < valueBeans.size(); start += batchSize) {
            int end = Math.min(valueBeans.size(), start + batchSize);
            final List<T> items = valueBeans.subList(start, end);
            try {
                List<Object[]> paramValues = items.stream()
                        .map(value -> WrapperBuildUtil.appendBatchWhere(
                                WrapperBuildUtil.buildUpdateParams(value, fields, idInfo.getField()), filter))
                        .collect(Collectors.toList());
                result.completed(start, DBHolder.getSqlExecutor().batch(sql, paramValues));
                if (result.hasFailure()) {
                    break;
                }
            } catch (Exception cause) {
                result.failed(start, cause);
                break;
            }
        }
        return result.build();
    }
}
