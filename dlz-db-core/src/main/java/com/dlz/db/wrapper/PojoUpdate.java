package com.dlz.db.wrapper;

import com.dlz.db.internal.util.ColumnNames;
import java.util.LinkedHashMap;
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
        Map<String, Object> explicit = new LinkedHashMap<>(getPm().updateSets);
        java.util.Set<String> previousSources = getPm().getBeanInputColumns();
        com.dlz.db.internal.condition.Condition where = getPm().where();
        try {
            getPm().updateSets.clear();
            getPm().where(where);
            generatWithBean();
            java.util.Set<String> beanColumns = new java.util.HashSet<>(getPm().updateSets.keySet());
            beanColumns.removeIf(name -> ColumnNames.contains(explicit.keySet(),name));
            getPm().setBeanInputColumns(beanColumns);
            ColumnNames.putAll(getPm().updateSets,explicit);
            return getPm().jdbcSql();
        } finally {
            getPm().setBeanInputColumns(previousSources);
            getPm().updateSets.clear();
            ColumnNames.putAll(getPm().updateSets,explicit);
            getPm().where(where);
        }
    }
    @Override
    protected void wrapValues(List<Field> fields, T bean) {
        for (Field field : fields) {
            getPm().set(PojoCache.getDbName(getTableName(),field), FieldReflections.getValue(bean, field));
        }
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
        return DBHolder.withOptions(this, com.dlz.db.option.DbOperation.UPDATE, true,
                () -> batchInScope(valueBeans, batchSize));
    }

    private BatchResult batchInScope(List<T> valueBeans, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(),batchSize);
        if (valueBeans.isEmpty()) return result.build();
        if (valueBean != null || queryBean != null || getPm().hasCustomIgnore())
            throw new DbParameterException("批量更新不支持同时设置 Bean 值、Bean 条件或 ignore");
        IdInfo id = PojoCache.getIdInfo(getBeanClass());
        if (id == null) throw new DbParameterException("未找到主键字段：" + getTableName());
        List<Field> fields = PojoCache.getBeanFields(getBeanClass());
        List<Map<String,Object>> rows = new java.util.ArrayList<>();
        for (T bean : valueBeans) {
            Map<String,Object> row = new LinkedHashMap<>();
            for (Field field : fields) row.put(PojoCache.getDbName(getTableName(),field),FieldReflections.getValue(bean,field));
            rows.add(row);
        }
        return BatchWriteSupport.execute(getPm(),com.dlz.db.option.DbOperation.UPDATE,
                fields.stream().map(PojoCache::getDbName).collect(Collectors.toList()),rows,id.getDbName(),batchSize);
    }
}
