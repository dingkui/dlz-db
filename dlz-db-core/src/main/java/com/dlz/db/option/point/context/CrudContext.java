package com.dlz.db.option.point.context;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;


/** CRUD 构建阶段的不可变上下文。 */
public class CrudContext extends OperationContext {
    private final DbOperation operation;
    private final String tableName;
    private final Class<?> entityType;
    private final DbOptions options;
    private final Set<String> whereColumns, equalityColumns;
    private final Map<String,Object> inputValues;

    public CrudContext(DbOperation operation, String tableName, Class<?> entityType, DbOptions options) {
        this(operation, tableName, entityType, options, null);
    }

    public CrudContext(DbOperation operation, String tableName, Class<?> entityType, DbOptions options,
                       Set<String> whereColumns) {
        this(operation,tableName,entityType,options,whereColumns,null,null);
    }

    public CrudContext(DbOperation operation, String tableName, Class<?> entityType, DbOptions options,
                       Set<String> whereColumns, Map<String,Object> inputValues, Set<String> equalityColumns) {
        if (operation == null) throw new IllegalArgumentException("operation must not be null");
        if (tableName == null || tableName.trim().isEmpty()) throw new IllegalArgumentException("tableName must not be empty");
        this.operation = operation;
        this.tableName = tableName;
        this.entityType = entityType;
        this.options = options == null ? DbOptions.resolve(operation) : options;
        this.inputValues = inputValues==null ? Collections.emptyMap()
                : Collections.unmodifiableMap(ColumnNames.normalized(inputValues));
        this.equalityColumns = equalityColumns==null ? Collections.emptySet()
                : Collections.unmodifiableSet(new HashSet<>(equalityColumns));
        this.whereColumns = whereColumns == null ? Collections.emptySet()
                : Collections.unmodifiableSet(new HashSet<>(whereColumns));
    }

    public DbOperation getOperation() { return operation; }
    public String getTableName() { return tableName; }
    public Class<?> getEntityType() { return entityType; }
    public DbOptions getOptions() { return options; }
    /** 写入构建前的输入；查询和无输入上下文返回空 Map。 */
    public Map<String,Object> getInputValues() { return inputValues; }
    /** 条件树确认始终成立的非 NULL 等值列；列名去引号后为小写，不推断原生 SQL 或 OR 分支。 */
    public Set<String> getEqualityColumns() { return equalityColumns; }

    /** 调用方已在 WHERE 中声明的顶层条件列比较名；列名去引号后为小写，用于避免重复注入。 */
    public Set<String> getWhereColumns() { return whereColumns; }
}
