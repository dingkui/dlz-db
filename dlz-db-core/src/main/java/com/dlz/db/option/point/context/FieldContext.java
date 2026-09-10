package com.dlz.db.option.point.context;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;
import java.util.*;

/** 字段聚合快照：原始输入和最终待写入值分开保存，容器均只读。 */
public final class FieldContext extends CrudContext {
    private final DbOperation sqlOperation;
    private final List<String> fieldNames;
    private final Map<String,Object> inputValues, writeValues;
    private final Map<String,FieldSource> inputSources, writeSources;

    /** 保留原字段列表构造方式，框架接线使用带值快照的构造器。 */
    public FieldContext(DbOperation operation, String tableName, Class<?> entityType, List<String> fieldNames) {
        super(operation,tableName,entityType,null);
        sqlOperation = operation;
        this.fieldNames = fieldNames == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(fieldNames));
        inputValues = writeValues = Collections.emptyMap();
        inputSources = writeSources = Collections.emptyMap();
    }

    public FieldContext(DbOperation operation, DbOperation sqlOperation, String tableName, Class<?> entityType,
                        DbOptions options, Set<String> whereColumns, Map<String,Object> inputValues,
                        Map<String,Object> writeValues, Map<String,FieldSource> inputSources,
                        Map<String,FieldSource> writeSources) {
        this(operation,sqlOperation,tableName,entityType,options,whereColumns,inputValues,writeValues,
                inputSources,writeSources,Collections.emptySet());
    }

    public FieldContext(DbOperation operation, DbOperation sqlOperation, String tableName, Class<?> entityType,
                        DbOptions options, Set<String> whereColumns, Map<String,Object> inputValues,
                        Map<String,Object> writeValues, Map<String,FieldSource> inputSources,
                        Map<String,FieldSource> writeSources, Set<String> equalityColumns) {
        super(operation,tableName,entityType,options,whereColumns,inputValues,equalityColumns);
        this.sqlOperation = sqlOperation;
        this.inputValues = readonly(inputValues);
        this.writeValues = readonly(writeValues);
        this.inputSources = readonly(inputSources);
        this.writeSources = readonly(writeSources);
        fieldNames = Collections.unmodifiableList(new ArrayList<>(this.writeValues.keySet()));
    }

    private static <T> Map<String,T> readonly(Map<String,T> values) {
        return Collections.unmodifiableMap(ColumnNames.normalized(values));
    }

    public DbOperation getSqlOperation() { return sqlOperation; }
    public List<String> getFieldNames() { return fieldNames; }
    public Map<String,Object> getInputValues() { return inputValues; }
    public Map<String,Object> getWriteValues() { return writeValues; }
    public Map<String,FieldSource> getInputSources() { return inputSources; }
    public Map<String,FieldSource> getWriteSources() { return writeSources; }
}
