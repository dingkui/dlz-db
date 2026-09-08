package com.dlz.test.db.cases.multi_ds;

import com.dlz.db.DBDynamic;
import com.dlz.db.core.ds.DataSourceProperty;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sqlite.SQLiteDataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class DataSourceRemovalRaceTest {
    static class Source extends SQLiteDataSource implements AutoCloseable {
        final CountDownLatch entered = new CountDownLatch(1), release;
        final AtomicInteger closes = new AtomicInteger();
        final boolean fail;
        Source(boolean block, boolean fail) {
            this.release = new CountDownLatch(block ? 1 : 0); this.fail = fail;
            setUrl("jdbc:sqlite::memory:");
        }
        @Override public void close() throws Exception {
            closes.incrementAndGet(); entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("等待关闭超时");
            if (fail) throw new IllegalStateException("模拟旧数据源关闭失败");
        }
    }
    private DataSourceProperty property() {
        DataSourceProperty property = new DataSourceProperty();
        property.setName("replace-during-close"); property.setUrl("jdbc:sqlite::memory:");
        return property;
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(10)
    void registeringWhileOldSourceClosesKeepsReplacement(boolean closeFails) throws Exception {
        DBDynamic dynamic = new DBDynamic();
        Source oldSource = new Source(true, closeFails), replacement = new Source(false, false);
        dynamic.setDataSource(property());
        dynamic.use("replace-during-close", () -> dynamic.getCurrentConfig().setDataSource(oldSource));
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> removed = pool.submit(() -> dynamic.removeDataSource("replace-during-close"));
            assertTrue(oldSource.entered.await(3, TimeUnit.SECONDS));
            DataSourceProperty next = property();
            assertTrue(dynamic.setDataSource(next));
            dynamic.use("replace-during-close", () -> dynamic.getCurrentConfig().setDataSource(replacement));
            oldSource.release.countDown();
            assertEquals(!closeFails, removed.get(3, TimeUnit.SECONDS));
            assertSame(next, dynamic.getDataSourceProperty("replace-during-close"));
            assertSame(replacement, dynamic.use("replace-during-close", dynamic::getDataSource));
            assertEquals(1, oldSource.closes.get()); assertEquals(0, replacement.closes.get());
            try (Connection connection = dynamic.use("replace-during-close", dynamic::getDataSource).getConnection();
                 Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery("SELECT 42")) {
                assertTrue(rows.next()); assertEquals(42, rows.getInt(1));
            }
            assertTrue(dynamic.removeDataSource("replace-during-close"));
            assertEquals(1, replacement.closes.get()); assertFalse(dynamic.removeDataSource("replace-during-close"));
        } finally {
            oldSource.release.countDown(); pool.shutdownNow();
            assertTrue(pool.awaitTermination(3, TimeUnit.SECONDS));
            dynamic.removeDataSource("replace-during-close");
        }
    }
}