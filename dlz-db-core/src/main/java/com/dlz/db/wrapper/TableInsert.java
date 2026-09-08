package com.dlz.db.wrapper;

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
import java.util.List;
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
    private DlzFn2<String, Object, Boolean> ignore = (name, value) -> value == null;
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
        if (ignore.apply(paraName, value)) {
            return this;
        }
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

    public TableInsert ignore(DlzFn2<String, Object, Boolean> ignore) {
        this.ignore = ignore;
        return this;
    }
    public BatchResult batch(List<JSONMap> valueBeans) {
        return batch(valueBeans, 1000);
    }

    public BatchResult batch(List<JSONMap> valueBeans, int batchSize) {
        BatchResult.Builder result = BatchResult.builder(valueBeans.size(), batchSize);
        if (valueBeans.isEmpty()) {
            return result.build();
        }
        final String tableName = getTableName();
        final HashMap<String, Integer> dbColumns = PojoCache.getTableColumnsInfo(tableName);
        final com.dlz.db.option.DbOptions options = WrapperBuildUtil.batchInsertOptions(this);
        final java.util.List<String> columns = new java.util.ArrayList<>(dbColumns.keySet());

        for (int start = 0; start < valueBeans.size(); start += batchSize) {
            int end = Math.min(valueBeans.size(), start + batchSize);
            final List<JSONMap> items = valueBeans.subList(start, end);
            try {
                List<Map<String, Object>> rows = new java.util.ArrayList<>(items.size());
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
