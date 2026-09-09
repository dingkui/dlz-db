package com.dlz.db.option;

import com.dlz.db.option.point.DeleteModePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.context.DeleteMode;

/** 删除操作内置选项。 */
public final class DeleteOption implements DbOption, DeleteModePoint {
    // 保留此前自动计算的序列化版本号。
    private static final long serialVersionUID = -2391642669004870003L;

    /** 读回时恢复内置常量，保持 has 和单例比较的语义。 */
    private Object readResolve() { return mode == DeleteMode.LOGICAL ? LOGIC : PHYSICAL; }

    public static final DeleteOption LOGIC = new DeleteOption("delete.mode", "LOGIC", DeleteMode.LOGICAL);
    public static final DeleteOption PHYSICAL = new DeleteOption("delete.mode", "PHYSICAL", DeleteMode.PHYSICAL);

    private final String key;
    private final String name;
    private final DeleteMode mode;

    private DeleteOption(String key, String name, DeleteMode mode) {
        this.key = key;
        this.name = name;
        this.mode = mode;
    }

    @Override
    public DeleteMode chooseDeleteMode(CrudContext context) {
        return mode;
    }

    @Override
    public String key() {
        return key;
    }

    @Override
    public boolean supports(DbOperation operation) {
        return operation == DbOperation.DELETE;
    }

    @Override
    public String toString() {
        return name;
    }
}
