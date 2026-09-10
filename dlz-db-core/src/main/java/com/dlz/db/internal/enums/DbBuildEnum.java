package com.dlz.db.internal.enums;

import com.dlz.db.internal.condition.Condition;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.internal.sql.SqlText;
import com.dlz.kit.util.JsonUtil;
import com.dlz.db.util.SqlUtil;
import com.dlz.kit.exception.SystemException;
import com.dlz.kit.json.JSONMap;
import com.dlz.kit.util.StringUtils;
import lombok.AllArgsConstructor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@AllArgsConstructor
public enum DbBuildEnum {
    ands("AND #s"),//and多条件语句,
    ors("OR #s"),//or多条件语句,
    muOr("#s"),//多条件语句 OR 拼接
    muAnd("#s"),//多条件语句 AND 拼接,
    sql("(#s)"),//自定义sql,
//    apply("(#s)"),//自定义sql,
    where("WHERE #s");//自定义sql,
    private final String _sql;

//    private static final Pattern PATTERN_INDEX = Pattern.compile("\\{(\\d+)\\}");

    private static final Pattern PREPARED_PARAMETER = Pattern.compile("#\\{(\\w+[.\\w]*)\\}");

    /** 插件片段独立展开和绑定，原始参数名不进入外层参数表。 */
    public static Condition scopedSql(String tableName, String sqlText, JSONMap paras) {
        Condition expanded = sql.build(tableName, SqlText.compact(sqlText).trim(), paras);
        if (expanded == null) return null;
        String sqlTextExpanded = expanded.getRunsql(new ParaMap<>());
        Condition scoped = new Condition(tableName);
        StringBuilder sqlResult = new StringBuilder();
        Matcher matcher = PREPARED_PARAMETER.matcher(SqlText.code(sqlTextExpanded, true));
        int start = 0;
        while (matcher.find()) {
            String key = KeyUtil.getKeyName("where_");
            scoped.addScopedPara(key, JsonUtil.at(paras, matcher.group(1)));
            sqlResult.append(sqlTextExpanded, start, matcher.start()).append("#{").append(key).append('}');
            start = matcher.end();
        }
        return scoped.setRunSql(sqlResult.append(sqlTextExpanded.substring(start)).toString());
    }

    public Condition build(String tableName,String sql, JSONMap paras) {
        switch (this) {
            case sql:
                if (paras != null) paras.keySet().forEach(ParaMap::checkUserPara);
                if (StringUtils.isEmpty(sql)) {
                    return null;
                }
                if (sql.startsWith("key.")) {
                    sql = SqlHolder.getSql(sql);
                }
                sql = sql.replaceAll("\\$\\.", "\\\\\\$\\\\\\.");
                sql = SqlUtil.getConditionStr(sql, paras);
                sql = SqlUtil.replaceSql(sql, paras, 0);
                Condition condition = new Condition(this, tableName);
                condition.setRunSql(buildSql(sql));
                if (paras != null && !paras.isEmpty()) {
                    condition.addParas(paras);
                }
                return condition;
        }
        throw new SystemException("匹配符有误：" + this);
    }

//    public Condition build(String tableName, String sql, Object... paras) {
//        switch (this) {
//            case apply:
//                if (StringUtils.isEmpty(sql)) {
//                    return null;
//                }
//                Condition condition = new Condition(this, tableName);
//                JSONMap paraM = new JSONMap();
//
//                Matcher mat = PATTERN_INDEX.matcher(sql);
//                int start = 0;
//                StringBuilder sb = new StringBuilder();
//                while (mat.find()) {
//                    String index = mat.group(1);
//                    sb.append(sql, start, mat.start());
//                    String key = KeyUtil.getKeyName("apply_");
//                    sb.append("#{" + key + "}");
//                    paraM.put(key, paras[Integer.parseInt(index)]);
//                    start = mat.end();
//                }
//
//                if (start > 0) {
//                    sb.append(sql, start, sql.length());
//                    sql = sb.toString();
//                }
//
//                sql = sql.replaceAll("\\$\\.", "\\\\\\$\\\\\\.");
//                sql = SqlUtil.getConditionStr(sql, paraM);
//                sql = SqlUtil.replaceSql(sql, paraM, 0);
//                condition.setRunSql(buildSql(sql));
//                if (!paraM.isEmpty()) {
//                    condition.addParas(paraM);
//                }
//                return condition;
//        }
//        throw new SystemException("匹配符有误：" + this);
//    }

    public Condition build(String tableName) {
        switch (this) {
            case where:
            case ands:
            case ors:
            case muOr:
            case muAnd:
                return new Condition(this, tableName).setRunSql(_sql);
        }
        throw new SystemException("匹配符有误：" + this);
    }

    public String buildSql(String sql) {
        if (sql.isEmpty()) {
            return "";
        }
        return _sql.replace("#s", sql);
    }

}
