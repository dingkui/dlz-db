package com.dlz.db.wrapper;

import com.dlz.db.internal.util.ColumnNames;
import java.util.List;
import java.util.ArrayList;
import com.dlz.db.option.point.context.NullFieldMode;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.InsertNullFieldPoint;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;
import com.dlz.db.internal.inf.IExecutorInsert;
import com.dlz.db.model.BatchResult;
import com.dlz.db.internal.para.AParaTable;
import com.dlz.db.internal.holder.PojoCache;

import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.fn.DlzFn2;
import com.dlz.kit.json.JSONMap;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

/**
 * 构造单表的添加操作sql
 *
 * @author dingkui
 */
@Slf4j
public class TableInsert extends AParaTable implements IExecutorInsert {
    private static final long serialVersionUID = 8374167270612933157L;
    public final Map<String, Object> insertValues = new HashMap<>();
    private DlzFn2<String, Object, Boolean> ignore;
    public TableInsert(String tableName) {
        super(tableName);
    }

    @Override
    public String getSql() {
        return WrapperBuildUtil.MAKER_SQL_INSERT;
    }

    public <T> void value(DlzFn<T, ?> column, Object value) {
        value(PojoCache.fnName(getTableName(),column), value);
    }

    public TableInsert value(String key, Object value) {
        String paraName = PojoCache.resolveColumn(getTableName(),key);
        if (!PojoCache.isColumnExists(getTableName(), paraName)) {
            log.warn("column is not exists:" + getTableName() + "." + paraName);
            return this;
        }
        ColumnNames.put(insertValues, paraName, value);
        return this;
    }

    public TableInsert value(Map<String, Object> values) {
        for (String str : values.keySet()) {
            value(str, values.get(str));
        }
        return this;
    }

    /** 原始空值保留到构建时，再按有效 Option 或显式 ignore 筛选。 */
    Map<String, Object> valuesForBuild(DbOptions options) {
        InsertNullFieldPoint point = options.getPointBindings()
                .single(InsertNullFieldPoint.class);
        boolean includeNull = point != null && point.chooseInsertNullFields(
                new CrudContext(DbOperation.INSERT,
                        getTableName(), getEntityType(), options)) == NullFieldMode.INCLUDE;
        Map<String, Object> values = new HashMap<>();
        ColumnNames.copy(insertValues).forEach((name, value) -> {
            if (!(ignore != null ? ignore.apply(ColumnNames.normalize(name), value) : value == null && !includeNull)) {
                values.put(name, value);
            }
        });
        return values;
    }

    /** 插件贡献仍受显式字段忽略规则限制。 */
    boolean hasCustomIgnore() { return ignore != null; }

    boolean ignoreContribution(String name, Object value) {
        return ignore != null && ignore.apply(ColumnNames.normalize(name),value);
    }

    /** 回调字段名统一去引号并转小写，SQL 仍保留实际输入名称。 */
    public TableInsert ignore(DlzFn2<String, Object, Boolean> ignore) {
        this.ignore = ignore;
        return this;
    }
    public BatchResult batch(List<JSONMap> valueBeans) {
        return batch(valueBeans, 1000);
    }

    public BatchResult batch(List<JSONMap> valueBeans, int batchSize) {
        return com.dlz.db.internal.holder.DBHolder.withOptions(this, DbOperation.INSERT, true,
                () -> batchInScope(valueBeans, batchSize));
    }

    private BatchResult batchInScope(List<JSONMap> valueBeans, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(),batchSize);
        if (valueBeans.isEmpty()) return result.build();
        if (ignore != null || !insertValues.isEmpty())
            throw new com.dlz.db.exception.DbParameterException("批量插入不支持同时设置单条值或 ignore");
        List<Map<String,Object>> rows = new ArrayList<>();
        for (JSONMap row : valueBeans) rows.add(BatchWriteSupport.normalize(getTableName(),row));
        return BatchWriteSupport.execute(this,DbOperation.INSERT,
                new ArrayList<>(PojoCache.getTableColumnsInfo(getTableName()).keySet()),rows,null,batchSize);
    }
}
