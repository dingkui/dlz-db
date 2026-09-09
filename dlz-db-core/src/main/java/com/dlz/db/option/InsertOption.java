package com.dlz.db.option;

import com.dlz.db.option.point.InsertNullFieldPoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.context.NullFieldMode;

/** 插入操作内置选项。 */
public final class InsertOption implements DbOption, InsertNullFieldPoint {
    // 保留此前自动计算的序列化版本号。
    private static final long serialVersionUID = -621321710049179325L;

    /** 读回时恢复内置常量，保持 has 和单例比较的语义。 */
    private Object readResolve() { return nullFieldMode == NullFieldMode.INCLUDE ? INCLUDE_NULL : IGNORE_NULL; }

    public static final InsertOption IGNORE_NULL = new InsertOption("insert.null", "IGNORE_NULL", NullFieldMode.IGNORE);
    public static final InsertOption INCLUDE_NULL = new InsertOption("insert.null", "INCLUDE_NULL", NullFieldMode.INCLUDE);

    private final String key;
    private final String name;
    private final NullFieldMode nullFieldMode;

    private InsertOption(String key, String name, NullFieldMode nullFieldMode) {
        this.key = key;
        this.name = name;
        this.nullFieldMode = nullFieldMode;
    }

    @Override
    public NullFieldMode chooseInsertNullFields(CrudContext context) {
        return nullFieldMode;
    }

    @Override
    public String key() {
        return key;
    }

    @Override
    public boolean supports(DbOperation operation) {
        return operation == DbOperation.INSERT;
    }

    @Override
    public String toString() {
        return name;
    }
}
