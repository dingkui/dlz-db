package com.dlz.db.option.point;

import com.dlz.db.option.point.context.ExecutionContext;

/** 写入返回结果后的校验链；不替换结果、不重试，也不表示事务已提交。 */
public interface AfterExecutionPoint extends OptionPoint {
    void afterExecution(ExecutionContext context);
}
