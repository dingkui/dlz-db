package com.dlz.db;

import com.dlz.db.model.ResultMap;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.util.ColumnNames;
import java.util.LinkedHashMap;
import java.util.Map;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOption;
import com.dlz.db.option.DbOptions;
import com.dlz.db.wrapper.TableDelete;
import com.dlz.db.wrapper.TableInsert;
import com.dlz.db.wrapper.TableQuery;
import com.dlz.db.wrapper.TableUpdate;
import com.dlz.db.util.RequireUtil;
import com.dlz.kit.json.JSONMap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class DbTable {
    public TableQuery selectWrapper(String table) {
        return new TableQuery(table);
    }

    public TableInsert insertWrapper(String table) {
        return new TableInsert(table);
    }

    public TableUpdate updateWrapper(String table) {
        return new TableUpdate(table);
    }

    public TableDelete deleteWrapper(String table) {
        return new TableDelete(table);
    }

    public int insert(String table, JSONMap values, DbOption... options) {
        RequireUtil.requireValues(values);
        DbOptions resolved = DbOptions.resolve(DbOperation.INSERT, options);
        TableInsert wrapper = insertWrapper(table);
        wrapper.options(resolved);
        return wrapper.value(values).execute();
    }

    public Long insertWithAutoKey(String table, JSONMap values, DbOption... options) {
        RequireUtil.requireValues(values);
        DbOptions resolved = DbOptions.resolve(DbOperation.INSERT, options);
        TableInsert wrapper = insertWrapper(table);
        wrapper.options(resolved);
        return wrapper.value(values).insertWithAutoKey();
    }

    public int insertOrUpdate(String table, JSONMap values, DbOption... options) {
        JSONMap resolved = resolveValues(table, values);
        String idColumn = idKey(table, resolved);
        if (resolved.get(idColumn) == null) return insert(table, resolved, options);
        return updateResolved(table, resolved, idColumn, options);
    }

    public ResultMap selectById(String table, Object id, DbOption... options) {
        RequireUtil.requireId(id);
        DbOptions resolved = DbOptions.resolve(DbOperation.SELECT, options);
        final String idColumn = RequireUtil.requireIdColumn(table);
        return selectWrapper(table).options(resolved).eq(idColumn, id).queryOne();
    }

    public List<ResultMap> selectByIds(String table, Collection<?> ids) {
        RequireUtil.requireIds(ids);
        final String idColumn = RequireUtil.requireIdColumn(table);
        return selectWrapper(table).in(idColumn, ids).queryList();
    }

    public List<ResultMap> selectByIds(String table, String ids) {
        RequireUtil.requireIds(ids);
        final String idColumn = RequireUtil.requireIdColumn(table);
        if(ids.isEmpty()){
            return new ArrayList<>();
        }
        return selectWrapper(table).in(idColumn, ids).queryList();
    }

    public int updateById(String table, JSONMap values, DbOption... options) {
        JSONMap resolved = resolveValues(table, values);
        return updateResolved(table, resolved, idKey(table, resolved), options);
    }

    /** 与 SET 共用字段解析和后写覆盖规则；不修改调用方 Map。 */
    private JSONMap resolveValues(String table, JSONMap values) {
        RequireUtil.requireValues(values);
        Map<String,Object> resolved = new LinkedHashMap<>();
        values.forEach((key,value) -> ColumnNames.put(resolved, PojoCache.resolveColumn(table,key), value));
        return new JSONMap(resolved);
    }

    private String idKey(String table, JSONMap values) {
        String column = PojoCache.getTableInfo(RequireUtil.requireTableName(table)).requireSinglePrimaryKey().getDbName();
        return ColumnNames.key(values, column);
    }

    private int updateResolved(String table, JSONMap values, String idColumn, DbOption... options) {
        Object id = RequireUtil.requireId(values.get(idColumn));
        return updateWrapper(table).options(DbOptions.resolve(DbOperation.UPDATE, options))
                .set(values).eq(idColumn, id).execute();
    }

    public int deleteById(String table, Object id, DbOption... options) {
        RequireUtil.requireId(id);
        DbOptions resolved = DbOptions.resolve(DbOperation.DELETE, options);
        final String idColumn = RequireUtil.requireIdColumn(table);
        return deleteWrapper(table).options(resolved).eq(idColumn, id).execute();
    }

    public int deleteByIds(String table, Collection<?> ids) {
        RequireUtil.requireIds(ids);
        if(ids.isEmpty()){
            return 0;
        }
        final String idColumn = RequireUtil.requireIdColumn(table);
        return deleteWrapper(table).in(idColumn, ids).execute();
    }

    public int deleteByIds(String table, String ids) {
        RequireUtil.requireIds(ids);
        final String idColumn = RequireUtil.requireIdColumn(table);
        if(ids.trim().isEmpty()){
            return 0;
        }
        return deleteWrapper(table).in(idColumn, ids).execute();
    }

}
