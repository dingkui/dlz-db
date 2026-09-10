package com.dlz.db.util;

import com.dlz.db.dialect.DbDialect;
import com.dlz.db.dialect.DialectRegistry;
import lombok.extern.slf4j.Slf4j;

import java.sql.*;
import java.util.regex.Pattern;

/**
 * 基于数据库号段模式的分布式 id 生成器，支持零浪费拼接。
 *
 * <p>核心设计：
 * <ul>
 *   <li><b>乐观锁 CAS</b> — WHERE max_id = ? 条件避免多实例并发冲突</li>
 *   <li><b>零浪费拼接</b> — 本地号段不足时，旧号段剩余与新号段首部连续拼接，不丢弃</li>
 *   <li><b>自动建表 + 自愈</b> — 首次使用或表丢失时自动创建 table_id_segment，并从业务表 MAX(id) 接续</li>
 *   <li><b>多数据源跟随</b> — key 仅用 tableName，数据源切换自动路由到对应库</li>
 * </ul>
 */
@Slf4j
public class NativeSqlUtil {

    public static final Pattern TABLE_NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_.]+$");
    private static final Pattern CONNECTION_TEST_QUERY_PATTERN = Pattern.compile("(?is)^\\s*(?:SELECT|VALUES)\\b.*$");
    private static final Pattern SQL_COMMENT_OR_STATEMENT_SEPARATOR_PATTERN = Pattern.compile(";|--|/\\*|\\*/");

    public static void requireSafeTableName(String tableName) {
        if (tableName == null || !TABLE_NAME_PATTERN.matcher(tableName).matches()) {
            throw new IllegalArgumentException("非法表名: " + tableName);
        }
    }

    /**
     * Restricts connection probes to one read-only statement. This value can be
     * supplied from datasource configuration and must not permit statement chaining.
     */
    public static String requireSafeConnectionTestQuery(String testQuery) {
        String query = testQuery == null ? "SELECT 1" : testQuery.trim();
        if (!CONNECTION_TEST_QUERY_PATTERN.matcher(query).matches()
                || SQL_COMMENT_OR_STATEMENT_SEPARATOR_PATTERN.matcher(query).find()) {
            throw new IllegalArgumentException("数据源测试 SQL 仅支持单条 SELECT 或 VALUES 查询");
        }
        return query;
    }

    /**
     * 根据连接所属数据库的方言返回最后插入的自增 id。
     * <p>仅作为 {@link PreparedStatement#getGeneratedKeys()} 不可用时的兜底。</p>
     */
    public static Long queryLastInsertIdByDialect(Connection conn) {
        String selectLastId;
        try {
            DbDialect dialect = DialectRegistry.resolve(conn.getMetaData(), null);
            if (dialect == null || dialect.generatedKey().lastInsertIdSql() == null) {
                return null;
            }
            selectLastId = dialect.generatedKey().lastInsertIdSql();
        } catch (Exception e) {
            log.debug("获取数据库产品名失败", e);
            return null;
        }
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(selectLastId)) {
            if (rs.next()) {
                return rs.getLong(1);
            }
        } catch (Exception e) {
            log.debug("方言兜底查询最后插入ID失败", e);
        }
        return null;
    }



    /** 原生批处理整批预检；字符串、注释、引用标识符中的问号不计为参数。 */
    public static void validateBatchArgs(String sql, java.util.List<Object[]> rows) {
        String code = com.dlz.db.internal.sql.SqlText.code(sql, true);
        int expected = 0;
        for (int i = 0; i < code.length(); i++) {
            if (code.charAt(i) != '?') continue;
            // 成对问号表示 JDBC 转义的问号运算符。
            if (i + 1 < code.length() && code.charAt(i + 1) == '?') i++;
            else expected++;
        }
        for (int i = 0; i < rows.size(); i++) {
            Object[] args = rows.get(i);
            if (args == null || args.length != expected)
                throw new com.dlz.db.exception.DbParameterException("批处理第 " + (i + 1)
                        + " 行参数数量错误：需要 " + expected + "，实际 " + (args == null ? "null" : args.length));
        }
    }

    public static void bindArgs(PreparedStatement ps, Object... args) throws SQLException {
        if (args == null) return;
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
    }
}
