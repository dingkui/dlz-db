package com.dlz.db.wrapper;

import com.dlz.db.internal.util.ColumnNames;
import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.HashMap;

import java.util.Map;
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
        java.util.Set<String> previousSources = getPm().getBeanInputColumns();
        try {
            getPm().insertValues.clear();
            generatWithBean();
            java.util.Set<String> beanColumns = new java.util.HashSet<>(getPm().insertValues.keySet());
            beanColumns.removeIf(name -> ColumnNames.contains(explicit.keySet(),name));
            getPm().setBeanInputColumns(beanColumns);
            ColumnNames.putAll(getPm().insertValues,explicit);
            return getPm().jdbcSql();
        } finally {
            getPm().setBeanInputColumns(previousSources);
            getPm().insertValues.clear();
            ColumnNames.putAll(getPm().insertValues,explicit);
        }
    }
    @Override
    protected void wrapValues(List<Field> fields, T bean) {
        fields.forEach(field -> {
            Object value = FieldReflections.getValue(bean, field);
            final String columnName = PojoCache.getDbName(getTableName(),field);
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
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(),batchSize);
        if (valueBeans.isEmpty()) return result.build();
        if (valueBean != null || queryBean != null || !getPm().insertValues.isEmpty() || getPm().hasCustomIgnore())
            throw new com.dlz.db.exception.DbParameterException("批量插入不支持同时设置单条值或 ignore");
        IdInfo id = PojoCache.getIdInfo(getBeanClass());
        List<Field> fields = PojoCache.getBeanFields(getBeanClass()).stream()
                .filter(field -> id == null || id.getType() != IdType.AUTO || field != id.getField())
                .collect(Collectors.toList());
        if (id != null && id.getType() != IdType.AUTO)
            WrapperBuildUtil.fillAutoIds(getTableName(),id,valueBeans);
        List<Map<String,Object>> rows = new ArrayList<>();
        for (T bean : valueBeans) {
            Map<String,Object> row = new LinkedHashMap<>();
            for (Field field : fields) row.put(PojoCache.getDbName(getTableName(),field),FieldReflections.getValue(bean,field));
            rows.add(row);
        }
        return BatchWriteSupport.execute(getPm(),com.dlz.db.option.DbOperation.INSERT,
                fields.stream().map(PojoCache::getDbName).collect(Collectors.toList()),rows,null,batchSize);
    }
}
