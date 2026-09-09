package com.dlz.db.internal.holder;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOption;
import com.dlz.db.option.DbOptions;
import com.dlz.db.plugin.DbOptionPlugin;
import java.util.*;

/** 默认选项注册表：注册时校验所有操作，执行时读取不可变快照。 */
public final class DefaultOptionRegistry {
    private volatile Snapshot snapshot = build(Collections.emptyList());
    private boolean frozen;

    public synchronized void register(DbOptionPlugin plugin) {
        if (frozen) throw new DbParameterException("初始化完成后不能注册默认 Option");
        if (plugin == null) throw new DbParameterException("插件不能为空");
        List<DbOption> supplied = plugin.defaultOptions();
        if (supplied == null) throw new DbParameterException("插件返回的默认 Option 集合不能为空");
        List<DbOption> next = new ArrayList<>(snapshot.options);
        next.addAll(supplied);
        Snapshot candidate = build(next);
        snapshot = candidate;
    }

    /** 所有初始化入口均在发布数据库适配器前冻结默认集合。 */
    public synchronized void freeze() {
        frozen = true;
    }

    public DbOptions effectiveOptions(DbOperation operation, DbOptions userOptions) {
        if (operation == null) throw new DbParameterException("操作类型不能为空");
        return DbOptions.merge(operation, snapshot.byOperation.get(operation), userOptions);
    }

    public List<DbOption> getOptions() {
        return snapshot.options;
    }

    private static Snapshot build(List<DbOption> options) {
        for (DbOption option : options) {
            if (option == null || option.key() == null || option.key().trim().isEmpty()) {
                throw new DbParameterException("默认 Option 及其 key 不能为空");
            }
        }
        Map<DbOperation, DbOptions> byOperation = new EnumMap<>(DbOperation.class);
        for (DbOperation operation : DbOperation.values()) {
            Map<String, DbOption> selected = new LinkedHashMap<>();
            for (DbOption option : options) {
                if (option.supports(operation)) selected.putIfAbsent(option.key(), option);
            }
            byOperation.put(operation, DbOptions.resolve(operation, selected.values().toArray(new DbOption[0])));
        }
        return new Snapshot(Collections.unmodifiableList(new ArrayList<>(options)),
                Collections.unmodifiableMap(byOperation));
    }

    private static final class Snapshot {
        final List<DbOption> options;
        final Map<DbOperation, DbOptions> byOperation;
        Snapshot(List<DbOption> options, Map<DbOperation, DbOptions> byOperation) {
            this.options = options;
            this.byOperation = byOperation;
        }
    }
}
