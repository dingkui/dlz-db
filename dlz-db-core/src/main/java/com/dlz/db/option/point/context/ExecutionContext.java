package com.dlz.db.option.point.context;

import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;
import com.dlz.db.model.BatchResult;

/** 本次写入的只读结果；批量结果包含已知行数、未知行数与部分失败信息。 */
public final class ExecutionContext extends CrudContext {
    private final DbOperation sqlOperation;
    private final FieldContext write;
    private final Long affectedRows, generatedKey;
    private final BatchResult batchResult;

    public ExecutionContext(DbOperation operation, DbOperation sqlOperation, String table, Class<?> entityType,
                            DbOptions options, FieldContext write, Long affectedRows, Long generatedKey,
                            BatchResult batchResult) {
        super(operation,table,entityType,options);
        this.sqlOperation=sqlOperation;
        this.write=write;
        this.affectedRows=affectedRows;
        this.generatedKey=generatedKey;
        this.batchResult=batchResult;
    }
    public DbOperation getSqlOperation() { return sqlOperation; }
    /** 单条写入快照；批量操作不以最后一行冒充整个批次，返回 null。 */
    public FieldContext getWrite() { return write; }
    /** 普通单条写入为实际影响行数；生成主键接口未返回行数时为 null。 */
    public Long getAffectedRows() { return affectedRows; }
    public Long getGeneratedKey() { return generatedKey; }
    public BatchResult getBatchResult() { return batchResult; }
}
