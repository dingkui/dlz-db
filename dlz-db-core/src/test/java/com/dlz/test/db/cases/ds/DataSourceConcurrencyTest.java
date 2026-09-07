package com.dlz.test.db.cases.ds;
import com.dlz.db.core.ds.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import javax.sql.DataSource;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class DataSourceConcurrencyTest {
    @BeforeEach void reset() {
        Creator.created.set(0); Creator.closed.set(0); Creator.fail = false;
        Creator.entered = new CountDownLatch(2); Creator.release = new CountDownLatch(1);
    }
    private DataSourceConfig config() {
        DataSourceProperty p = new DataSourceProperty();
        p.setUrl("jdbc:sqlite::memory:"); p.setCreatorClassName(Creator.class.getName());
        return new DataSourceConfig(p);
    }
    @Test void firstAccessCreatesOnlyOneInstance() throws Exception {
        DataSourceConfig config = config();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<DataSource>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) futures.add(pool.submit(() -> { start.await(); return config.getDataSource(); }));
            start.countDown();
            Creator.entered.await(250, TimeUnit.MILLISECONDS);
            Creator.release.countDown();
            DataSource first = futures.get(0).get(5, TimeUnit.SECONDS);
            for (Future<DataSource> f : futures) assertSame(first, f.get(5, TimeUnit.SECONDS));
            assertEquals(1, Creator.created.get());
            config.close(); assertEquals(1, Creator.closed.get());
        } finally { Creator.release.countDown(); pool.shutdownNow(); config.close(); }
    }
    @Test void failedInitializationCanRetryAndCloseAllowsRecreation() throws Exception {
        Creator.release.countDown(); Creator.fail = true;
        DataSourceConfig config = config();
        assertThrows(RuntimeException.class, config::getDataSource);
        Creator.fail = false;
        DataSource first = config.getDataSource();
        assertSame(first, config.getDataSource());
        config.close(); config.close();
        assertEquals(1, Creator.closed.get());
        assertNotSame(first, config.getDataSource());
        config.close(); assertEquals(2, Creator.closed.get());
    }
    public static class Creator implements IDataSourceCreator {
        static AtomicInteger created = new AtomicInteger(), closed = new AtomicInteger();
        static CountDownLatch entered, release;
        static boolean fail;
        @Override public DataSource createDataSource(DataSourceProperty properties) {
            created.incrementAndGet(); entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("创建等待超时"); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
            if (fail) throw new IllegalStateException("创建失败");
            return (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{DataSource.class, AutoCloseable.class}, (p,m,a) -> {
                if (m.getName().equals("close")) closed.incrementAndGet();
                return null;
            });
        }
    }
}