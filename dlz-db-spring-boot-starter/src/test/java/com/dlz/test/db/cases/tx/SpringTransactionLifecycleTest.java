package com.dlz.test.db.cases.tx;
import com.dlz.db.spring.SpringTxExecutorAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SpringTransactionLifecycleTest {
    @TempDir Path directory;
    private SQLiteDataSource source(String name) {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve(name + ".db"));
        new JdbcTemplate(ds).execute("CREATE TABLE t(id INTEGER)");
        return ds;
    }
    private void run(SpringTxExecutorAdapter tx, Runnable task) {
        try { tx.execute(task); } catch (RuntimeException | Error e) { throw e; }
        catch (Exception e) { throw new RuntimeException(e); }
    }
    @Test void springInnerRollbackOnlyPreventsDlzOuterCommit() {
        SQLiteDataSource ds = source("inner");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate spring = new TransactionTemplate(new DataSourceTransactionManager(ds));
        assertThrows(UnexpectedRollbackException.class, () -> run(new SpringTxExecutorAdapter(ds), () -> {
            try { spring.execute(s -> { jdbc.update("INSERT INTO t VALUES(1)"); throw new IllegalStateException(); }); }
            catch (IllegalStateException expected) { }
        }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM t", Integer.class));
        assertFalse(TransactionSynchronizationManager.hasResource(ds));
    }
    @Test void dlzInnerFailureMarksSpringOuterRollbackOnly() {
        SQLiteDataSource ds = source("outer");
        JdbcTemplate jdbc = new JdbcTemplate(ds);
        TransactionTemplate spring = new TransactionTemplate(new DataSourceTransactionManager(ds));
        assertThrows(UnexpectedRollbackException.class, () -> spring.execute(s -> {
            try { run(new SpringTxExecutorAdapter(ds), () -> { jdbc.update("INSERT INTO t VALUES(1)"); throw new IllegalStateException(); }); }
            catch (RuntimeException expected) { }
            return null;
        }));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM t", Integer.class));
    }
    @Test void callbacksRunOnceAndErrorRollsBack() {
        SQLiteDataSource ds = source("callbacks");
        SpringTxExecutorAdapter tx = new SpringTxExecutorAdapter(ds);
        List<String> events = new ArrayList<>();
        run(tx, () -> register(events));
        assertEquals(Arrays.asList("commit", "complete:0"), events);
        events.clear();
        AssertionError failure = new AssertionError("业务失败");
        assertSame(failure, assertThrows(AssertionError.class, () -> run(tx, () -> {
            register(events); new JdbcTemplate(ds).update("INSERT INTO t VALUES(1)"); throw failure;
        })));
        assertEquals(Arrays.asList("complete:1"), events);
        assertEquals(0, new JdbcTemplate(ds).queryForObject("SELECT COUNT(*) FROM t", Integer.class));
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
        assertFalse(TransactionSynchronizationManager.hasResource(ds));
    }
    @Test void independentDataSourceRestoresOuterSynchronization() {
        SQLiteDataSource a = source("a"), b = source("b");
        List<String> outer = new ArrayList<>(), inner = new ArrayList<>();
        TransactionTemplate spring = new TransactionTemplate(new DataSourceTransactionManager(a));
        spring.execute(s -> {
            register(outer);
            run(new SpringTxExecutorAdapter(b), () -> register(inner));
            assertTrue(TransactionSynchronizationManager.isSynchronizationActive());
            assertTrue(TransactionSynchronizationManager.hasResource(a));
            assertFalse(TransactionSynchronizationManager.hasResource(b));
            assertEquals(Arrays.asList("commit", "complete:0"), inner);
            assertTrue(outer.isEmpty());
            return null;
        });
        assertEquals(Arrays.asList("commit", "complete:0"), outer);
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
    }
    private void register(List<String> events) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() { events.add("commit"); }
            @Override public void afterCompletion(int status) { events.add("complete:" + status); }
        });
    }
}