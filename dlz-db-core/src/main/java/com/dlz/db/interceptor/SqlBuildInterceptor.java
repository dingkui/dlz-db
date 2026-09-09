package com.dlz.db.interceptor;

import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOption;
import com.dlz.db.plugin.DbOptionPlugin;
import com.dlz.db.exception.DbParameterException;
import java.util.List;

/**
 * 旧供给接口的迁移入口。请改用 DbOptionPlugin.defaultOptions()，
 * 将表、字段和操作判断放进 Option 桩点，将动态身份放进上下文 once()。
 * 旧动态实现注册时明确报错，不以空表名调用或静默冻结动态值。
 */
@Deprecated
public interface SqlBuildInterceptor extends DbOptionPlugin {
    default boolean isEnabled() { return true; }
    List<DbOption> supplyOptions(DbOperation operation, String tableName);
    @Override default List<DbOption> defaultOptions() {
        throw new DbParameterException("旧 supplyOptions 动态供给已移除，请迁移到 DbOptionPlugin 并在 Option 桩点中判断适用性");
    }
}
