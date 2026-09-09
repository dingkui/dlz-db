package com.dlz.db.option.point;

import com.dlz.db.option.point.context.ValueContext;

/** 逻辑删除标记值的排他桩点。 */
public interface LogicDeleteValuePoint extends OptionPoint {
    /** 逻辑删除使用的数据库列名；自定义实现必须提供，缺失时拒绝执行删除。 */
    default String getDbColumnName() { return null; }

    /**
     * 提供要写入的删除标记，可以返回 null，表示明确写入 SQL NULL。
     * 本接口默认适配不读取数据库旧值，传入的 context.value 为 null；
     * 覆写 logicDelete 的实现可以传入其规则中的预设值。
     */
    Object provideLogicDeleteValue(ValueContext context);

    /**
     * 同时返回适用列和标记；返回 null 表示不适用，FieldValue 的值为 null 表示写入 NULL。
     * 配置错误必须抛错；默认适配提供列与操作上下文，不查询旧记录。
     */
    default com.dlz.db.option.point.context.FieldValue logicDelete(com.dlz.db.option.point.context.CrudContext context) {
        String column=getDbColumnName();
        if (column == null || column.trim().isEmpty())
            throw new com.dlz.db.exception.DbParameterException("逻辑删除选项未提供数据库列名");
        if (!context.hasColumn(column)) return null;
        return new com.dlz.db.option.point.context.FieldValue(column,provideLogicDeleteValue(new ValueContext(
                context.getOperation(),context.getTableName(),column,column,null,null)),true);
    }
}
