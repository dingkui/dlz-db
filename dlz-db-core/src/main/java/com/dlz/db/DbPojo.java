package com.dlz.db;

import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOption;
import com.dlz.db.option.DbOptions;
import com.dlz.db.option.point.InsertNullFieldPoint;
import com.dlz.db.option.point.UpdateNullFieldPoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.context.NullFieldMode;
import com.dlz.db.wrapper.PojoDelete;
import com.dlz.db.wrapper.PojoInsert;
import com.dlz.db.wrapper.PojoQuery;
import com.dlz.db.wrapper.PojoUpdate;
import com.dlz.db.internal.bean.IdInfo;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.core.anno.IdType;
import com.dlz.db.wrapper.WrapperBuildUtil;
import com.dlz.db.util.RequireUtil;
import com.dlz.kit.fn.DlzFn;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 8.0 Pojo 门面，直接复用现有 wrapper 执行内核。
 */
public class DbPojo {
    public <T> PojoQuery<T> selectWrapper(Class<T> type, DlzFn<T, ?>... fields) {
        final PojoQuery<T> tPojoQuery = new PojoQuery(RequireUtil.requireType(type));
        if (fields != null) {
            tPojoQuery.select(fields);
        }
        return tPojoQuery;
    }

    public <T> PojoInsert<T> insertWrapper(Class<T> type) {
        return new PojoInsert(RequireUtil.requireType(type));
    }

    public <T> PojoInsert<T> insertWrapper(T entity) {
        return new PojoInsert(RequireUtil.requireEntity(entity).getClass()).value(entity);
    }

    public <T> PojoUpdate<T> updateWrapper(Class<T> type) {
        return new PojoUpdate(RequireUtil.requireType(type));
    }

    public <T> PojoUpdate<T> updateWrapper(T entity) {
        return new PojoUpdate(RequireUtil.requireEntity(entity).getClass()).set(entity);
    }

    public <T> PojoDelete<T> deleteWrapper(Class<T> type) {
        return new PojoDelete(RequireUtil.requireType(type));
    }

    /**
     * 在当前数据源上预分配 SEQ 主键，保留已有主键，不执行业务 INSERT。
     * 应在业务事务外调用；随后使用 insert，不能使用根据主键选择更新的 save。
     */
    public <T> T prepareId(T entity) {
        prepareIds(Collections.singletonList(RequireUtil.requireEntity(entity)));
        return entity;
    }

    /** 批量预分配同一实体类型的 SEQ 主键；事务外分配后，可在事务内直接插入。 */
    public <T> List<T> prepareIds(List<T> entities) {
        RequireUtil.requireList(entities);
        if (entities.isEmpty()) return entities;
        Class<?> type = RequireUtil.requireEntity(entities.get(0)).getClass();
        IdInfo idInfo = RequireUtil.requireIdInfo(type);
        if (idInfo.getType() != IdType.SEQ) throw new IllegalArgumentException("预分配仅适用于 IdType.SEQ");
        for (T entity : entities) {
            if (RequireUtil.requireEntity(entity).getClass() != type) {
                throw new IllegalArgumentException("预分配的实体类型必须一致");
            }
        }
        WrapperBuildUtil.fillAutoIds(PojoCache.getTableName(type), idInfo, entities);
        return entities;
    }

    public <T> T insert(T entity, DbOption... options) {
        DbOptions resolved = DbOptions.resolve(DbOperation.INSERT, options);
        PojoInsert<T> wrapper = insertWrapper(entity);
        if (includeInsertNullFields(resolved, wrapper.getTableName(), entity.getClass())) {
            wrapper.ignore((name, value) -> false);
        }
        wrapper.options(resolved);
        wrapper.execute();
        return entity;
    }

    @Deprecated
    public <T> T add(T entity) {
        return insert(entity);
    }

    /**
     * 根据实体主键是否为空选择插入或按主键更新。
     * <p>这不是数据库原子 upsert：主键非空时只执行 UPDATE，即使数据库中不存在该主键记录，
     * 也不会自动 INSERT。需要依赖唯一键冲突的数据库 upsert 时，请使用
     * {@code DB.jdbc} 或 {@code DB.sql} 编写对应方言 SQL。</p>
     */
    public <T> T insertOrUpdateById(T entity, DbOption... options) {
        RequireUtil.requireEntity(entity);
        IdInfo idInfo = RequireUtil.requireIdInfo(entity.getClass());
        if (idInfo.getValue(entity) == null) {
            return insert(entity, options);
        }
        updateById(entity, options);
        return entity;
    }

    @Deprecated
    public <T> T save(T entity) {
        return insertOrUpdateById(entity);
    }

    public <T> T selectById(Class<T> type, Object id, DbOption... options) {
        RequireUtil.requireId(id);
        DbOptions resolved = DbOptions.resolve(DbOperation.SELECT, options);
        String idColumn = RequireUtil.requireIdInfo(type).getDbName();
        PojoQuery<T> wrapper = selectWrapper(type);
        wrapper.options(resolved);
        return wrapper.eq(idColumn, id).queryBean();
    }

    public <T> List<T> selectByIds(Class<T> type, Collection<?> ids) {
        RequireUtil.requireIds(ids);
        String idColumn = RequireUtil.requireIdInfo(type).getDbName();
        return selectWrapper(type).in(idColumn, new ArrayList<Object>(ids)).queryBeanList();
    }

    public <T> List<T> selectByIds(Class<T> type, String ids) {
        RequireUtil.requireIds(ids);
        String idColumn = RequireUtil.requireIdInfo(type).getDbName();
        return selectWrapper(type).in(idColumn, ids).queryBeanList();
    }

    @SuppressWarnings("unchecked")
    public <T> int updateById(T entity, DbOption... options) {
        RequireUtil.requireEntity(entity);
        Class<T> type = (Class<T>) entity.getClass();
        IdInfo idInfo = RequireUtil.requireIdInfo(type);
        Object id = idInfo.getValue(entity);
        RequireUtil.requireId(id);
        DbOptions resolved = DbOptions.resolve(DbOperation.UPDATE, options);
        PojoUpdate<T> wrapper = updateWrapper(type);
        if (includeUpdateNullFields(resolved, wrapper.getTableName(), type)) {
            wrapper.ignore((name, value) -> name.equalsIgnoreCase(idInfo.getDbName()));
        } else {
            wrapper.ignore((name, value) -> value == null || name.equalsIgnoreCase(idInfo.getDbName()));
        }
        wrapper.options(resolved);
        return wrapper
                .set(entity)
                .eq(idInfo.getDbName(), id)
                .execute();
    }

    public <T> int deleteById(Class<T> type, Object id, DbOption... options) {
        RequireUtil.requireId(id);
        DbOptions resolved = DbOptions.resolve(DbOperation.DELETE, options);
        String idColumn = RequireUtil.requireIdInfo(type).getDbName();
        PojoDelete<T> wrapper = deleteWrapper(type);
        wrapper.options(resolved);
        return wrapper.eq(idColumn, id).execute();
    }

    public <T> int deleteByIds(Class<T> type, Collection<?> ids) {
        RequireUtil.requireIds(ids);
        String idColumn = RequireUtil.requireIdInfo(type).getDbName();
        return deleteWrapper(type).in(idColumn, new ArrayList<Object>(ids)).execute();
    }

    public <T> int deleteByIds(Class<T> type, String ids) {
        RequireUtil.requireIds(ids);
        String idColumn = RequireUtil.requireIdInfo(type).getDbName();
        return deleteWrapper(type).in(idColumn, ids).execute();
    }

    private boolean includeInsertNullFields(DbOptions options, String tableName, Class<?> entityType) {
        InsertNullFieldPoint point = options.getPointBindings().single(InsertNullFieldPoint.class);
        return point != null && point.chooseInsertNullFields(new CrudContext(
                DbOperation.INSERT, tableName, entityType, options)) == NullFieldMode.INCLUDE;
    }

    private boolean includeUpdateNullFields(DbOptions options, String tableName, Class<?> entityType) {
        UpdateNullFieldPoint point = options.getPointBindings().single(UpdateNullFieldPoint.class);
        return point != null && point.chooseUpdateNullFields(new CrudContext(
                DbOperation.UPDATE, tableName, entityType, options)) == NullFieldMode.INCLUDE;
    }

    public <T> boolean existsById(Class<T> type, Object id) {
        return selectById(type, id) != null;
    }
}
