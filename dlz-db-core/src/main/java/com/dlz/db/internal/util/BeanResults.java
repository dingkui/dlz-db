package com.dlz.db.internal.util;

import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.model.ResultMap;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.kit.json.JSONMap;
import com.dlz.kit.util.system.ConvertUtil;
import com.dlz.kit.util.system.FieldReflections;
import java.lang.reflect.Field;
import java.util.*;

/** 查询结果转实体：复用写入字段映射，不改动原始结果或全局 JSON 转换规则。 */
public final class BeanResults {
    private BeanResults() { }

    public static <T> T bean(ResultMap row, Class<T> type) {
        return row == null ? null : ConvertUtil.convert(remap(row, mapping(type)), type);
    }

    public static <T> List<T> beans(List<ResultMap> rows, Class<T> type) {
        Map<String, List<String>> mapping = mapping(type);
        List<T> result = new ArrayList<>(rows.size());
        for (ResultMap row : rows) result.add(ConvertUtil.convert(remap(row, mapping), type));
        return result;
    }

    /** 每次结果转换准备一次，沿用本次查询的列名转换器，不依赖目标类必须对应真实表。 */
    private static Map<String, List<String>> mapping(Class<?> type) {
        Map<String, List<String>> mapping = new LinkedHashMap<>();
        if (Map.class.isAssignableFrom(type) || type.getName().startsWith("java.")) return mapping;
        for (Field field : FieldReflections.getFields(type)) {
            String column = PojoCache.getDbName(field);
            if (column.isEmpty()) continue;
            column = column.replace("\"", "").replace("`", "");
            mapping.put(field.getName(), Arrays.asList(
                    ColumnNames.normalize(field.getName()),
                    ColumnNames.normalize(DbConvertUtil.toFieldName(field.getName())),
                    ColumnNames.normalize(DbConvertUtil.toFieldName(column)),
                    ColumnNames.normalize(column)));
        }
        return mapping;
    }

    private static Map<String, Object> remap(ResultMap row, Map<String, List<String>> mapping) {
        if (mapping.isEmpty()) return row;
        Map<String, Object> source = ColumnNames.normalized(row);
        JSONMap result = new JSONMap(row);
        mapping.forEach((property, keys) -> {
            // 已有属性名（含显式 AS 和显式 NULL）优先，其他字段仅从原始结果取值。
            if (row.containsKey(property)) return;
            for (String key : keys) {
                if (source.containsKey(key)) {
                    result.put(property, source.get(key));
                    break;
                }
            }
        });
        return result;
    }
}