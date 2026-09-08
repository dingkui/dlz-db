package com.dlz.db.option.point;

import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.sql.SqlFragment;

/**
 * 聚合 WHERE 条件片段的桩点。
 * <p>每个片段作为独立括号组，与业务条件及其他片段通过 AND 合并；片段内部可使用 OR。
 * <p>返回 null 表示本次不注入；可通过 {@link CrudContext#getWhereColumns()}
 * 查看调用方已声明的条件列，避免重复注入。
 */
public interface WherePoint extends OptionPoint {
    SqlFragment contributeWhere(CrudContext context);
}
