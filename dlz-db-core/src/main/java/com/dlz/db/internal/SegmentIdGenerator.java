package com.dlz.db.internal;

import com.dlz.db.exception.DbException;
import com.dlz.db.DB;
import com.dlz.db.util.NativeSqlUtil;
import com.dlz.db.core.ITxExecutor;
import com.dlz.db.core.ds.DataSourceConfig;
import com.dlz.db.internal.holder.DBHolder;
import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.function.IntSupplier;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class SegmentIdGenerator {

    private final ConcurrentHashMap<SegmentKey, SegmentBuffer> bufferMap = new ConcurrentHashMap<>();
    private final IntSupplier stepSupplier;

    public SegmentIdGenerator(int defaultStep) {
        if (defaultStep <= 0) throw new IllegalArgumentException("号段步长必须大于 0");
        this.stepSupplier = () -> defaultStep;
    }

    /** 配置只在创建表的本地缓冲区时读取，运行中不调整已预留的号段。 */
    public SegmentIdGenerator(IntSupplier stepSupplier) {
        this.stepSupplier = java.util.Objects.requireNonNull(stepSupplier);
    }

    public long nextId(String tableName, long count) {
        return nextId(tableName, "id", count);
    }

    public long nextId(String tableName, String idColumn, long count) {
        NativeSqlUtil.requireSafeTableName(tableName);
        NativeSqlUtil.requireSafeTableName(idColumn);
        if (count <= 0 || count > Integer.MAX_VALUE) throw new IllegalArgumentException("取号数量必须在 1 到 Integer.MAX_VALUE 之间");
        DataSourceConfig config = DB.ds.getCurrentConfig();
        SegmentKey key = new SegmentKey(config, config.getDataSource(), config.getSequenceDataSource(), config.getSchema(), tableName);
        SegmentBuffer buffer = bufferMap.computeIfAbsent(key, k -> new SegmentBuffer(k, idColumn, stepSupplier.getAsInt()));
        if (!buffer.idColumn.equals(idColumn)) throw new IllegalArgumentException("同一表的号段主键列不一致: " + tableName);
        return buffer.nextIds(count);
    }

    /** 数据源替换或关闭后，释放其尚未使用的号段。 */
    public void clear(DataSourceConfig config) {
        bufferMap.keySet().removeIf(key -> key.config == config);
    }

    private static final class SegmentKey {
        final DataSourceConfig config;
        final DataSource businessSource, source;
        final String schema, table;
        SegmentKey(DataSourceConfig config, DataSource businessSource, DataSource source, String schema, String table) {
            this.config = config; this.businessSource = businessSource; this.source = source;
            this.schema = schema; this.table = table;
        }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof SegmentKey)) return false;
            SegmentKey key = (SegmentKey) other;
            return config == key.config && businessSource == key.businessSource && source == key.source
                    && java.util.Objects.equals(schema, key.schema) && table.equals(key.table);
        }
        @Override public int hashCode() {
            return java.util.Objects.hash(System.identityHashCode(config), System.identityHashCode(businessSource),
                    System.identityHashCode(source), schema, table);
        }
    }

    private static class SegmentBuffer {
        private final SegmentKey key;
        private final String tableName;
        private final String idColumn;
        private volatile DbException failure;
        private final int step;
        private volatile long max;        // 当前号段在 DB 中的 max_id 值（号段上限）
        private final AtomicLong current; // 下一个将要分配的 id

        SegmentBuffer(SegmentKey key, String idColumn, int step) {
            if (step <= 0) throw new IllegalArgumentException("号段步长必须大于 0");
            this.key = key;
            this.tableName = key.table;
            this.idColumn = idColumn;
            this.step = step;
            // 延迟到首次取号再访问数据库，大批量请求只申请一次号段。
            this.current = new AtomicLong(1);
        }

        /** 只有明确提交且连接正常归还的号段，才能交给内存分配器。 */
        private long fetchFromDb(int size) {
            ITxExecutor executor = DBHolder.getTxExecutor(key.config);
            if ("sqlite".equals(key.config.getDialect().id()) && executor.hasBinding(key.businessSource)) {
                throw new DbException("SQLite 业务事务内号段不足，请在事务外预先分配 ID，或使用 IdType.AUTO: " + tableName, 1004);
            }
            for (int attempt = 1; attempt <= 5; attempt++) {
                try {
                    return reserveCommitted(executor, size);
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
                } catch (SQLException e) {
                    throw new DbException("号段预留失败: " + tableName, 1004, e);
                }
            }
            throw new IllegalStateException("号段重试次数异常");
        }

        private long reserveCommitted(ITxExecutor executor, int size) throws SQLException {
            if (Thread.currentThread().isInterrupted()) {
                throw new DbException("号段取号被中断: " + tableName, 1004);
            }
            try (Connection connection = executor.openIndependentConnection(key.source)) {
                boolean started = false;
                boolean committing = false;
                try {
                    connection.setAutoCommit(false);
                    started = true;
                    long base = reserve(connection, size);
                    committing = true;
                    connection.commit();
                    return base;
                } catch (SQLException | RuntimeException | Error e) {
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
                    if (!committing && rolledBack && e instanceof SQLException
                            && isRetryable((SQLException) e)) {
                        if (e instanceof RetryReservation) throw (RetryReservation) e;
                        throw new RetryReservation((SQLException) e);
                    }
                    throw e;
                }
            }
        }

        private long reserve(Connection connection, int size) throws SQLException {
            Long base;
            try {
                // 已使用的号段优先直接 CAS，正常补段只需要一次 UPDATE。
                if (max > 0 && update(connection,
                        "UPDATE sys_seq SET id = ? WHERE k = ? AND id = ?",
                        checkedUpper(max, size), tableName, max) == 1) return max;
                base = getStoredUpper(connection);
            } catch (SQLException e) {
                if (!isMissingTable(e)) throw e;
                if (max > 0) throw corrupt("号段表丢失，禁止自动重建", e);
                update(connection, "CREATE TABLE IF NOT EXISTS sys_seq "
                        + "(k VARCHAR(64) PRIMARY KEY, id BIGINT NOT NULL DEFAULT 0)");
                base = getStoredUpper(connection);
            }
            if (base == null) {
                if (max > 0) throw corrupt("号段记录丢失，禁止自动重建", null);
                // 仅首次初始化读取业务表；无列、权限等错误必须原样保留，不能当成空表。
                base = getTableMaxId(connection);
                long upper = checkedUpper(base, size);
                try {
                    update(connection, "INSERT INTO sys_seq (k, id) VALUES (?, ?)", tableName, upper);
                } catch (SQLException e) {
                    if (isDuplicateKey(e)) throw new RetryReservation(e);
                    throw e;
                }
                return base;
            }
            if (base < max) throw corrupt("号段上限发生回退", null);
            if (update(connection, "UPDATE sys_seq SET id = ? WHERE k = ? AND id = ?",
                    checkedUpper(base, size), tableName, base) != 1) {
                throw new RetryReservation(new SQLException("号段 CAS 竞争失败", "40001"));
            }
            return base;
        }

        private Long getStoredUpper(Connection connection) throws SQLException {
            // MySQL 竞争后锁定当前行，避免多个实例反复读取旧上限导致 CAS 饥饿。
            String lock = "mysql".equals(key.config.getDialect().id()) ? " FOR UPDATE" : "";
            return getId(connection, "SELECT id FROM sys_seq WHERE k = ?" + lock, tableName);
        }

        private DbException corrupt(String reason, Throwable cause) {
            DbException error = new DbException(reason + "，停止取号: " + tableName, 1004, cause);
            failure = error;
            return error;
        }

        private long getTableMaxId(Connection connection) throws SQLException {
            try {
                Long value = getId(connection, "SELECT MAX(" + quote(idColumn) + ") FROM " + quote(tableName));
                return value == null ? 0 : Math.max(0, value);
            } catch (SQLException e) {
                // 允许在新业务表建成前初始化序列，其他 SQL 错误不吞掉。
                if (isMissingTable(e)) return 0;
                throw e;
            }
        }

        private String quote(String name) {
            return "`" + name + "`";
        }

        private int update(Connection connection, String sql, Object... args) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                NativeSqlUtil.bindArgs(statement, args);
                return statement.executeUpdate();
            }
        }

        private Long getId(Connection connection, String sql, Object... args) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                NativeSqlUtil.bindArgs(statement, args);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) return null;
                    long value = result.getLong(1);
                    return result.wasNull() ? null : value;
                }
            }
        }

        private boolean isMissingTable(SQLException e) {
            return e.getErrorCode() == 1146 || "42S02".equals(e.getSQLState())
                    || e.getErrorCode() == 1 && e.getMessage() != null
                    && e.getMessage().contains("no such table:");
        }

        private boolean isDuplicateKey(SQLException e) {
            String message = e.getMessage();
            return e.getErrorCode() == 1062 || "23505".equals(e.getSQLState())
                    || message != null && (message.contains("SQLITE_CONSTRAINT_PRIMARYKEY")
                    || message.contains("SQLITE_CONSTRAINT_UNIQUE"));
        }

        private boolean isRetryable(SQLException e) {
            int code = e.getErrorCode();
            return e instanceof RetryReservation || "40001".equals(e.getSQLState())
                    || code == 1213 || code == 1205
                    || "sqlite".equals(key.config.getDialect().id()) && ((code & 255) == 5 || (code & 255) == 6);
        }

        private static class RetryReservation extends SQLException {
            RetryReservation(SQLException cause) {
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
