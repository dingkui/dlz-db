package com.dlz.db.internal.sql;

import com.dlz.db.exception.DbException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 统计原查询的结果行数；不通过删除投影来猜测查询语义。 */
public final class CountSql {
    private static final Pattern TOKENS = Pattern.compile("[A-Za-z_][A-Za-z_0-9]*|[();]");
    private static final Pattern WRITES = Pattern.compile("(?i)\\b(INSERT|UPDATE|DELETE|MERGE|INTO)\\b");
    private CountSql() { }

    public static String wrap(String input) {
        if (input == null) throw unsupported();
        String sql = SqlText.compact(input).trim();
        String code = SqlText.code(sql, true);
        int last = code.length() - 1;
        while (last >= 0 && Character.isWhitespace(code.charAt(last))) last--;
        if (last >= 0 && code.charAt(last) == ';') {
            sql = sql.substring(0, last) + sql.substring(last + 1);
            code = SqlText.code(sql, true);
        }
        String first = SqlText.firstKeyword(sql);
        if ((!first.equals("SELECT") && !first.equals("WITH")) || WRITES.matcher(code).find()) throw unsupported();
        int depth = 0, select = -1, order = -1;
        boolean limited = false;
        Matcher tokens = TOKENS.matcher(code);
        while (tokens.find()) {
            String token = tokens.group().toUpperCase(java.util.Locale.ROOT);
            if (token.equals(";")) throw unsupported();
            if (token.equals("(")) { depth++; continue; }
            if (token.equals(")")) { if (--depth < 0) throw unsupported(); continue; }
            if (depth != 0) continue;
            if (select < 0 && token.equals("SELECT")) select = tokens.start();
            if (select < 0) continue;
            if (token.equals("FOR") || token.equals("OPTION")) throw unsupported();
            if (token.equals("LIMIT") || token.equals("OFFSET") || token.equals("FETCH") || token.equals("TOP")) limited = true;
            if (token.equals("ORDER") && code.substring(tokens.end()).matches("(?is)^\\s+BY\\b.*")) order = tokens.start();
        }
        if (depth != 0 || select < 0) throw unsupported();
        if (order >= 0 && !limited) {
            String suffix = code.substring(order);
            // 不能只删除带参数的排序而保留原参数数组，显式统计可避免歧义。
            if (suffix.indexOf('?') >= 0 || suffix.contains("#{") || suffix.contains("${")) throw unsupported();
            sql = sql.substring(0, order).trim();
        }
        // CTE 保留在外层，兼容不允许在派生表内部声明 WITH 的数据库。
        String prefix = first.equals("WITH") ? sql.substring(0, select) : "";
        String query = first.equals("WITH") ? sql.substring(select) : sql;
        return prefix + "SELECT COUNT(*) FROM (" + query.trim() + ") dlz_count";
    }

    private static DbException unsupported() {
        return new DbException("此 SQL 不支持自动统计，请使用显式 COUNT 查询和 queryPage(total)", 1002);
    }
}