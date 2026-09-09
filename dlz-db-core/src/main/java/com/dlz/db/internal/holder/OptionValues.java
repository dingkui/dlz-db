package com.dlz.db.internal.holder;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Supplier;

/** 仅属于一次执行的业务值；不放进全局 Option，也不缓存到元数据中。 */
public final class OptionValues {
    private final Map<Object, Object> values = new IdentityHashMap<>();
    private final Map<Object, Boolean> loading = new IdentityHashMap<>();
    private final boolean batch;
    private com.dlz.db.option.point.context.FieldContext write;
    public void setWrite(com.dlz.db.option.point.context.FieldContext write) { this.write=write; }
    public com.dlz.db.option.point.context.FieldContext getWrite() { return write; }

    public OptionValues(boolean batch) { this.batch = batch; }
    public boolean isBatch() { return batch; }

    @SuppressWarnings("unchecked")
    public <T> T once(Object key, Supplier<T> loader) {
        if (key == null || loader == null) throw new IllegalArgumentException("快照键与获取函数不能为空");
        if (values.containsKey(key)) return (T) values.get(key);
        if (loading.put(key, Boolean.TRUE) != null) throw new IllegalStateException("业务快照值递归获取");
        try {
            T value = loader.get();
            values.put(key, value);
            return value;
        } finally {
            loading.remove(key);
        }
    }
}
