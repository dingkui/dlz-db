package com.dlz.db.plugin;

import com.dlz.db.option.DbOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 注册时一次性提供默认选项；请求数据由选项在执行上下文中读取。
 * <p>插件是进程内业务扩展，不承诺 Java 序列化；其函数、服务依赖和请求上下文不随 Wrapper 迁移。
 */
@FunctionalInterface
public interface DbOptionPlugin {
    List<DbOption> defaultOptions();

    /** 用固定选项创建插件，复制数组以避免调用方随后修改注册内容。 */
    static DbOptionPlugin of(DbOption... options) {
        if (options == null) throw new IllegalArgumentException("选项数组不能为空");
        final List<DbOption> values = Collections.unmodifiableList(Arrays.asList(options.clone()));
        return () -> values;
    }
}
