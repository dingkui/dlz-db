package com.dlz.test.db.cases.id_strategy;

import com.dlz.db.DB;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.exception.DbException;
import com.dlz.db.internal.SegmentIdGenerator;
import com.dlz.test.db.config.BaseDBTest;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.*;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 显式使用 mysql-sequence profile 和 -Dtest=SegmentMysqlIT 运行。
 * 只接受名为 dlz_seq_audit 的独立测试库，每轮重建其中的 orders 和 sys_seq。
 */
class SegmentMysqlIT extends BaseDBTest {
    private static final String SOURCE = "mysql-segment-audit";
    HikariDataSource business, sequence;

    HikariDataSource pool(int size, boolean autoCommit) {
        String url = System.getenv("DLZ_SEQ_MYSQL_URL");
        assertNotNull(url, "需要提供 DLZ_SEQ_MYSQL_URL，指向独立测试库 dlz_seq_audit");
        HikariConfig p = new HikariConfig();
        p.setJdbcUrl(url);
        p.setUsername("root"); p.setPassword(System.getenv("DLZ_SEQ_MYSQL_PASSWORD"));
        p.setMaximumPoolSize(size); p.setMinimumIdle(0); p.setConnectionTimeout(500);
        p.setAutoCommit(autoCommit);
        return new HikariDataSource(p);
    }

    @BeforeEach void initialize() throws Exception {
        business = pool(4, true);
        try (Connection c = business.getConnection()) {
            assertEquals("dlz_seq_audit", c.getCatalog(), "拒绝在非专题测试库中重建表");
            try (Statement s = c.createStatement()) {
                s.execute("DROP TABLE IF EXISTS sys_seq");
                s.execute("DROP TABLE IF EXISTS orders");
                s.execute("CREATE TABLE orders(order_no BIGINT PRIMARY KEY) ENGINE=InnoDB");
            }
        }
        DataSourceProperty p = new DataSourceProperty();
        p.setName(SOURCE); p.setUrl(business.getJdbcUrl());
        DB.ds.setDataSource(p);
        DB.ds.use(SOURCE, () -> DB.ds.getCurrentConfig().setDataSource(business));
    }

    @AfterEach void close() {
        DB.ds.removeDataSource(SOURCE);
        if (sequence != null) sequence.close();
        if (business != null) business.close();
    }

    void separatePool(boolean autoCommit) {
        sequence = pool(1, autoCommit);
        DB.ds.use(SOURCE, () -> DB.ds.setSequenceDataSource(sequence));
    }

    long next(SegmentIdGenerator generator, long count) {
        return DB.ds.use(SOURCE, () -> generator.nextId("orders", "order_no", count));
    }

    long upper() {
        return DB.ds.use(SOURCE, () -> DB.jdbc.selectWrapper("SELECT id FROM sys_seq WHERE k='orders'").queryLong());
    }

    @Test void concurrentFirstInitializationAndMixedBatchesNeverOverlap() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<long[]>>> tasks = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) {
                tasks.add(pool.submit(() -> {
                    SegmentIdGenerator generator = new SegmentIdGenerator(31);
                    List<long[]> ranges = new ArrayList<>();
                    start.await();
                    for (int n = 0; n < 128; n++) {
                        int count = n % 3 == 0 ? 40 : n % 7 + 1;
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
            assertEquals(512, ranges.size());
            long previous = 0;
            for (long[] range : ranges) {
                assertTrue(range[0] > previous, "多个生成器不能领取重叠区间");
                previous = range[1];
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test void autoCommitFalseStillCommitsReservedSegments() {
        separatePool(false);
        assertEquals(1, next(new SegmentIdGenerator(10), 1));
        assertEquals(11, next(new SegmentIdGenerator(10), 1));
        assertEquals(20, upper());
    }

    @Test void refillingInsideABusinessWriteTransactionSurvivesRollback() {
        separatePool(false);
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertEquals(10, next(generator, 10));
        DB.ds.use(SOURCE, () -> {
            assertThrows(DbException.class, () -> DB.tx.run(() -> {
                DB.jdbc.execute("INSERT INTO orders VALUES(10)");
                assertEquals(11, generator.nextId("orders", "order_no", 1));
                throw new IllegalStateException("回滚业务");
            }));
            assertEquals(0, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM orders").queryLong());
        });
        assertEquals(20, upper());
        assertEquals(21, next(new SegmentIdGenerator(10), 1));
    }

    @Test void independentPoolPreventsExhaustedBusinessPoolFromBlockingRefill() throws Exception {
        separatePool(true);
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertEquals(10, next(generator, 10));
        List<Connection> held = new ArrayList<>();
        try {
            for (int i = 0; i < 4; i++) held.add(business.getConnection());
            assertEquals(11, next(generator, 1));
        } finally {
            for (Connection c : held) c.close();
        }
    }

    @Test void customPrimaryKeyAndLegacyStepColumnRemainCompatible() {
        DB.ds.use(SOURCE, () -> {
            DB.jdbc.execute("INSERT INTO orders VALUES(7000)");
            DB.jdbc.execute("CREATE TABLE sys_seq(k VARCHAR(64) PRIMARY KEY, id BIGINT NOT NULL, "
                    + "step BIGINT NOT NULL DEFAULT 999) ENGINE=InnoDB");
        });
        assertEquals(7001, next(new SegmentIdGenerator(10), 1));
        assertEquals(7010, upper());
    }

    @Test void loweredUpperBoundStopsWithoutOverwritingTheDamagedValue() {
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertEquals(10, next(generator, 10));
        DB.ds.use(SOURCE, () -> DB.jdbc.execute("UPDATE sys_seq SET id=0 WHERE k='orders'"));
        assertThrows(DbException.class, () -> next(generator, 1));
        assertEquals(0, upper());
    }
}
