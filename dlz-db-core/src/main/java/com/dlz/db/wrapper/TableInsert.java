package com.dlz.db.wrapper;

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
import com.dlz.db.util.DbConvertUtil;
import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.fn.DlzFn2;
import com.dlz.kit.json.JSONMap;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.LinkedHashMap;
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
        value(PojoCache.fnName(column), value);
    }

    public TableInsert value(String key, Object value) {
        String paraName = DbConvertUtil.toDbName(key);
        if (!PojoCache.isColumnExists(getTableName(), paraName)) {
            log.warn("column is not exists:" + getTableName() + "." + paraName);
            return this;
        }
        insertValues.put(paraName, value);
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
        insertValues.forEach((name, value) -> {
            if (!(ignore != null ? ignore.apply(name, value) : value == null && !includeNull)) {
                values.put(name, value);
            }
        });
        return values;
    }

    public TableInsert ignore(DlzFn2<String, Object, Boolean> ignore) {
        this.ignore = ignore;
        return this;
    }
    public BatchResult batch(List<JSONMap> valueBeans) {
        return batch(valueBeans, 1000);
    }

    public BatchResult batch(List<JSONMap> valueBeans, int batchSize) {
        return com.dlz.db.internal.holder.DBHolder.withOptions(this, com.dlz.db.option.DbOperation.INSERT, true,
                () -> batchInScope(valueBeans, batchSize));
    }

    private BatchResult batchInScope(List<JSONMap> valueBeans, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(), batchSize);
        if (valueBeans.isEmpty()) {
            return result.build();
        }
        final String tableName = getTableName();
        final HashMap<String, Integer> dbColumns = PojoCache.getTableColumnsInfo(tableName);
        final DbOptions options = WrapperBuildUtil.batchInsertOptions(this);
        final List<String> columns = new ArrayList<>(dbColumns.keySet());

        for (int start = 0; start < valueBeans.size(); start += batchSize) {
            int end = Math.min(valueBeans.size(), start + batchSize);
            final List<JSONMap> items = valueBeans.subList(start, end);
            try {
                List<Map<String, Object>> rows = new ArrayList<>(items.size());
                for (JSONMap value : items) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    value.forEach((name, item) -> {
                        String column = DbConvertUtil.toDbName(name);
                        if (dbColumns.containsKey(column)) row.put(column, item);
                    });
                    rows.add(row);
                }
                result.completed(start, WrapperBuildUtil.executeBatchInsert(tableName, null, columns, rows, options));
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
