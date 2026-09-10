package com.dlz.test.db.cases.id_strategy;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.exception.DbException;
import com.dlz.db.internal.SegmentIdGenerator;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** 用真实数据库和 JDBC 故障注入验证号段的提交边界。 */
class SegmentPersistenceTest extends BaseDBTest {
    private static final String SOURCE = "segment-persistence";
    @TempDir Path directory;
    FaultSource source;

    @BeforeEach void initialize() throws Exception {
        SQLiteDataSource raw = new SQLiteDataSource();
        String url = "jdbc:sqlite:" + directory.resolve("sequence.db");
        raw.setUrl(url);
        source = new FaultSource(raw);
        DataSourceProperty p = new DataSourceProperty();
        p.setName(SOURCE); p.setUrl(url); p.setDriverClassName("org.sqlite.JDBC");
        DB.ds.setDataSource(p);
        DB.ds.use(SOURCE, () -> DB.ds.getCurrentConfig().setDataSource(source));
        sql("CREATE TABLE orders(id INTEGER PRIMARY KEY)");
        sql("CREATE TABLE sys_seq(k VARCHAR(64) PRIMARY KEY, id BIGINT NOT NULL)");
    }

    @AfterEach void close() { DB.ds.removeDataSource(SOURCE); }

    long next(SegmentIdGenerator generator, long count) {
        return DB.ds.use(SOURCE, () -> generator.nextId("orders", count));
    }

    void sql(String sql) throws Exception {
        try (Connection c = source.delegate.getConnection(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    long upper() throws Exception {
        try (Connection c = source.delegate.getConnection(); Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT COALESCE(MAX(id),0) FROM sys_seq WHERE k='orders'")) {
            assertTrue(r.next()); return r.getLong(1);
        }
    }

    @Test void disabledAutoCommitStillPersistsEveryReservation() throws Exception {
        source.autoCommit = false;
        assertEquals(1, next(new SegmentIdGenerator(10), 1));
        assertEquals(11, next(new SegmentIdGenerator(10), 1));
        assertEquals(20, upper());
        assertEquals(2, source.connections.get(), "每次成功预留只借用一次连接");
    }

    @Test void failedCommitDoesNotPublishAndDoesNotRetry() throws Exception {
        source.fault = "commit";
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        DbException failure = assertThrows(DbException.class, () -> next(generator, 1));
        assertTrue(hasMessage(failure, "提交前故障"));
        assertEquals(1, source.connections.get());
        assertEquals(0, upper());
        assertEquals(1, next(generator, 1));
        assertEquals(10, upper());
    }

    @Test void uncertainCommitDiscardsTheUnpublishedSegment() throws Exception {
        source.fault = "afterCommit";
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertThrows(DbException.class, () -> next(generator, 1));
        assertEquals(1, source.connections.get(), "提交异常即使可重试也不能自动重试");
        assertEquals(10, upper(), "模拟数据库已提交，但客户端收到异常");
        assertEquals(11, next(generator, 1));
    }

    @Test void closeFailureDoesNotPublishTheReservedSegment() throws Exception {
        source.fault = "close";
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertThrows(DbException.class, () -> next(generator, 1));
        assertEquals(10, upper());
        assertEquals(11, next(generator, 1));
    }

    @Test void rollbackFailurePreservesTheOriginalCauseAndCleanupFailure() {
        source.fault = "commitAndRollback";
        DbException failure = assertThrows(DbException.class, () -> next(new SegmentIdGenerator(10), 1));
        assertTrue(hasMessage(failure, "提交前故障"));
        assertTrue(hasMessage(failure, "回滚故障"));
        assertEquals(1, source.connections.get());
        assertEquals(0, source.autoCommitResets.get(), "回滚失败后不可通过恢复自动提交间接提交");
    }

    @Test void missingRowStopsThisBufferUntilExplicitReinitialization() throws Exception {
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertEquals(1, next(generator, 1));
        sql("DELETE FROM sys_seq WHERE k='orders'");
        assertThrows(DbException.class, () -> next(generator, 10));
        assertEquals(0, upper(), "禁止用 MAX(id) 静默重建被删除的运行中序列");
        int opened = source.connections.get();
        assertThrows(DbException.class, () -> next(generator, 1), "发现损坏后也不继续发旧缓存");
        assertEquals(opened, source.connections.get());
    }

    @Test void missingTableIsNotRecreatedAfterAReservation() throws Exception {
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertEquals(10, next(generator, 10));
        sql("DROP TABLE sys_seq");
        assertThrows(DbException.class, () -> next(generator, 1));
        assertThrows(SQLException.class, this::upper);
    }

    @Test void backwardUpperBoundIsRejectedBeforeAnyWrite() throws Exception {
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertEquals(10, next(generator, 10));
        sql("UPDATE sys_seq SET id=0 WHERE k='orders'");
        assertThrows(DbException.class, () -> next(generator, 1));
        assertEquals(0, upper());
    }

    @Test void overflowIsRejectedWithoutChangingThePersistedUpperBound() throws Exception {
        long base = Long.MAX_VALUE - 3;
        sql("INSERT INTO sys_seq VALUES('orders'," + base + ")");
        SegmentIdGenerator generator = new SegmentIdGenerator(2);
        assertEquals(Long.MAX_VALUE - 1, next(generator, 2));
        assertThrows(DbException.class, () -> next(generator, 1));
        assertEquals(Long.MAX_VALUE - 1, upper());
    }

    @Test void invalidPersistedUpperBoundIsNotAllocated() throws Exception {
        sql("INSERT INTO sys_seq VALUES('orders',-1)");
        assertThrows(DbException.class, () -> next(new SegmentIdGenerator(10), 1));
        assertEquals(-1, upper());
    }

    @Test void primaryKeyReadFailuresKeepTheirCause() throws Exception {
        sql("DROP TABLE orders");
        sql("CREATE TABLE orders(order_no INTEGER PRIMARY KEY)");
        DbException failure = assertThrows(DbException.class, () -> next(new SegmentIdGenerator(10), 1));
        assertTrue(hasMessage(failure, "no such column"));
        assertEquals(0, upper());
        assertEquals(1, source.connections.get(), "列错误不当作插入冲突重试");
    }

    @TableName("custom_orders")
    public static class CustomOrder {
        @TableId(value = "order_no", type = IdType.SEQ) public Long number;
        public String label = "test";
    }

    @Test void entityPrimaryKeyColumnSeedsSingleAndBatchInserts() throws Exception {
        sql("CREATE TABLE custom_orders(order_no INTEGER PRIMARY KEY, label TEXT)");
        sql("INSERT INTO custom_orders VALUES(7000,'existing')");
        DB.ds.use(SOURCE, () -> {
            CustomOrder single = new CustomOrder();
            DB.pojo.insertOrUpdateById(single);
            assertEquals(7001, single.number.longValue());
            CustomOrder a = new CustomOrder(), b = new CustomOrder();
            DB.batch.insert(Arrays.asList(a, b)).throwIfFailed();
            assertEquals(7002, a.number.longValue());
            assertEquals(7003, b.number.longValue());
        });
    }

    @Test void businessRollbackCannotRollBackTheReservedUpperBound() throws Exception {
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        long id = next(generator, 1);
        DB.ds.use(SOURCE, () -> assertThrows(DbException.class, () -> DB.tx.run(() -> {
            DB.jdbc.execute("INSERT INTO orders VALUES(?)", id);
            throw new IllegalStateException("业务回滚");
        })));
        assertEquals(10, upper());
        assertEquals(11, next(new SegmentIdGenerator(10), 1));
    }

    @Test void twoGeneratorsCompeteWithoutOverlappingRanges() throws Exception {
        SegmentIdGenerator[] generators = {new SegmentIdGenerator(31), new SegmentIdGenerator(31)};
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<long[]>>> tasks = new ArrayList<>();
        try {
            for (SegmentIdGenerator generator : generators) {
                tasks.add(pool.submit(() -> {
                    start.await();
                    List<long[]> ranges = new ArrayList<>();
                    for (int i = 0; i < 120; i++) {
                        int count = i % 3 == 0 ? 40 : i % 7 + 1;
                        long end = next(generator, count);
                        ranges.add(new long[]{end - count + 1, end});
                    }
                    return ranges;
                }));
            }
            start.countDown();
            List<long[]> ranges = new ArrayList<>();
            for (Future<List<long[]>> task : tasks) ranges.addAll(task.get(30, TimeUnit.SECONDS));
            ranges.sort(Comparator.comparingLong(range -> range[0]));
            long previous = 0;
            for (long[] range : ranges) {
                assertTrue(range[0] > previous, "多实例领取的区间不能重叠");
                previous = range[1];
            }
            assertEquals(240, ranges.size());
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test void oldSegmentRemainsAvailableWhileRefillWaitsForCommit() throws Exception {
        SegmentIdGenerator generator = new SegmentIdGenerator(1000);
        assertEquals(500, next(generator, 500));
        source.beforeCommit = new CountDownLatch(1);
        source.releaseCommit = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Long> refill = pool.submit(() -> next(generator, 1000));
            assertTrue(source.beforeCommit.await(5, TimeUnit.SECONDS));
            assertFalse(refill.isDone(), "未提交的补段请求不能返回");
            assertEquals(1000, upper(), "其他连接只看得到已提交的上限");
            assertEquals(1000, next(generator, 500), "补段等待期间旧尾段仍可通过快路径领取");
            source.releaseCommit.countDown();
            assertEquals(2000, refill.get(5, TimeUnit.SECONDS).longValue());
            assertEquals(2000, upper());
        } finally {
            source.releaseCommit.countDown();
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test void permissionFailureIsNotRetriedOrTreatedAsAnEmptyTable() throws Exception {
        source.fault = "read";
        DbException failure = assertThrows(DbException.class, () -> next(new SegmentIdGenerator(10), 1));
        assertTrue(hasMessage(failure, "主键读取被拒绝"));
        assertEquals(1, source.connections.get());
        assertEquals(0, upper());
    }

    @Test void transientContentionHasABoundedRetryCount() {
        source.fault = "busy";
        DbException failure = assertThrows(DbException.class, () -> next(new SegmentIdGenerator(10), 1));
        assertTrue(hasMessage(failure, "数据库忙"));
        assertEquals(5, source.connections.get());
    }

    @Test void interruptionDuringRetryKeepsTheInterruptFlag() {
        source.fault = "interrupt";
        try {
            assertThrows(DbException.class, () -> next(new SegmentIdGenerator(10), 1));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(1, source.connections.get());
        } finally {
            Thread.interrupted();
        }
    }

    @Test void interruptionStopsBeforeBorrowingAConnection() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(DbException.class, () -> next(new SegmentIdGenerator(10), 1));
            assertTrue(Thread.currentThread().isInterrupted());
            assertEquals(0, source.connections.get());
        } finally {
            Thread.interrupted();
        }
    }

    static boolean hasMessage(Throwable error, String text) {
        if (error == null) return false;
        if (error.getMessage() != null && error.getMessage().contains(text)) return true;
        for (Throwable suppressed : error.getSuppressed()) if (hasMessage(suppressed, text)) return true;
        return hasMessage(error.getCause(), text);
    }

    static class FaultSource implements DataSource {
        final DataSource delegate;
        final AtomicInteger connections = new AtomicInteger();
        final AtomicInteger autoCommitResets = new AtomicInteger();
        boolean autoCommit = true;
        volatile String fault;
        volatile CountDownLatch beforeCommit, releaseCommit;
        FaultSource(DataSource delegate) { this.delegate = delegate; }

        @Override public Connection getConnection() throws SQLException {
            Connection raw = delegate.getConnection();
            raw.setAutoCommit(autoCommit);
            connections.incrementAndGet();
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                    new Class<?>[]{Connection.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if (name.equals("prepareStatement")) {
                            if ("read".equals(fault) && args[0].toString().startsWith("SELECT MAX")) {
                                throw new SQLException("主键读取被拒绝", "42000");
                            }
                            if ("busy".equals(fault) || "interrupt".equals(fault)) {
                                if ("interrupt".equals(fault)) Thread.currentThread().interrupt();
                                throw new SQLException("数据库忙", null, 5);
                            }
                        }
                        if (name.equals("commit") && beforeCommit != null) {
                            beforeCommit.countDown();
                            if (!releaseCommit.await(5, TimeUnit.SECONDS)) throw new SQLException("等待提交放行超时");
                        }
                        if (name.equals("setAutoCommit") && Boolean.TRUE.equals(args[0])) autoCommitResets.incrementAndGet();
                        if (name.equals("commit") && ("commit".equals(fault) || "commitAndRollback".equals(fault))) {
                            if ("commit".equals(fault)) fault = null;
                            throw new SQLTransientException("提交前故障", "40001");
                        }
                        if (name.equals("rollback") && "commitAndRollback".equals(fault)) {
                            fault = null;
                            throw new SQLException("回滚故障");
                        }
                        Object result;
                        try {
                            result = method.invoke(raw, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                        if (name.equals("commit") && "afterCommit".equals(fault)) {
                            fault = null;
                            throw new SQLTransientException("提交后连接中断", "40001");
                        }
                        if (name.equals("close") && "close".equals(fault)) {
                            fault = null;
                            throw new SQLException("归还连接故障");
                        }
                        return result;
                    });
        }

        @Override public Connection getConnection(String user, String password) throws SQLException { return getConnection(); }
        @Override public PrintWriter getLogWriter() throws SQLException { return delegate.getLogWriter(); }
        @Override public void setLogWriter(PrintWriter writer) throws SQLException { delegate.setLogWriter(writer); }
        @Override public void setLoginTimeout(int seconds) throws SQLException { delegate.setLoginTimeout(seconds); }
        @Override public int getLoginTimeout() throws SQLException { return delegate.getLoginTimeout(); }
        @Override public Logger getParentLogger() { return Logger.getGlobal(); }
        @Override public <T> T unwrap(Class<T> type) throws SQLException { return delegate.unwrap(type); }
        @Override public boolean isWrapperFor(Class<?> type) throws SQLException { return delegate.isWrapperFor(type); }
    }
}
