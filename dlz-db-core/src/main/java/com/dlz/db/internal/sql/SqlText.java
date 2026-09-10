package com.dlz.db.internal.sql;

import java.util.Arrays;

/** SQL 词法区域识别；不解析查询语义。 */
public final class SqlText {
    private SqlText() { }

    /** 用等长空格遮住字符串、注释和引用标识符，保留原始字符坐标。 */
    public static String code(String sql, boolean bracketIdentifiers) {
        char[] code = sql.toCharArray();
        for (int i = 0; i < sql.length();) {
            int end = protectedEnd(sql, i, bracketIdentifiers);
            if (end > i) { Arrays.fill(code, i, end, ' '); i = end; }
            else i++;
        }
        return new String(code);
    }

    /** 只遮住注释，保留既有字符串内 ${name} 文本替换能力。 */
    public static String withoutComments(String sql) {
        char[] code = sql.toCharArray();
        for (int i = 0; i < sql.length();) {
            int end = protectedEnd(sql, i, false);
            if (end > i) {
                if (isComment(sql, i)) Arrays.fill(code, i, end, ' ');
                i = end;
            } else i++;
        }
        return new String(code);
    }

    /** 表达式不接受注释；语法区的 # 仅保留 #{name} 参数用途。 */
    public static boolean hasExpressionComment(String sql) {
        for (int i = 0; i < sql.length();) {
            if (isComment(sql, i) || sql.charAt(i) == '#' && !sql.startsWith("#{", i)) return true;
            int end = protectedEnd(sql, i, true);
            i = end > i ? end : i + 1;
        }
        return false;
    }

    private static boolean isComment(String sql, int i) {
        return sql.startsWith("--", i) || sql.startsWith("/*", i);
    }

    /** 压缩语法区空白；字符串、引用标识符和有语义的注释保持原样。 */
    public static String compact(String sql) {
        StringBuilder result = new StringBuilder(sql.length());
        boolean space = false;
        for (int i = 0; i < sql.length();) {
            int end = protectedEnd(sql, i, true);
            if (end > i) {
                if (isComment(sql, i) && !sql.startsWith("/*+", i) && !sql.startsWith("/*!", i)) {
                    space = true; i = end; continue;
                }
                if (space) result.append(' ');
                result.append(sql, i, end);
                space = false; i = end;
            } else if (Character.isWhitespace(sql.charAt(i))) {
                space = true; i++;
            } else {
                if (space) result.append(' ');
                result.append(sql.charAt(i++)); space = false;
            }
        }
        if (space) result.append(' ');
        return result.toString();
    }
    /** 跳过空白和注释，读取完整的首个关键字。 */
    public static String firstKeyword(String sql) {
        String code = code(sql, true).trim();
        int end = 0;
        while (end < code.length() && (Character.isLetterOrDigit(code.charAt(end)) || code.charAt(end) == '_')) end++;
        return code.substring(0, end).toUpperCase(java.util.Locale.ROOT);
    }
    public static int protectedEnd(String sql, int start, boolean bracketIdentifiers) {
        char c = sql.charAt(start);
        int length = sql.length();
        if (start + 1 < length && c == '-' && sql.charAt(start + 1) == '-') {
            int end = start + 2;
            while (end < length && sql.charAt(end) != '\n' && sql.charAt(end) != '\r') end++;
            return end;
        }
        if (start + 1 < length && c == '/' && sql.charAt(start + 1) == '*') {
            int depth = 1;
            for (int i = start + 2; i < length - 1; i++) {
                if (sql.charAt(i) == '/' && sql.charAt(i + 1) == '*') { depth++; i++; }
                else if (sql.charAt(i) == '*' && sql.charAt(i + 1) == '/') {
                    if (--depth == 0) return i + 2;
                    i++;
                }
            }
            return length;
        }
        // PostgreSQL dollar quote，不将 ${name} 当作引号。
        if (c == '$') {
            int end = start + 1;
            if (end < length && (Character.isLetter(sql.charAt(end)) || sql.charAt(end) == '_')) {
                do { end++; } while (end < length && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == '_'));
            }
            if (end < length && sql.charAt(end) == '$') {
                String delimiter = sql.substring(start, end + 1);
                int close = sql.indexOf(delimiter, end + 1);
                return close < 0 ? length : close + delimiter.length();
            }
        }
        // Oracle q'[...]' 等替代引号。
        if ((c == 'q' || c == 'Q') && start + 2 < length && sql.charAt(start + 1) == '\'') {
            char open = sql.charAt(start + 2);
            char close = open == '[' ? ']' : open == '(' ? ')' : open == '{' ? '}' : open == '<' ? '>' : open;
            int end = sql.indexOf("" + close + '\'', start + 3);
            return end < 0 ? length : end + 2;
        }
        if (c == '\'' || c == '"' || c == '`' || bracketIdentifiers && c == '[') {
            char close = c == '[' ? ']' : c;
            for (int i = start + 1; i < length; i++) {
                char next = sql.charAt(i);
                if (next == '\\' && c != '[') { i++; continue; }
                if (next == close) {
                    if (i + 1 < length && sql.charAt(i + 1) == close) { i++; continue; }
                    return i + 1;
                }
            }
            return length;
        }
        return start;
    }
}