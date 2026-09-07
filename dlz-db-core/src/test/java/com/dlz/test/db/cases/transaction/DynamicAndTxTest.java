package com.dlz.test.db.cases.transaction;

import com.dlz.db.DBDynamic;
import com.dlz.db.DBTx;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.DB;
import com.dlz.test.db.config.BaseDBTest;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 测试 {@link DBDynamic#use} 与 {@link DBTx#run} 的拆分语义：
 * <ul>
 *   <li>{@code DB.Dynamic.use(name, ...)} —— 仅切换数据源，不开启事务</li>
 *   <li>{@code DB.Tx.run(() -> ...)} —— 默认数据源 + 事务</li>
 *   <li>{@code DB.Tx.run(name, () -> ...)} —— 切换数据源 + 事务</li>
 * </ul>
 * <p>使用 SQLite 文件数据库验证事务，因为 SQLite 支持 BEGIN/COMMIT/ROLLBACK。</p>
 */
@Slf4j
public class DynamicAndTxTest extends BaseDBTest {

    private static final String TEST_DS_NAME = "tx_test_ds";
    private static final String DB_FILE = "./test/tx_test.sqlite3";

    @BeforeEach
    public void setup() {
        // 注册 SQLite 文件数据源
        DataSourceProperty properties = new DataSourceProperty();
        properties.setName(TEST_DS_NAME);
        properties.setDriverClassName("org.sqlite.JDBC");
        properties.setUrl("jdbc:sqlite:" + DB_FILE);
        DB.ds.setDataSource(properties);

        // 清空并重建表
        DB.ds.use(TEST_DS_NAME, () -> {
            DB.jdbc.execute("DROP TABLE IF EXISTS tx_user");
            DB.jdbc.execute("CREATE TABLE tx_user (id INTEGER PRIMARY KEY, name TEXT)");
        });
    }

    @AfterEach
    public void teardown() {
        DB.ds.removeDataSource(TEST_DS_NAME);
    }

    // ============== DB.Dynamic.use ：纯切换 ==============

    @Test
    public void testDynamicUse_switchOnly() {
        DB.ds.use(TEST_DS_NAME, () -> {
            DB.jdbc.execute("INSERT INTO tx_user (id, name) VALUES (?, ?)", 1, "alice");
        });

        long count = DB.ds.use(TEST_DS_NAME, () ->
                DB.jdbc.selectWrapper("SELECT COUNT(*) FROM tx_user WHERE id = ?", 1).queryLong()
        );
        assertEquals(1, count);
    }

    @Test
    public void testDynamicUse_dataSourceNotExist() {
        try {
            DB.ds.use("not_exist", () -> DB.jdbc.selectWrapper("SELECT 1").queryList());
            fail("应抛出异常：数据源不存在");
        } catch (Exception e) {
            String msg = e.getMessage();
            assertTrue(
                    msg.contains("数据源不存在") || (e.getCause() != null && e.getCause().getMessage().contains("数据源不存在")),
                    "异常信息应包含'数据源不存在'，实际: " + msg);
        }
    }

    @Test
    public void testDynamicUse_nestedSwitch() {
        // 嵌套切换：内层切完应恢复到外层数据源
        DB.ds.use(TEST_DS_NAME, () -> {
            DB.jdbc.execute("INSERT INTO tx_user (id, name) VALUES (?, ?)", 10, "outer");
            assertEquals(TEST_DS_NAME, DB.ds.getUsedDataSourceName());

            // 内层切换到 default
            DB.ds.use("default", () -> assertEquals("default", DB.ds.getUsedDataSourceName()));

            // 退出内层后应恢复到 TEST_DS_NAME
            assertEquals(TEST_DS_NAME, DB.ds.getUsedDataSourceName());
        });
    }

    // ============== DB.Tx.run(name, ...) ：切换数据源 + 事务 ==============

    @Test
    public void testTxRun_commit() {
        DB.tx.run(TEST_DS_NAME, () -> {
            DB.jdbc.execute("INSERT INTO tx_user (id, name) VALUES (?, ?)", 100, "committed");
        });

        long count = DB.ds.use(TEST_DS_NAME, () ->
                DB.jdbc.selectWrapper("SELECT COUNT(*) FROM tx_user WHERE id = ?", 100).queryLong()
        );
        assertEquals(1, count, "事务提交后应能查到数据");
    }

    @Test
    public void testTxRun_rollbackOnException() {
        long count1 = DB.ds.use(TEST_DS_NAME, () ->
                DB.jdbc.selectWrapper("SELECT COUNT(*) FROM tx_user WHERE id = ?", 200).queryLong()
        );
        assertEquals(0, count1, "异常应触发回滚，数据不应持久化");
        try {
            DB.tx.run(TEST_DS_NAME, () -> {
                DB.jdbc.execute("INSERT INTO tx_user (id, name) VALUES (?, ?)", 200, "rollback");
                throw new RuntimeException("模拟业务异常");
            });
            fail("应抛出异常");
        } catch (Exception e) {
            // 框架会包装为 DbException，原始消息保留在 message 中
            assertTrue(
                    e.getMessage().contains("模拟业务异常"),
                    "异常应包含 '模拟业务异常'，实际: " + e.getMessage());
        }

        long count2 = DB.ds.use(TEST_DS_NAME, () ->
            DB.jdbc.selectWrapper("SELECT COUNT(*) FROM tx_user WHERE id = ?", 200).queryLong()
        );
        assertEquals(0, count2, "异常应触发回滚，数据不应持久化");
    }

    @Test
    public void testTxRun_supplierReturnValue() {
        Integer result = DB.tx.run(TEST_DS_NAME, () -> {
            DB.jdbc.execute("INSERT INTO tx_user (id, name) VALUES (?, ?)", 300, "ret");
            return 42;
        });
        assertEquals(Integer.valueOf(42), result);

        long count = DB.ds.use(TEST_DS_NAME, () ->
                DB.jdbc.selectWrapper("SELECT COUNT(*) FROM tx_user WHERE id = ?", 300).queryLong()
        );
        assertEquals(1, count);
    }

    // ============== DB.Tx.run(...) ：当前/默认数据源事务 ==============

    @Test
    public void testTxRun_inDynamicUse_useCurrentDataSource() {
        // 在 Dynamic.use 切换后调用 Tx.run()，应在切换后的数据源上开事务
        DB.ds.use(TEST_DS_NAME, () -> DB.tx.run(() -> {
            DB.jdbc.execute("INSERT INTO tx_user (id, name) VALUES (?, ?)", 400, "nested_tx");
        }));

        long count = DB.ds.use(TEST_DS_NAME, () ->
            DB.jdbc.selectWrapper("SELECT COUNT(*) FROM tx_user WHERE id = ?", 400).queryLong()
        );
        assertEquals(1, count);
    }

    @Test
    public void testDynamicUse_concurrentTransactions() throws Exception {
        int taskCount = 8;
        ExecutorService executor = Executors.newFixedThreadPool(taskCount);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger completed = new AtomicInteger();
        try {
            for (int i = 0; i < taskCount; i++) {
                final int id = 600 + i;
                executor.submit(() -> {
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        DB.tx.run(TEST_DS_NAME, () -> {
                            DB.jdbc.execute("INSERT INTO tx_user (id, name) VALUES (?, ?)", id, "concurrent");
                        });
                        completed.incrementAndGet();
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                });
            }
            start.countDown();
            executor.shutdown();
            assertTrue(executor.awaitTermination(30, TimeUnit.SECONDS), "并发事务应在超时前完成");
            assertEquals(taskCount, completed.get());
            long count = DB.ds.use(TEST_DS_NAME, () ->
                    DB.jdbc.selectWrapper("SELECT COUNT(*) FROM tx_user WHERE id >= ?", 600).queryLong());
            assertEquals(taskCount, count);
        } finally {
            executor.shutdownNow();
        }
    }
}

