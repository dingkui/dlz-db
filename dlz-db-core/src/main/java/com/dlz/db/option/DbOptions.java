package com.dlz.db.option;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.option.point.OptionPointBindings;
import com.dlz.db.option.point.StandardOptionPoints;

import java.io.Serializable;
import java.util.*;

/** 单次数据库操作解析后的不可变 Option 集合。 */
public final class DbOptions implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final Map<DbOperation, DbOptions> EMPTY_BY_OPERATION = createEmptyOptions();
    public static final DbOptions EMPTY = EMPTY_BY_OPERATION.get(DbOperation.SELECT);

    private final DbOperation operation;
    private final Map<String, DbOption> options;
    private final OptionPointBindings pointBindings;
    private final List<DbOption> optionList;

    private DbOptions(DbOperation operation, Map<String, DbOption> options) {
        this.operation = operation;
        this.options = options;
        this.optionList = Collections.unmodifiableList(new ArrayList<>(options.values()));
        this.pointBindings = OptionPointBindings.bind(this, StandardOptionPoints.REGISTRY);
    }

    private static Map<DbOperation, DbOptions> createEmptyOptions() {
        Map<DbOperation, DbOptions> emptyOptions = new EnumMap<>(DbOperation.class);
        for (DbOperation operation : DbOperation.values()) {
            emptyOptions.put(operation, new DbOptions(operation, Collections.emptyMap()));
        }
        return Collections.unmodifiableMap(emptyOptions);
    }

    public static DbOptions resolve(DbOperation operation, DbOption... options) {
        if (operation == null) {
            throw new DbParameterException("operation must not be null");
        }
        if (options == null || options.length == 0) {
            return EMPTY_BY_OPERATION.get(operation);
        }
        Map<String, DbOption> resolved = new LinkedHashMap<>();
        for (DbOption option : options) {
            if (option == null) {
                throw new DbParameterException("DbOption must not be null");
            }
            if (!option.supports(operation)) {
                throw new DbParameterException(option.getClass().getSimpleName()
                        + "不适用于" + operation + "操作");
            }
            String key = option.key();
            if (key == null || key.trim().isEmpty()) {
                throw new DbParameterException(option.getClass().getName() + "的Option key不能为空");
            }
            DbOption previous = resolved.putIfAbsent(key, option);
            if (previous != null) {
                throw new DbParameterException("重复或冲突的DbOption: " + key);
            }
        }
        return new DbOptions(operation, Collections.unmodifiableMap(resolved));
    }

    /** 合并已经按操作筛选的默认值与调用点选项，同 key 调用点优先。 */
    public static DbOptions merge(DbOperation operation, DbOptions defaults, DbOptions userOptions) {
        if (operation == null) throw new DbParameterException("操作类型不能为空");
        if (userOptions == null || userOptions.isEmpty()) {
            return defaults != null && defaults.getOperation() == operation ? defaults : resolve(operation);
        }
        if (defaults == null || defaults.isEmpty()) {
            return userOptions.getOperation() == operation ? userOptions
                    : resolve(operation, userOptions.asList().toArray(new DbOption[0]));
        }
        Map<String, DbOption> merged = new LinkedHashMap<>();
        for (DbOption option : defaults.asList()) {
            if (option.supports(operation)) merged.put(option.key(), option);
        }
        for (DbOption option : userOptions.asList()) merged.put(option.key(), option);
        return resolve(operation, merged.values().toArray(new DbOption[0]));
    }

    public DbOperation getOperation() {
        return operation;
    }

    public OptionPointBindings getPointBindings() {
        return pointBindings;
    }

    /**
     * 是否包含与参数相等的选项：先按 key 定位，再调用 equals。
     * 同 key 的不同模式不视为相同；自定义 Option 未覆写 equals 时按对象身份判断。
     * 按类型查找选项请使用 get(Class)。
     */
    public boolean has(DbOption option) {
        if (option == null) {
            return false;
        }
        DbOption found = options.get(option.key());
        return option.equals(found);
    }

    public <T extends DbOption> T get(Class<T> type) {
        for (DbOption option : options.values()) {
            if (type.isInstance(option)) {
                return type.cast(option);
            }
        }
        return null;
    }

    public List<DbOption> asList() {
        return optionList;
    }

    public boolean isEmpty() {
        return options.isEmpty();
    }
}
