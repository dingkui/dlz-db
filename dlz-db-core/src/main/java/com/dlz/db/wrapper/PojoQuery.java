package com.dlz.db.wrapper;

import com.dlz.db.internal.inf.ICondAddByLambda;
import com.dlz.db.internal.inf.IExecutorQuery;
import com.dlz.db.internal.inf.ISqlPage;
import com.dlz.db.internal.inf.ISqlQuery;
import com.dlz.db.model.Order;
import com.dlz.db.model.Page;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.para.APojoQuery;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.util.StringUtils;
import com.dlz.kit.util.system.FieldReflections;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

/**
 * 查询语句生成器
 *
 * @author dk
 */
public class PojoQuery<T> extends APojoQuery<PojoQuery<T>, T, TableQuery> implements
        ISqlQuery<PojoQuery<T>>,
        ICondAddByLambda<PojoQuery<T>, T>,
        ISqlPage<PojoQuery<T>>,
        IExecutorQuery<PojoQuery<T>> {
    @Override public PojoQuery<T> options(com.dlz.db.option.DbOptions options) {
        super.options(options);
        return this;
    }

    public PojoQuery(Class<T> beanClass) {
        super(beanClass);
        setPm(new TableQuery(getTableName()));
        setAllowFullQuery(true);
    }

    @Override
    protected void wrapValues(List<Field> fields, T bean) {
        fields.forEach(field->{
            Object value = FieldReflections.getValue(bean, field);
            if (StringUtils.isNotEmpty(value)) {
                getPm().eq(PojoCache.getDbName(getTableName(),field), value);
            }
        });
    }

    @Override
    protected void wrapQuery(List<Field> fields, T bean) {
        fields.forEach(field->{
            Object value = FieldReflections.getValue(bean, field);
            if (StringUtils.isNotEmpty(value)) {
                getPm().eq(PojoCache.getDbName(getTableName(),field), value);
            }
        });
    }

    public PojoQuery<T> select(String... columns) {
        if (columns.length > 0) {
            getPm().select(columns);
        }
        return this;
    }
    @SuppressWarnings("unchecked")
    public PojoQuery<T> select(DlzFn<T, ?>... columns) {
        if (columns.length > 0) {
            getPm().select(columns);
        }
        return this;
    }
    /**
     * 自动根据map的键值对添加查询条件
     */
    public PojoQuery<T> auto(T bean) {
        this.queryBean = bean;
        return this;
    }
    /**
     * 自动根据map的键值对添加查询条件
     *
     * @param req {key:列名，value:值} key值为列名 可带$前缀，如$eq_key:表示 key=key DbOperateEnum=eq
     *            value值为值
     * @return 返回当前条件对象，支持链式调用
     */
    public PojoQuery<T> auto(Map<String, Object> req) {
        String tableName = PojoCache.getTableName(getBeanClass());
        return auto(req, (key) -> PojoCache.isColumnExists(tableName, key));
    }

    @Override public JdbcItem jdbcSql() { return buildQuery(false); }

    /** Bean 条件只参与本次构建，重复执行或更换 Bean 不污染显式条件。 */
    private JdbcItem buildQuery(boolean count) {
        com.dlz.db.internal.condition.Condition original = getPm().where();
        try {
            getPm().where(original);
            if (valueBean != null || queryBean != null) {
                List<Field> fields = PojoCache.getBeanFields(getBeanClass());
                if (valueBean != null) wrapValues(fields, valueBean);
                if (queryBean != null) wrapQuery(fields, queryBean);
            }
            return count ? getPm().jdbcCnt() : getPm().jdbcSql();
        } finally { getPm().where(original); }
    }
    @Override
    public JdbcItem jdbcCnt() {
        return buildQuery(true);
    }

    @Override
    public PojoQuery<T> me() {
        return this;
    }

    @Override
    public Page getPage() {
        return getPm().getPage();
    }

    @Override
    public void setPage(Page<?> page) {
        getPm().setPage(page);
    }

    @Override
    public PojoQuery<T> page(Page page) {
        getPm().setPage(page);
        return this;
    }
    public T queryBean() {
        return DBHolder.doDb(this, s -> s.getBean(this, true));
    }

    /**
     * 查询第一条记录并映射为当前实体类型。
     * <p>非严格模式：无结果返回 {@code null}；多条结果返回第一条。</p>
     */
    public T queryFirstBean() {
        return DBHolder.doDb(this, s -> s.getBean(this, false));
    }

    public List<T> queryBeanList() {
        return DBHolder.doDb(this, s -> s.getBeanList(this));
    }

    public Page<T> queryBeanPage() {
        return DBHolder.doDb(this, s -> s.getPage(this, this.getBeanClass()));
    }

    @SuppressWarnings("unchecked")
    public PojoQuery<T> orderByAsc(DlzFn<T, ?>... column) {
        return sort(Order.ascs(column));
    }

    @SuppressWarnings("unchecked")
    public PojoQuery<T> orderByDesc(DlzFn<T, ?>... column) {
        return sort(Order.descs(column));
    }
}
