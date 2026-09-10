package com.dlz.db.wrapper;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.option.point.context.NullFieldMode;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.UpdateNullFieldPoint;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.inf.IExecutorUDI;
import com.dlz.db.model.BatchResult;
import com.dlz.db.internal.para.AQuery;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.fn.DlzFn2;
import com.dlz.kit.json.JSONMap;
import lombok.extern.slf4j.Slf4j;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


/**
 * 构造单表的更新操作sql
 *
 * @author dingkui
 */
@Slf4j
public class TableUpdate extends AQuery<TableUpdate> implements IExecutorUDI {
    private static final long serialVersionUID = 8374167270612933157L;
    final Map<String, Object> updateSets = new LinkedHashMap<>();

    private DlzFn2<String, Object,Boolean> ignore;
    public TableUpdate(String tableName) {
        super(tableName);
    }

    private TableUpdate setByDbName(String paraName, Object value) {
        if (!PojoCache.isColumnExists(getTableName(),paraName)) {
            log.warn("column is not exists:" + getTableName() + "." + paraName);
            return this;
        }
        ColumnNames.put(updateSets, paraName, value);
        return this;
    }

    public TableUpdate set(String paraName, Object value) {
        return setByDbName(PojoCache.resolveColumn(getTableName(),paraName), value);
    }

    public <T> void set(DlzFn<T, ?> column, Object value) {
        setByDbName(PojoCache.fnName(getTableName(),column), value);
    }

    /**
     * 添加要更新的值集合
     *
     * @param setValues
     */
    public TableUpdate set(Map<String, Object> setValues) {
        setValues.forEach(this::set);
        return this;
    }
    /** 所有入口只保留最后赋值；构建时统一筛选，被忽略的字段不恢复旧值。 */
    Map<String, Object> valuesForBuild(DbOptions options) {
        UpdateNullFieldPoint point = options.getPointBindings()
                .single(UpdateNullFieldPoint.class);
        boolean includeNull = point != null && point.chooseUpdateNullFields(
                new CrudContext(DbOperation.UPDATE,
                        getTableName(), getEntityType(), options)) == NullFieldMode.INCLUDE;
        Map<String, Object> values = new LinkedHashMap<>();
        List<String> primaryKeys = updateSets.isEmpty() || ignore != null
                ? null : getTableInfo().getPrimaryKeys();
        com.dlz.db.internal.bean.IdInfo idInfo = updateSets.isEmpty() || ignore != null || getEntityType() == null
                ? null : PojoCache.getIdInfo(getEntityType());
        updateSets.forEach((name, value) -> {
            boolean skip = ignore != null ? ignore.apply(ColumnNames.normalize(name), value)
                    : value == null && !includeNull
                        || primaryKeys != null && ColumnNames.contains(primaryKeys,name)
                        || idInfo != null && ColumnNames.same(name,idInfo.getDbName());
            if (!skip) values.put(name, value);
        });
        return values;
    }

    /** 插件贡献仍受显式字段忽略规则限制。 */
    boolean hasCustomIgnore() { return ignore != null; }

    boolean ignoreContribution(String name, Object value) {
        if (ignore != null) return ignore.apply(ColumnNames.normalize(name),value);
        if (getTableInfo().getPrimaryKeys().stream().anyMatch(key -> ColumnNames.same(key,name))) return true;
        com.dlz.db.internal.bean.IdInfo id = getEntityType() == null ? null : PojoCache.getIdInfo(getEntityType());
        return id != null && ColumnNames.same(id.getDbName(),name);
    }

    /** 回调字段名统一去引号并转小写，SQL 仍保留实际输入名称。 */
    public TableUpdate ignore(DlzFn2<String, Object,Boolean> ignore) {
        this.ignore = ignore;
        return this;
    }

    @Override
    public TableUpdate me() {
        return this;
    }

    @Override
    public String getSql() {
        return WrapperBuildUtil.MAKER_SQL_UPDATE;
    }
    public BatchResult batch(List<JSONMap> valueBeans) {
        return batch(valueBeans, 1000);
    }

    public BatchResult batch(List<JSONMap> valueBeans, int batchSize) {
        return DBHolder.withOptions(this, DbOperation.UPDATE, true,
                () -> batchInScope(valueBeans, batchSize));
    }

    private BatchResult batchInScope(List<JSONMap> valueBeans, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(),batchSize);
        if (valueBeans.isEmpty()) return result.build();
        if (ignore != null) throw new DbParameterException("批量更新不支持单条 ignore");
        String id = getTableInfo().requireSinglePrimaryKey().getDbName();
        List<Map<String,Object>> rows = new java.util.ArrayList<>();
        for (JSONMap row : valueBeans) rows.add(BatchWriteSupport.normalize(getTableName(),row));
        return BatchWriteSupport.execute(this,DbOperation.UPDATE,
                new java.util.ArrayList<>(PojoCache.getTableColumnsInfo(getTableName()).keySet()),rows,id,batchSize);
    }
}
