package com.dlz.db.internal.util;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** 字段身份统一去双引号、反引号并转小写；SQL 名称单独保留最后输入的写法。 */
public final class ColumnNames {
    private ColumnNames() {}
    public static String normalize(String name) {
        return name==null ? null : name.replace("\"", "").replace("`", "").toLowerCase(Locale.ROOT);
    }
    public static boolean same(String left,String right) {return Objects.equals(normalize(left),normalize(right));}
    public static boolean contains(Collection<String> names,String name) {
        return names.stream().anyMatch(existing->same(existing,name));
    }
    public static String key(Map<String,?> values,String name) {
        if (values.containsKey(name)) return name;
        for (String existing:values.keySet()) if (same(existing,name)) return existing;
        return name;
    }
    /** 更新执行名称和值，保留该字段首次加入的位置。 */
    public static <T> void put(Map<String,T> values,String name,T value) {
        String existing=key(values,name);
        if (Objects.equals(existing,name)) {values.put(name,value);return;}
        Map<String,T> ordered=new LinkedHashMap<>();
        values.forEach((column,old)->ordered.put(column.equals(existing)?name:column,column.equals(existing)?value:old));
        values.clear();values.putAll(ordered);
    }
    public static <T> void putAll(Map<String,T> target,Map<String,T> source) {
        source.forEach((name,value)->put(target,name,value));
    }
    public static <T> Map<String,T> copy(Map<String,T> source) {
        Map<String,T> result=new LinkedHashMap<>();putAll(result,source);return result;
    }
    /** 桩点快照和元数据索引仅使用规范化键。 */
    public static <T> Map<String,T> normalized(Map<String,T> source) {
        Map<String,T> result=new LinkedHashMap<>();
        source.forEach((name,value)->result.put(normalize(name),value));
        return result;
    }
}