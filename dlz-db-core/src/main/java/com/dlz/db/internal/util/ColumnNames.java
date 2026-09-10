package com.dlz.db.internal.util;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** 普通列名比较忽略大小写；保留首次写法和顺序，不折叠带引号的标识符。 */
public final class ColumnNames {
    private static final Pattern ORDINARY = Pattern.compile("[a-zA-Z0-9_.$]+");
    private ColumnNames() {}

    public static boolean same(String left, String right) {
        return Objects.equals(left,right) || left!=null && right!=null
                && ORDINARY.matcher(left).matches() && ORDINARY.matcher(right).matches()
                && left.equalsIgnoreCase(right);
    }
    public static boolean contains(Collection<String> names, String name) {
        return names.stream().anyMatch(existing->same(existing,name));
    }
    /** 返回已有字段的实际键；不存在时保留传入名称。 */
    public static String key(Map<String,?> values, String name) {
        if (values.containsKey(name)) return name;
        for (String existing:values.keySet()) if (same(existing,name)) return existing;
        return name;
    }
    public static <T> void put(Map<String,T> values, String name, T value) {
        values.put(key(values,name),value);
    }
    public static <T> void putAll(Map<String,T> target, Map<String,T> source) {
        source.forEach((name,value)->put(target,name,value));
    }
    public static <T> Map<String,T> copy(Map<String,T> source) {
        Map<String,T> result=new LinkedHashMap<>();
        putAll(result,source);
        return result;
    }
}