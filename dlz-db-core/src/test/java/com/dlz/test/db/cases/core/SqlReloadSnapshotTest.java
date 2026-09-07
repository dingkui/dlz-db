package com.dlz.test.db.cases.core;

import com.dlz.db.core.DlzDbProperties;
import com.dlz.db.exception.DbException;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.io.*;
import java.lang.reflect.Field;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SqlReloadSnapshotTest extends BaseDBTest {
    private static final String XML = "<sqls><sql sqlId='key.reload.value'>SELECT 'new'</sql></sqls>";
    private DlzDbProperties properties;
    private List<String> paths;
    private boolean useDb;
    private String dbSql;
    private ClassLoader loader;
    private Field cacheField;
    private Object originalCache;
    private final AtomicInteger closed = new AtomicInteger();

    @BeforeEach void prepare() throws Exception {
        properties = DBHolder.getSqlConfig();
        paths = properties.getSqllist();
        useDb = properties.isUseDbSql();
        dbSql = properties.getSql();
        loader = Thread.currentThread().getContextClassLoader();
        cacheField = SqlHolder.class.getDeclaredField("cache");
        cacheField.setAccessible(true);
        originalCache = cacheField.get(null);
        properties.setSqllist(Collections.singletonList("reload-case"));
        properties.setUseDbSql(false);
        SqlHolder.addSqlSetting("key.reload.value", "SELECT 'old'", true);
    }
    @AfterEach void restore() throws Exception {
        properties.setSqllist(paths);
        properties.setUseDbSql(useDb);
        properties.setSql(dbSql);
        Thread.currentThread().setContextClassLoader(loader);
        cacheField.set(null, originalCache);
    }

    @Test void readersKeepOldSqlUntilReloadCompletes() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        install(XML, entered, release, false);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<?> reload = worker.submit(SqlHolder::reLoad);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals("SELECT 'old'", SqlHolder.getSql("key.reload.value"));
            release.countDown();
            reload.get(5, TimeUnit.SECONDS);
            assertEquals("SELECT 'new'", SqlHolder.getSql("key.reload.value"));
            assertEquals(1, closed.get());
        } finally {
            release.countDown();
            worker.shutdownNow();
            assertTrue(worker.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test void malformedXmlKeepsOldSnapshotAndClosesStream() throws Exception {
        install("<sqls><sql", null, null, false);
        assertThrows(DbException.class, SqlHolder::reLoad);
        assertEquals("SELECT 'old'", SqlHolder.getSql("key.reload.value"));
        assertEquals(1, closed.get());
        install(XML, null, null, false);
        SqlHolder.reLoad();
        assertEquals("SELECT 'new'", SqlHolder.getSql("key.reload.value"));
    }

    @Test void unreadableResourceDoesNotPublishAnIncompleteSnapshot() throws Exception {
        install(XML, null, null, true);
        assertThrows(DbException.class, SqlHolder::reLoad);
        assertEquals("SELECT 'old'", SqlHolder.getSql("key.reload.value"));
    }

    @Test void databaseFailureDoesNotPublishAlreadyLoadedFilesOrRows() throws Exception {
        install(XML, null, null, false);
        properties.setUseDbSql(true);
        properties.setSql("SELECT 'reload.value' AS k, 'SELECT 2' AS s UNION ALL SELECT NULL, NULL");
        assertThrows(DbException.class, SqlHolder::reLoad);
        assertEquals("SELECT 'old'", SqlHolder.getSql("key.reload.value"));
        properties.setSql("SELECT FROM broken");
        assertThrows(DbException.class, SqlHolder::reLoad);
        assertEquals("SELECT 'old'", SqlHolder.getSql("key.reload.value"));
    }

    private void install(String xml, CountDownLatch entered, CountDownLatch release, boolean fail) throws Exception {
        URL resource = new URL(null, "memory:reload-case", new URLStreamHandler() {
            @Override protected URLConnection openConnection(URL url) {
                return new URLConnection(url) {
                    @Override public void connect() { }
                    @Override public InputStream getInputStream() throws IOException {
                        if (fail) throw new IOException("资源不可读");
                        if (entered != null) {
                            entered.countDown();
                            try {
                                if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("等待超时");
                            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException(e); }
                        }
                        return new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)) {
                            private boolean alreadyClosed;
                            @Override public void close() throws IOException {
                                if (!alreadyClosed) { closed.incrementAndGet(); alreadyClosed = true; }
                                super.close();
                            }
                        };
                    }
                };
            }
        });
        Thread.currentThread().setContextClassLoader(new ClassLoader(loader) {
            @Override public Enumeration<URL> getResources(String name) throws IOException {
                return name.equals("sql/reload-case.sql") ? Collections.enumeration(Collections.singletonList(resource)) : super.getResources(name);
            }
        });
    }
}