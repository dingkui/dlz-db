package com.dlz.db.model;

import com.dlz.db.internal.holder.PojoCache;
import com.dlz.kit.fn.DlzFn;
import lombok.AccessLevel;
import com.dlz.db.util.DbConvertUtil;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.util.Arrays;

/**
 * 排序元素载体
 *
 * @author HCL
 * Create at 2019/5/27
 */
@Getter
@Setter
@NoArgsConstructor
public class Order implements Serializable {
    private static final long serialVersionUID = 1L;

    /**
     * 需要进行排序的字段
     */
    private String column;
    /**
     * 是否正序排列，默认 true
     */
    private boolean asc = true;
    /** 保留 Lambda 来源，在结构化查询确定表之后解析默认元数据名称。 */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private DlzFn<?, ?> field;

    public Order(String column, boolean asc) {
        this.column = column;
        this.asc = asc;
    }

    /** 显式设置列名后，以调用者提供的名称为准。 */
    public void setColumn(String column) {
        this.column = column;
        this.field = null;
    }

    String resolveColumn(String tableName) {
        if (tableName != null && field != null) return PojoCache.fnName(tableName,field);
        return tableName == null ? DbConvertUtil.toDbName(column) : PojoCache.resolveColumn(tableName,column);
    }

    private static <T> Order fieldOrder(DlzFn<T, ?> field, boolean asc) {
        Order order = build(PojoCache.fnName(field),asc);
        order.field = field;
        return order;
    }

    public static Order build(String column, boolean asc) {
        return new Order(column, asc);
    }
    public static Order build(String column, String sort) {
        return new Order(column, "ASC".equalsIgnoreCase(sort));
    }
    public static Order buildWithSql(String sql) {
        String[] split = sql.split(" ");
        return build(split[0], split[1]);
    }
    public static Order asc(String column) {
        return build(column, true);
    }
    public static <T> Order asc(DlzFn<T, ?> column) {
        return fieldOrder(column, true);
    }
    public static Order desc(String column) {
        return build(column, false);
    }
    public static <T> Order desc(DlzFn<T, ?> column) {
        return fieldOrder(column, false);
    }
    public static Order[] ascs(String... columns) {
        return Arrays.stream(columns).map(Order::asc).toArray(Order[]::new);
    }
    @SafeVarargs
    @SuppressWarnings("unchecked")
    public static <T> Order[] ascs(DlzFn<T, ?>... columns) {
        return Arrays.stream(columns).map(Order::asc).toArray(Order[]::new);
    }
    public static Order[] descs(String... columns) {
        return Arrays.stream(columns).map(Order::desc).toArray(Order[]::new);
    }
    @SafeVarargs
    @SuppressWarnings("unchecked")
    public static <T1> Order[] descs(DlzFn<T1, ?>... columns) {
        return Arrays.stream(columns).map(Order::desc).toArray(Order[]::new);
    }
    public static Order[] buildWithSqls(String columns) {
        return Arrays.stream(columns.split(",")).map(Order::buildWithSql).toArray(Order[]::new);
    }
}
