package com.dlz.db.interceptor;

import com.dlz.db.internal.holder.DefaultOptionRegistry;
import com.dlz.db.option.*;
import com.dlz.db.plugin.DbOptionPlugin;
import java.util.List;

/** 默认 Option 注册与合并入口；执行阶段不调用插件供给函数。 */
public final class DbPlugin {
    private static final DefaultOptionRegistry defaults = new DefaultOptionRegistry();
    private DbPlugin() {}

    public static void register(DbOptionPlugin plugin) { defaults.register(plugin); }
    public static void freezeDefaultOptions() { defaults.freeze(); }
    public static List<DbOption> getDefaultOptions() { return defaults.getOptions(); }

    /** 合并当前操作的默认项；表适用性由执行阶段的 Option 上下文决定。 */
    public static DbOptions effectiveOptions(DbOperation operation, DbOptions userOptions) {
        return defaults.effectiveOptions(operation, userOptions);
    }

    /**
     * @deprecated 表名不参与注册表合并，请使用 {@link #effectiveOptions(DbOperation, DbOptions)}。
     */
    @Deprecated
    public static DbOptions effectiveOptions(DbOperation operation, String tableName, DbOptions userOptions) {
        return effectiveOptions(operation, userOptions);
    }

    /** 旧入口仅保留注册期适配，不再支持按表动态供给。 */
    @Deprecated
    public static void registerInterceptor(SqlBuildInterceptor interceptor) {
        if (interceptor != null && interceptor.isEnabled()) register(interceptor);
    }
}
