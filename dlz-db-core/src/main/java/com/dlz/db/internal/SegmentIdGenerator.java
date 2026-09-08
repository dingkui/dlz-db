package com.dlz.db.internal;

import com.dlz.db.exception.DbException;
import com.dlz.db.DB;
import com.dlz.db.util.NativeSqlUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class SegmentIdGenerator {

    private final ConcurrentHashMap<SegmentKey, SegmentBuffer> bufferMap = new ConcurrentHashMap<>();
    private final int defaultStep;

    public SegmentIdGenerator(int defaultStep) {
        if (defaultStep <= 0) throw new IllegalArgumentException("号段步长必须大于 0");
        this.defaultStep = defaultStep;
    }

    public long nextId(String tableName, long count) {
        return nextId(tableName, "id", count);
    }

    public long nextId(String tableName, String idColumn, long count) {
        NativeSqlUtil.requireSafeTableName(tableName);
        NativeSqlUtil.requireSafeTableName(idColumn);
        if (count <= 0 || count > Integer.MAX_VALUE) throw new IllegalArgumentException("取号数量必须在 1 到 Integer.MAX_VALUE 之间");
        com.dlz.db.core.ds.DataSourceConfig config = DB.ds.getCurrentConfig();
        SegmentKey key = new SegmentKey(config, config.getDataSource(), config.getSchema(), tableName);
        SegmentBuffer buffer = bufferMap.computeIfAbsent(key, k -> new SegmentBuffer(k.source, tableName, idColumn, defaultStep));
        if (!buffer.idColumn.equals(idColumn)) throw new IllegalArgumentException("同一表的号段主键列不一致: " + tableName);
        return buffer.nextIds(count);
    }

    /** 数据源替换或关闭后，释放其尚未使用的号段。 */
    public void clear(com.dlz.db.core.ds.DataSourceConfig config) {
        bufferMap.keySet().removeIf(key -> key.config == config);
    }

    private static final class SegmentKey {
        final com.dlz.db.core.ds.DataSourceConfig config;
        final javax.sql.DataSource source;
        final String schema, table;
        SegmentKey(com.dlz.db.core.ds.DataSourceConfig config, javax.sql.DataSource source, String schema, String table) {
            this.config = config; this.source = source; this.schema = schema; this.table = table;
        }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof SegmentKey)) return false;
            SegmentKey key = (SegmentKey) other;
            return config == key.config && source == key.source
                    && java.util.Objects.equals(schema, key.schema) && table.equals(key.table);
        }
        @Override public int hashCode() {
            return java.util.Objects.hash(System.identityHashCode(config), System.identityHashCode(source), schema, table);
        }
    }

    private static class SegmentBuffer {
        private final javax.sql.DataSource source;
        private final String tableName;
        private final String idColumn;
        private volatile DbException failure;
        private final int step;
        private volatile long max;        // 当前号段在 DB 中的 max_id 值（号段上限）
        private final AtomicLong current; // 下一个将要分配的 id

        SegmentBuffer(javax.sql.DataSource source, String tableName, String idColumn, int step) {
            this.source = source;
            this.tableName = tableName;
            this.idColumn = idColumn;
            this.step = step;
            // 延迟到首次取号再访问数据库，大批量请求只申请一次号段。
            this.current = new AtomicLong(1);
        }

        /** 只有明确提交且连接正常归还的号段，才能交给内存分配器。 */
        private long fetchFromDb(int size) {
            for (int attempt = 1; attempt <= 5; attempt++) {
                try {
                    return reserveCommitted(size);
                } catch (RetryReservation e) {
                    // 回滚或关闭失败时，不能把连接异常当成普通竞争继续重试。
                    if (attempt == 5 || e.getSuppressed().length != 0) {
                        throw new DbException("号段竞争重试失败: " + tableName, 1004, e);
                    }
                    try {
                        Thread.sleep(10L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        interrupted.addSuppressed(e);
                        throw new DbException("号段取号被中断: " + tableName, 1004, interrupted);
                    }
                } catch (java.sql.SQLException e) {
                    throw new DbException("号段预留失败: " + tableName, 1004, e);
                }
            }
            throw new IllegalStateException("号段重试次数异常");
        }

        private long reserveCommitted(int size) throws java.sql.SQLException {
            if (Thread.currentThread().isInterrupted()) {
                throw new DbException("号段取号被中断: " + tableName, 1004);
            }
            try (Connection connection = source.getConnection()) {
                boolean started = false;
                boolean committing = false;
                try {
                    connection.setAutoCommit(false);
                    started = true;
                    long base = reserve(connection, size);
                    committing = true;
                    connection.commit();
                    return base;
                } catch (java.sql.SQLException | RuntimeException | Error e) {
                    boolean rolledBack = false;
                    if (started) {
                        try {
                            connection.rollback();
                            rolledBack = true;
                        } catch (Throwable rollbackFailure) {
                            if (rollbackFailure != e) e.addSuppressed(rollbackFailure);
                        }
                    }
                    // 提交结果不确定时不重试、不发布；下一次从数据库重新竞争号段。
                    if (!committing && rolledBack && e instanceof java.sql.SQLException
                            && isRetryable((java.sql.SQLException) e)) {
                        if (e instanceof RetryReservation) throw (RetryReservation) e;
                        throw new RetryReservation((java.sql.SQLException) e);
                    }
                    throw e;
                }
            }
        }

        private long reserve(Connection connection, int size) throws java.sql.SQLException {
            Long base;
            try {
                // 已使用的号段优先直接 CAS，正常补段只需要一次 UPDATE。
                if (max > 0 && update(connection,
                        "UPDATE sys_seq SET id = ? WHERE k = ? AND id = ?",
                        checkedUpper(max, size), tableName, max) == 1) return max;
                base = getId(connection, "SELECT id FROM sys_seq WHERE k = ?", tableName);
            } catch (java.sql.SQLException e) {
                if (!isMissingTable(e)) throw e;
                if (max > 0) throw corrupt("号段表丢失，禁止自动重建", e);
                update(connection, "CREATE TABLE IF NOT EXISTS sys_seq "
                        + "(k VARCHAR(64) PRIMARY KEY, id BIGINT NOT NULL DEFAULT 0)");
                base = getId(connection, "SELECT id FROM sys_seq WHERE k = ?", tableName);
            }
            if (base == null) {
                if (max > 0) throw corrupt("号段记录丢失，禁止自动重建", null);
                // 仅首次初始化读取业务表；无列、权限等错误必须原样保留，不能当成空表。
                base = getTableMaxId(connection);
                long upper = checkedUpper(base, size);
                try {
                    update(connection, "INSERT INTO sys_seq (k, id) VALUES (?, ?)", tableName, upper);
                } catch (java.sql.SQLException e) {
                    if (isDuplicateKey(e)) throw new RetryReservation(e);
                    throw e;
                }
                return base;
            }
            if (base < max) throw corrupt("号段上限发生回退", null);
            if (update(connection, "UPDATE sys_seq SET id = ? WHERE k = ? AND id = ?",
                    checkedUpper(base, size), tableName, base) != 1) {
                throw new RetryReservation(new java.sql.SQLException("号段 CAS 竞争失败", "40001"));
            }
            return base;
        }

        private DbException corrupt(String reason, Throwable cause) {
            DbException error = new DbException(reason + "，停止取号: " + tableName, 1004, cause);
            failure = error;
            return error;
        }

        private long getTableMaxId(Connection connection) throws java.sql.SQLException {
            try {
                Long value = getId(connection, "SELECT MAX(" + quote(idColumn) + ") FROM " + quote(tableName));
                return value == null ? 0 : Math.max(0, value);
            } catch (java.sql.SQLException e) {
                // 允许在新业务表建成前初始化序列，其他 SQL 错误不吞掉。
                if (isMissingTable(e)) return 0;
                throw e;
            }
        }

        private String quote(String name) {
            return "`" + name + "`";
        }

        private int update(Connection connection, String sql, Object... args) throws java.sql.SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                NativeSqlUtil.bindArgs(statement, args);
                return statement.executeUpdate();
            }
        }

        private Long getId(Connection connection, String sql, Object... args) throws java.sql.SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                NativeSqlUtil.bindArgs(statement, args);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) return null;
                    long value = result.getLong(1);
                    return result.wasNull() ? null : value;
                }
            }
        }

        private boolean isMissingTable(java.sql.SQLException e) {
            return e.getErrorCode() == 1146 || "42S02".equals(e.getSQLState())
                    || (e.getErrorCode() == 1 && e.getMessage() != null
                    && e.getMessage().contains("no such table:"));
        }

        private boolean isDuplicateKey(java.sql.SQLException e) {
            String message = e.getMessage();
            return e.getErrorCode() == 1062 || "23505".equals(e.getSQLState())
                    || (message != null && (message.contains("SQLITE_CONSTRAINT_PRIMARYKEY")
                    || message.contains("SQLITE_CONSTRAINT_UNIQUE")));
        }

        private boolean isRetryable(java.sql.SQLException e) {
            int code = e.getErrorCode();
            return e instanceof RetryReservation || "40001".equals(e.getSQLState())
                    || code == 1213 || code == 1205 || (code & 255) == 5 || (code & 255) == 6;
        }

        private static class RetryReservation extends java.sql.SQLException {
            RetryReservation(java.sql.SQLException cause) {
                super(cause.getMessage(), cause.getSQLState(), cause.getErrorCode(), cause);
            }
        }

        private long checkedUpper(long base, int size) {
            // 留出 Long.MAX_VALUE 作为游标结束值，避免最后一次领取使游标溢出。
            if (base < 0 || base > Long.MAX_VALUE - 1 - size) {
                throw new DbException("号段超过可分配范围: " + tableName, 1004);
            }
            return base + size;
        }

        // ==================== id 分发（核心重构） ====================

        /**
         * 批量获取 N 个连续 id 的终止值。
         */
        long nextIds(long count) {
            while (true) {
                if (failure != null) throw failure;
                long cur = current.get();
                long remaining = max - cur + 1;

                // 1. 本地充足：纯内存 CAS 无锁分配 (99% 路径)
                if (remaining >= count) {
                    // 尝试原子更新，成功则返回，失败则自旋重试
                    if (current.compareAndSet(cur, cur + count)) {
                        return cur + count - 1;
                    }
                    continue;
                }

                // 2. 本地不足：加锁触发 DB 扩容 (1% 路径)
                synchronized (this) {
                    if (failure != null) throw failure;
                    // 【双重检查 DCL】可能排队期间其他线程已经扩容完毕
                    if (max - current.get() + 1 >= count) {
                        continue;
                    }

                    int loadStep = (int) Math.max(this.step, count);
                    long oldMaxFromDb = fetchFromDb(loadStep);
                    long newMax = checkedUpper(oldMaxFromDb, loadStep);
                    long resultEndId;
                    if (oldMaxFromDb == this.max) {
                        // 补段期间仍可消费旧号段；原子领取，避免覆盖其他线程刚推进的游标。
                        resultEndId = current.getAndAdd(count) + count - 1;
                    } else {
                        if (oldMaxFromDb < this.max) {
                            throw corrupt("号段上限发生回退", null);
                        }
                        // 其他实例已领取中间号段，放弃旧尾段后从新号段开始。
                        resultEndId = oldMaxFromDb + count;
                        current.set(resultEndId + 1);
                    }
                    // 先推进游标再发布上限，快路径只能访问已经提交并领取完毕的区间。
                    this.max = newMax;

                    return resultEndId;
                }
            }
        }
    }
}
