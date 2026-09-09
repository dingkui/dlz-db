package com.dlz.db.wrapper;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import com.dlz.db.option.DbOptions;
import com.dlz.db.core.anno.IdType;
import com.dlz.db.internal.inf.IExecutorUDI;
import com.dlz.db.model.BatchResult;
import com.dlz.db.internal.para.AParaPojo;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.bean.IdInfo;
import com.dlz.kit.fn.DlzFn2;
import com.dlz.kit.util.system.FieldReflections;

import java.lang.reflect.Field;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 插入语句生成器
 *
 * @author dk
 */
public class PojoInsert<T> extends AParaPojo<T, TableInsert> implements IExecutorUDI {
    public PojoInsert(Class<T> valueBean) {
        super(valueBean);
        setPm(new TableInsert(getTableName()));
    }

    /** 自动字段只参与本次构建，预览或执行后仍可更换 Bean。 */
    @Override public com.dlz.db.internal.items.JdbcItem jdbcSql() {
        Map<String, Object> explicit = new HashMap<>(getPm().insertValues);
        try {
            getPm().insertValues.clear();
            generatWithBean();
            getPm().insertValues.putAll(explicit);
            return getPm().jdbcSql();
        } finally {
            getPm().insertValues.clear();
            getPm().insertValues.putAll(explicit);
        }
    }
    @Override
    protected void wrapValues(List<Field> fields, T bean) {
        fields.forEach(field -> {
            Object value = FieldReflections.getValue(bean, field);
            final String columnName = PojoCache.getDbName(field);
            getPm().value(columnName, value);
        });
    }

    public PojoInsert<T> value(T value) {
        this.valueBean = value;
        return this;
    }
    public PojoInsert<T> ignore(DlzFn2<String, Object,Boolean> ignore) {
        getPm().ignore(ignore);
        return this;
    }

    public BatchResult batch(List<T> valueBeans) {
        return batch(valueBeans, 1000);
    }

    public BatchResult batch(List<T> valueBeans, int batchSize) {
        return com.dlz.db.internal.holder.DBHolder.withOptions(this, com.dlz.db.option.DbOperation.INSERT, true,
                () -> batchInScope(valueBeans, batchSize));
    }

    private BatchResult batchInScope(List<T> valueBeans, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(), batchSize);
        if (valueBeans.isEmpty()) {
            return result.build();
        }
        final Class<T> beanClass = getBeanClass();
        String dbName = PojoCache.getTableName(beanClass);
        final IdInfo idInfo = PojoCache.getIdInfo(beanClass);
        final Field idField = idInfo == null ? null : idInfo.getField();
        final boolean databaseAutoId = idInfo != null && idInfo.getType() == IdType.AUTO;
        final boolean generateId = idInfo != null && idInfo.getType() != IdType.AUTO;

        final List<Field> fields = PojoCache.getBeanFields(beanClass)
                .stream()
                .filter(field -> !databaseAutoId || idField != field)
                .collect(Collectors.toList());
        final DbOptions options = WrapperBuildUtil.batchInsertOptions(getPm());
        final List<String> columns = fields.stream().map(PojoCache::getDbName).collect(Collectors.toList());

        for (int start = 0; start < valueBeans.size(); start += batchSize) {
            int end = Math.min(valueBeans.size(), start + batchSize);
            final List<T> items = valueBeans.subList(start, end);
            try {
                if (generateId) {
                    WrapperBuildUtil.fillAutoIds(dbName, idInfo, items);
                }
                List<Map<String, Object>> rows = new ArrayList<>(items.size());
                for (T value : items) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (Field field : fields) {
                        Object item = FieldReflections.getValue(value, field);
                        if (item != null) row.put(PojoCache.getDbName(field), item);
                    }
                    rows.add(row);
                }
                result.completed(start, WrapperBuildUtil.executeBatchInsert(dbName, beanClass, columns, rows, options));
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
