package com.dlz.db.option;

import com.dlz.db.option.point.UpdateNullFieldPoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.context.NullFieldMode;

/** 更新操作内置选项。 */
public final class UpdateOption implements DbOption, UpdateNullFieldPoint {
    // 保留此前自动计算的序列化版本号。
    private static final long serialVersionUID = -7143938256611973459L;

    /** 读回时恢复内置常量，保持 has 和单例比较的语义。 */
    private Object readResolve() { return nullFieldMode == NullFieldMode.INCLUDE ? INCLUDE_NULL : IGNORE_NULL; }

    public static final UpdateOption IGNORE_NULL = new UpdateOption("update.null", "IGNORE_NULL", NullFieldMode.IGNORE);
    public static final UpdateOption INCLUDE_NULL = new UpdateOption("update.null", "INCLUDE_NULL", NullFieldMode.INCLUDE);

    private final String key;
    private final String name;
    private final NullFieldMode nullFieldMode;

    private UpdateOption(String key, String name, NullFieldMode nullFieldMode) {
        this.key = key;
        this.name = name;
        this.nullFieldMode = nullFieldMode;
    }

    @Override
    public NullFieldMode chooseUpdateNullFields(CrudContext context) {
        return nullFieldMode;
    }

    @Override
    public String key() {
        return key;
    }

    @Override
    public boolean supports(DbOperation operation) {
        return operation == DbOperation.UPDATE;
    }

    @Override
    public String toString() {
        return name;
    }
}
