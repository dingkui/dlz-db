package com.dlz.db.option.point.context;

import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.OptionValues;
import com.dlz.db.internal.holder.PojoCache;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Supplier;

/** 桩点共享的本次执行能力；上下文只供当前同步操作使用。 */
public abstract class OperationContext {
    private final OptionValues values = DBHolder.currentOptionValues();
    public abstract String getTableName();

    /** 按键对象身份复用本次值，包含 null；通常用当前 Option 实例或私有常量作键。 */
    public final <T> T once(Object key, Supplier<T> loader) { return values.once(key, loader); }
    public final boolean isBatch() { return values.isBatch(); }

    /** 使用当前数据源元数据，返回数据库列名。 */
    public final Set<String> getColumns() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(PojoCache.getTableColumnsInfo(getTableName()).keySet()));
    }
    public final boolean hasColumn(String column) { return PojoCache.isColumnExists(getTableName(), column); }
}
