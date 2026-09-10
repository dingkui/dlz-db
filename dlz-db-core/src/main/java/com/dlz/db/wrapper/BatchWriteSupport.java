package com.dlz.db.wrapper;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.mapper.dbtype.TableColumnMapper;
import com.dlz.db.internal.para.AParaTable;
import com.dlz.db.model.BatchResult;
import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;

import java.util.*;

/** 固定列批处理共用字段贡献；全部行准备完成后才提交第一批 SQL。 */
final class BatchWriteSupport {
    private BatchWriteSupport() {}

    static Map<String,Object> normalize(String table, Map<String,Object> source) {
        if (source == null) throw new DbParameterException("批量数据行不能为空");
        Map<String,Object> result = new LinkedHashMap<>();
        source.forEach((name,value) -> {
            Map<String,Integer> metadata = PojoCache.getTableColumnsInfo(table);
            String column = PojoCache.resolveColumn(table,name);
            if (metadata.containsKey(ColumnNames.normalize(column))) ColumnNames.put(result,column,value);
        });
        return result;
    }

    static BatchResult execute(AParaTable<?> maker, DbOperation operation, List<String> baseColumns,
                                List<Map<String,Object>> inputs, String idColumn, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(inputs.size(),batchSize);
        if (inputs.isEmpty()) return result.build();
        DbOptions options = DBHolder.effectiveOptions(maker,operation);
        for (DbOption option : options.asList()) {
            boolean supported = operation == DbOperation.INSERT ? option instanceof InsertFieldPoint
                    : option instanceof WherePoint || option instanceof UpdateFieldPoint;
            supported = supported || option instanceof WriteValidationPoint || option instanceof AfterExecutionPoint;
            if (!supported || option instanceof InsertNullFieldPoint || option instanceof UpdateNullFieldPoint)
                throw new DbParameterException("固定列批处理不支持此选项：" + option.key());
        }
        String table = maker.getTableName();
        Map<String,Integer> metadata = PojoCache.getTableColumnsInfo(table);
        if (idColumn != null) idColumn = ColumnNames.normalize(idColumn);
        List<Map<String,Object>> normalized = new ArrayList<>();
        for (Map<String,Object> row : inputs) normalized.add(normalize(table,row));
        inputs = normalized;
        LinkedHashMap<String,Integer> columns = new LinkedHashMap<>();
        for (String raw : baseColumns) {
            String name = ColumnNames.normalize(raw);
            if (!name.equals(idColumn)) columns.put(name,metadata.get(name));
        }
        Map<String,String> sqlNames=new LinkedHashMap<>();
        for (String name:columns.keySet()) sqlNames.put(name,PojoCache.metadataColumn(table,name));
        if (idColumn!=null) sqlNames.put(idColumn,PojoCache.metadataColumn(table,idColumn));
        List<Map<String,Object>> rows = new ArrayList<>();
        List<FieldContext> snapshots = new ArrayList<>();
        Set<String> previousSources = maker.getBeanInputColumns();
        try {
            for (Map<String,Object> input : inputs) {
                if (idColumn != null && input.get(ColumnNames.key(input,idColumn)) == null) throw new DbParameterException("批量更新主键不能为空");
                maker.setBeanInputColumns(maker.getEntityType() == null ? Collections.emptySet() : input.keySet());
                Map<String,Object> values = new LinkedHashMap<>(input);
                if (idColumn != null) {
                    String inputId=ColumnNames.key(input,idColumn);
                    sqlNames.put(idColumn,inputId);
                    values.remove(ColumnNames.key(values,idColumn));
                }
                if (maker.getEntityType() != null) values.values().removeIf(Objects::isNull);
                if (values.isEmpty()) throw new DbParameterException("批量写入业务字段未设置");
                FieldContext snapshot=WrapperBuildUtil.completeFields(maker,operation,input,values,options);
                for (Map.Entry<String,Object> field:values.entrySet()) {
                    if (snapshot.getWriteSources().get(ColumnNames.normalize(field.getKey()))==FieldSource.OPTION
                            && field.getValue() instanceof String && ((String)field.getValue()).startsWith("sql:"))
                        throw new DbParameterException("批量字段贡献只支持绑定值，不支持 SQL 表达式："+field.getKey());
                }
                snapshots.add(snapshot);
                for (String raw:values.keySet()) {
                    String name=ColumnNames.normalize(raw);
                    columns.putIfAbsent(name,metadata.get(name));
                    sqlNames.put(name,raw);
                }
                rows.add(ColumnNames.normalized(values));
            }
        } finally { maker.setBeanInputColumns(previousSources); }
        JdbcItem filter = operation == DbOperation.UPDATE
                ? WrapperBuildUtil.buildBatchWhere((TableUpdate)maker) : new JdbcItem("",new Object[0]);
        LinkedHashMap<String,Integer> sqlColumns=new LinkedHashMap<>();
        columns.forEach((name,type)->sqlColumns.put(sqlNames.get(name),type));
        String sql = operation == DbOperation.INSERT ? WrapperBuildUtil.buildInsertSql(table,sqlColumns)
                : WrapperBuildUtil.buildUpdateSql(table,sqlColumns,sqlNames.get(idColumn)) + filter.sql;
        List<Object[]> parameters = new ArrayList<>();
        for (int rowIndex=0;rowIndex<rows.size();rowIndex++) {
            Map<String,Object> row = rows.get(rowIndex);
            FieldContext snapshot = snapshots.get(rowIndex);
            Map<String,FieldSource> sources = new LinkedHashMap<>(snapshot.getWriteSources());
            for (String column : columns.keySet()) {
                if (!row.containsKey(column)) {
                    row.put(column,null);
                    sources.put(column,FieldSource.IMPLICIT_NULL);
                }
            }
            WrapperBuildUtil.validateFields(new FieldContext(operation,operation,table,maker.getEntityType(),
                    options,snapshot.getWhereColumns(),snapshot.getInputValues(),row,snapshot.getInputSources(),sources));
            Object[] values = new Object[columns.size() + (idColumn == null ? 0 : 1)];
            int index=0;
            for (Map.Entry<String,Integer> column : columns.entrySet())
                values[index++] = TableColumnMapper.cover(column.getValue(),row.get(column.getKey()));
            if (idColumn != null) values[index] = TableColumnMapper.cover(metadata.get(idColumn),snapshots.get(rowIndex).getInputValues().get(idColumn));
            parameters.add(WrapperBuildUtil.appendBatchWhere(values,filter));
        }
        for (int start=0;start<parameters.size();start+=batchSize) {
            try {
                result.completed(start,DBHolder.getSqlExecutor().batch(sql,
                        parameters.subList(start,Math.min(parameters.size(),start+batchSize))));
                if (result.hasFailure()) break;
            } catch (Exception failure) {
                result.failed(start,failure);
                break;
            }
        }
        BatchResult completed = result.build();
        DBHolder.afterBatch(maker,completed);
        return completed;
    }
}
