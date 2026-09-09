package com.dlz.db.option.point.context;

/** 一个字段及其待写入值。 */
public final class FieldValue {
    private final String fieldName;
    private final Object value;
    private final boolean replace;

    public FieldValue(String fieldName, Object value) {
        this(fieldName, value, false);
    }

    /** replace 为 true 时表示服务端明确覆盖，冲突的覆盖贡献会被拒绝。 */
    public FieldValue(String fieldName, Object value, boolean replace) {
        this.replace = replace;
        if (fieldName == null || fieldName.trim().isEmpty()) throw new IllegalArgumentException("fieldName must not be empty");
        this.fieldName = fieldName;
        this.value = value;
    }

    public boolean isReplace() { return replace; }
    public String getFieldName() { return fieldName; }
    public Object getValue() { return value; }
}
