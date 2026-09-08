package com.dlz.db.option.point.context;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 单个 Option 对 INSERT 字段和值的不可变贡献。 */
public final class FieldContribution {
    public static final FieldContribution EMPTY = new FieldContribution(Collections.emptyList());
    private final List<FieldValue> writeValues;

    public FieldContribution(List<FieldValue> writeValues) {
        this.writeValues = writeValues == null ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(writeValues));
    }

    /** 兼容旧构造器；INSERT 不支持字段投影，非空选择列表会立即报错。 */
    @Deprecated
    public FieldContribution(List<String> selectedFields, List<FieldValue> writeValues) {
        this(writeValues);
        if (selectedFields != null && !selectedFields.isEmpty()) {
            throw new IllegalArgumentException("FieldContribution 仅支持写入字段，不支持 selectedFields");
        }
    }

    /** 字段投影未接入运行时，仅保留空值兼容入口。 */
    @Deprecated
    public List<String> getSelectedFields() { return Collections.emptyList(); }
    public List<FieldValue> getWriteValues() { return writeValues; }
}
