package com.dlz.db.option.point;

import com.dlz.db.option.point.context.FieldContext;

/** SQL 执行前的写入校验链；抛出异常拒绝本次写入，不能修改输入或最终值。 */
public interface WriteValidationPoint extends OptionPoint {
    void validateWrite(FieldContext context);
}
