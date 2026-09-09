package com.dlz.db.option;

import java.io.Serializable;

/**
 * 单次数据库操作选项。自定义插件 Option 也应实现该接口。
 * <p>Serializable 保留配置选项的序列化能力，不保证任意插件和捕获对象均可序列化。
 * 携带业务函数或服务依赖的 Option 默认只用于进程内执行，不能通过丢弃规则来恢复。
 */
public interface DbOption extends Serializable {
    /** 唯一或冲突分组键；同一次操作中同 key 只能出现一个 Option。 */
    default String key() {
        return getClass().getName();
    }

    /**
     * 当前 Option 是否参与指定操作的处理；不参与时，默认注册表会筛除该项。
     * 参与不代表操作一定获准执行，桩点仍可按表、字段和本次规则拒绝操作。
     */
    default boolean supports(DbOperation operation) {
        return true;
    }
}
