package com.dlz.test.db.config;

import com.dlz.db.interceptor.DbPlugin;
import com.dlz.db.internal.holder.DefaultOptionRegistry;
import com.dlz.db.plugin.DbOptionPlugin;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;

/** 测试独占进程中替换默认快照；生产代码不开放初始化后的重置入口。 */
public final class DefaultPlugins {
    private DefaultPlugins() {}
    public static List<DbOptionPlugin> snapshot() {
        return Collections.singletonList(DbOptionPlugin.of(DbPlugin.getDefaultOptions()
                .toArray(new com.dlz.db.option.DbOption[0])));
    }
    public static void clear() { replace(new DefaultOptionRegistry()); }
    public static void register(DbOptionPlugin plugin) {
        DefaultOptionRegistry next = new DefaultOptionRegistry();
        for (DbOptionPlugin saved : snapshot()) next.register(saved);
        next.register(plugin);
        replace(next);
    }
    private static void replace(DefaultOptionRegistry next) {
        next.freeze();
        try {
            Field registry = DbPlugin.class.getDeclaredField("defaults");
            registry.setAccessible(true);
            Field snapshot = DefaultOptionRegistry.class.getDeclaredField("snapshot");
            snapshot.setAccessible(true);
            snapshot.set(registry.get(null), snapshot.get(next));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("无法替换测试默认 Option", failure);
        }
    }
}
