package com.dlz.test.db.cases.id_strategy;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.exception.DbException;
import com.dlz.db.internal.SegmentIdGenerator;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.test.db.config.BaseDBTest;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.*;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SegmentConnectionTest extends BaseDBTest {
    private static final String SOURCE = "segment-connection";
    @TempDir Path directory;
    HikariDataSource business, sequence;
    SegmentPersistenceTest.FaultSource countedBusiness, countedSequence;

    HikariDataSource pool() {
        HikariConfig p = new HikariConfig();
        p.setJdbcUrl("jdbc:sqlite:" + directory.resolve("sequence.db"));
        p.setMaximumPoolSize(1); p.setMinimumIdle(0); p.setConnectionTimeout(300);
        return new HikariDataSource(p);
    }

    @BeforeEach void initialize() throws Exception {
        business = pool();
        countedBusiness = new SegmentPersistenceTest.FaultSource(business);
        DataSourceProperty p = new DataSourceProperty();
        p.setName(SOURCE); p.setUrl(business.getJdbcUrl());
        DB.ds.setDataSource(p);
        DB.ds.use(SOURCE, () -> DB.ds.getCurrentConfig().setDataSource(countedBusiness));
        try (Connection c = business.getConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE orders(order_no INTEGER PRIMARY KEY, label TEXT)");
        }
    }

    @AfterEach void close() {
        DB.ds.removeDataSource(SOURCE);
        if (sequence != null) sequence.close();
        business.close();
    }

    void separatePool() {
        sequence = pool();
        countedSequence = new SegmentPersistenceTest.FaultSource(sequence);
        DB.ds.use(SOURCE, () -> DB.ds.setSequenceDataSource(countedSequence));
    }

    @Test void firstSqliteReservationInATransactionFailsWithoutBorrowingAnotherConnection() {
        DB.ds.use(SOURCE, () -> DB.tx.run(() -> {
            int opened = countedBusiness.connections.get();
            DbException error = assertThrows(DbException.class,
                    () -> new SegmentIdGenerator(10).nextId("orders", "order_no", 1));
            assertTrue(SegmentPersistenceTest.hasMessage(error, "事务外"));
            assertEquals(opened, countedBusiness.connections.get());
        }));
    }

    @Test void sqliteWriteTransactionCanConsumeCacheButCannotRefill() {
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        DB.ds.use(SOURCE, () -> {
            assertEquals(1, generator.nextId("orders", "order_no", 1));
            DB.tx.run(() -> {
                DB.jdbc.execute("INSERT INTO orders VALUES(1,'business')");
                int opened = countedBusiness.connections.get();
                assertEquals(10, generator.nextId("orders", "order_no", 9));
                assertThrows(DbException.class, () -> generator.nextId("orders", "order_no", 1));
                assertEquals(opened, countedBusiness.connections.get());
            });
            assertEquals(11, generator.nextId("orders", "order_no", 1), "退出事务后仍可正常补段");
        });
    }

    @Test void aSeparatePoolDoesNotBypassSqliteTransactionProtection() {
        separatePool();
        DB.ds.use(SOURCE, () -> DB.tx.run(() -> {
            DB.jdbc.execute("INSERT INTO orders VALUES(1,'business')");
            assertThrows(DbException.class,
                    () -> new SegmentIdGenerator(10).nextId("orders", "order_no", 1));
            assertEquals(0, countedSequence.connections.get());
        }));
    }

    @Test void exhaustedSharedPoolReturnsItsTimeoutInsteadOfRetrying() throws Exception {
        try (Connection held = business.getConnection()) {
            DbException failure = assertTimeoutPreemptively(Duration.ofSeconds(3),
                    () -> assertThrows(DbException.class, () -> DB.ds.use(SOURCE,
                            () -> new SegmentIdGenerator(10).nextId("orders", "order_no", 1))));
            assertTrue(SegmentPersistenceTest.hasMessage(failure, "Connection is not available"));
            assertEquals(1, business.getHikariPoolMXBean().getActiveConnections());
        }
    }

    @Test void separatePoolCanReserveWhileBusinessPoolIsOccupied() throws Exception {
        separatePool();
        try (Connection held = business.getConnection()) {
            assertEquals(1L, DB.ds.use(SOURCE,
                    () -> new SegmentIdGenerator(10).nextId("orders", "order_no", 1)));
            assertEquals(0, countedBusiness.connections.get());
            assertEquals(1, countedSequence.connections.get());
        }
    }

    @Test void changingSequencePoolDiscardsCachedIdsAndLeavesPoolOwnershipToCaller() {
        DB.ds.use(SOURCE, () -> assertEquals(1, DBHolder.sequence("orders", "order_no", 1)));
        separatePool();
        DB.ds.use(SOURCE, () -> {
            assertEquals(1001, DBHolder.sequence("orders", "order_no", 1));
            DB.ds.setSequenceDataSource(null);
            assertEquals(2001, DBHolder.sequence("orders", "order_no", 1));
            DB.ds.setSequenceDataSource(sequence);
        });
        assertTrue(DB.ds.removeDataSource(SOURCE));
        assertFalse(sequence.isClosed());
    }

    @TableName("orders") public static class Order {
        @TableId(value = "order_no", type = IdType.SEQ) public Long id;
        public String label = "test";
    }
    @TableName("orders") public static class AutoOrder {
        @TableId(value = "order_no", type = IdType.AUTO) public Long id;
    }

    @Test void preparedIdsCanBeInsertedAcrossManySegmentsInASingleSqliteTransaction() {
        DB.ds.use(SOURCE, () -> {
            List<Order> orders = new ArrayList<>();
            for (int i = 0; i < 2003; i++) orders.add(new Order());
            assertSame(orders, DB.pojo.prepareIds(orders));
            assertEquals(1, orders.get(0).id.longValue());
            assertEquals(2003, orders.get(2002).id.longValue());
            DB.tx.run(() -> {
                DB.jdbc.execute("INSERT INTO orders VALUES(5000,'other')");
                DB.batch.insert(orders, 777).throwIfFailed();
            });
            assertEquals(2004, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM orders").queryLong());
            int opened = countedBusiness.connections.get();
            DB.pojo.prepareIds(orders);
            assertEquals(opened, countedBusiness.connections.get(), "重复预分配保留原主键且不访问数据库");
            assertEquals(1, orders.get(0).id.longValue());
        });
    }

    @Test void preparedSingleIdSurvivesBusinessRollback() {
        DB.ds.use(SOURCE, () -> {
            Order order = new Order();
            assertSame(order, DB.pojo.prepareId(order));
            assertThrows(DbException.class, () -> DB.tx.run(() -> {
                DB.pojo.insert(order);
                throw new IllegalStateException("回滚");
            }));
            DB.tx.run(() -> DB.pojo.insert(order));
            assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM orders").queryLong());
        });
    }

    @Test void preallocationRejectsUnsupportedStrategiesAndInvalidListsBeforeAssigning() {
        DB.ds.use(SOURCE, () -> {
            assertThrows(IllegalArgumentException.class, () -> DB.pojo.prepareId(new AutoOrder()));
            assertThrows(RuntimeException.class, () -> DB.pojo.prepareIds(null));
            assertTrue(DB.pojo.prepareIds(Collections.emptyList()).isEmpty());
            Order order = new Order();
            assertThrows(IllegalArgumentException.class,
                    () -> DB.pojo.prepareIds(Arrays.asList(order, new AutoOrder())));
            assertNull(order.id);
        });
    }

    @Test void configuredStepIsUsedWhenTheTableBufferIsFirstCreated() {
        int previous = DBHolder.getSqlConfig().getSequenceStep();
        try {
            assertThrows(IllegalArgumentException.class, () -> DBHolder.getSqlConfig().setSequenceStep(0));
            DBHolder.getSqlConfig().setSequenceStep(7);
            DB.ds.use(SOURCE, () -> {
                DB.pojo.prepareId(new Order());
                assertEquals(7, DB.jdbc.selectWrapper("SELECT id FROM sys_seq WHERE k='orders'").queryLong());
                DBHolder.getSqlConfig().setSequenceStep(20);
                for (int i = 0; i < 7; i++) DB.pojo.prepareId(new Order());
                assertEquals(14, DB.jdbc.selectWrapper("SELECT id FROM sys_seq WHERE k='orders'").queryLong(),
                        "已创建的缓冲区保持原步长，配置应在启动阶段设置");
            });
        } finally {
            DBHolder.getSqlConfig().setSequenceStep(previous);
        }
    }
}
