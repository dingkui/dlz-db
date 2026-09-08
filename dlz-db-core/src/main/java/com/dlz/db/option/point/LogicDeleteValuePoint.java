package com.dlz.db.option.point;

import com.dlz.db.option.point.context.ValueContext;

/** 逻辑删除标记值的排他桩点。 */
public interface LogicDeleteValuePoint extends OptionPoint {
    /** 逻辑删除使用的数据库列名；自定义实现必须提供，缺失时拒绝执行删除。 */
    default String getDbColumnName() { return null; }

    Object provideLogicDeleteValue(ValueContext context);
}
