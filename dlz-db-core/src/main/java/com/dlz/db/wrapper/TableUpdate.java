package com.dlz.db.wrapper;

import com.dlz.db.option.point.context.NullFieldMode;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.UpdateNullFieldPoint;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;
import com.dlz.db.internal.items.JdbcItem;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.inf.IExecutorUDI;
import com.dlz.db.model.BatchResult;
import com.dlz.db.internal.para.AQuery;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.bean.ColumnInfo;
import com.dlz.db.internal.bean.TableInfo;
import com.dlz.db.util.SqlUtil;
import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.fn.DlzFn2;
import com.dlz.kit.json.JSONMap;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;


/**
 * 构造单表的更新操作sql
 *
 * @author dingkui
 */
@Slf4j
public class TableUpdate extends AQuery<TableUpdate> implements IExecutorUDI {
    private static final long serialVersionUID = 8374167270612933157L;
    final Map<String, Object> updateSets = new HashMap<>();

    private DlzFn2<String, Object,Boolean> ignore;
    public TableUpdate(String tableName) {
        super(tableName);
    }

    private TableUpdate setByDbName(String paraName, Object value) {
        if (!PojoCache.isColumnExists(getTableName(),paraName)) {
            log.warn("column is not exists:" + getTableName() + "." + paraName);
            return this;
        }
        updateSets.put(paraName, value);
        return this;
    }

    public TableUpdate set(String paraName, Object value) {
        return setByDbName(PojoCache.getDbName(paraName), value);
    }

    public <T> void set(DlzFn<T, ?> column, Object value) {
        setByDbName(PojoCache.fnName(column), value);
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
        Map<String, Object> values = new HashMap<>();
        List<String> primaryKeys = updateSets.isEmpty() || ignore != null
                ? null : getTableInfo().getPrimaryKeys();
        com.dlz.db.internal.bean.IdInfo idInfo = updateSets.isEmpty() || ignore != null || getEntityType() == null
                ? null : PojoCache.getIdInfo(getEntityType());
        updateSets.forEach((name, value) -> {
            boolean skip = ignore != null ? ignore.apply(name, value)
                    : value == null && !includeNull
                        || primaryKeys != null && primaryKeys.contains(name)
                        || idInfo != null && name.equals(idInfo.getDbName());
            if (!skip) values.put(name, value);
        });
        return values;
    }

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
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(), batchSize);
        if (valueBeans.isEmpty()) {
            return result.build();
        }
        final String tableName = getTableName();
        final TableInfo tableInfo = getTableInfo();
        final ColumnInfo idColumn = tableInfo.requireSinglePrimaryKey();
        final String idFieldName = idColumn.getFieldName();
        final String idDbName = idColumn.getDbName();
        valueBeans.forEach(valueBean -> {
            final Object o = valueBean.get(idFieldName);
            if (o == null) throw new DbParameterException("id must not be null");
        });
        final HashMap<String, Integer> dbColumns = PojoCache.getTableColumnsInfo(tableName);
        final HashMap<String, Integer> sqlColumns = new LinkedHashMap<>(dbColumns.size());
        final HashMap<String, Integer> fields = new LinkedHashMap<>(dbColumns.size());
        for (ColumnInfo column : tableInfo.getColumnInfos()) {
            Integer type = dbColumns.get(column.getDbName());
            if (type != null) {
                sqlColumns.put(column.getDbName(), type);
                fields.put(column.getFieldName(), type);
            }
        }
        final JdbcItem filter = WrapperBuildUtil.buildBatchWhere(this);
        String sql = WrapperBuildUtil.buildUpdateSql(tableName, sqlColumns, idDbName) + filter.sql;
        com.dlz.db.option.LogicDeleteOption logicDelete = DBHolder.effectiveOptions(this, DbOperation.UPDATE)
                .get(com.dlz.db.option.LogicDeleteOption.class);
        final String logicDeleteField = logicDelete == null ? null : logicDelete.getLogicDeleteField(tableName);

        for (int start = 0; start < valueBeans.size(); start += batchSize) {
            int end = Math.min(valueBeans.size(), start + batchSize);
            final List<JSONMap> items = valueBeans.subList(start, end);
            try {
                List<Object[]> paramValues = items.stream()
                        .map(value -> {
                            if (logicDeleteField != null && value.get(logicDeleteField) == null) {
                                value.set(logicDeleteField, 0);
                            }
                            return WrapperBuildUtil.appendBatchWhere(
                                    WrapperBuildUtil.buildUpdateParams(value, fields, idFieldName), filter);
                        })
                        .collect(Collectors.toList());
                result.completed(start, DBHolder.getSqlExecutor().batch(sql, paramValues));
                if (!paramValues.isEmpty()) {
                    log.info(SqlUtil.getRunSqlByJdbc(sql, paramValues.get(0)).trim());
                }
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
