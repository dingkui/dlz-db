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

    public List<FieldValue> getWriteValues() { return writeValues; }
}
