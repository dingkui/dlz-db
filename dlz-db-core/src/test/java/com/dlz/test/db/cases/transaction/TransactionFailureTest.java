package com.dlz.test.db.cases.transaction;

import com.dlz.db.core.DlzConnectionHolder;
import com.dlz.db.core.jdbc.JdbcTxExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.lang.reflect.Proxy;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import static org.junit.jupiter.api.Assertions.*;

class TransactionFailureTest {
    @TempDir Path directory;

    @Test void commitsSuccessAndRollsBackRuntimeExceptionAndError() throws Exception {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve("tx.db"));
        try (Connection c = ds.getConnection()) { c.createStatement().execute("CREATE TABLE t(id INTEGER)"); }
        JdbcTxExecutor tx = new JdbcTxExecutor(ds);
        tx.execute(() -> insert(ds));
        RuntimeException runtime = new IllegalStateException("业务失败");
        assertThrows(Exception.class, () -> tx.execute(() -> { insert(ds); throw runtime; }));
        AssertionError error = new AssertionError("业务断言失败");
        assertSame(error, assertThrows(AssertionError.class, () -> tx.execute(() -> { insert(ds); throw error; })));
        assertFalse(tx.hasBinding(ds));
        try (Connection c = ds.getConnection(); ResultSet r = c.createStatement().executeQuery("SELECT COUNT(*) FROM t")) {
            assertTrue(r.next()); assertEquals(1, r.getInt(1));
        }
    }

    @Test void rollbackFailureDoesNotRestoreAutoCommitOrHideOriginalError() {
        List<String> calls = new ArrayList<>();
        SQLException rollback = new SQLException("回滚失败");
        Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{Connection.class}, (p,m,a) -> {
            calls.add(m.getName() + (a == null ? "" : java.util.Arrays.toString(a)));
            if (m.getName().equals("getAutoCommit")) return true;
            if (m.getName().equals("isClosed")) return false;
            if (m.getName().equals("rollback")) throw rollback;
            return null;
        });
        DataSource ds = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(), new Class[]{DataSource.class}, (p,m,a) -> {
            if (m.getName().equals("getConnection")) return connection;
            if (m.getName().equals("hashCode")) return System.identityHashCode(p);
            if (m.getName().equals("equals")) return p == a[0];
            return null;
        });
        AssertionError original = new AssertionError("原始失败");
        JdbcTxExecutor tx = new JdbcTxExecutor(ds);
        assertSame(original, assertThrows(AssertionError.class, () -> tx.execute(() -> { throw original; })));
        assertTrue(java.util.Arrays.asList(original.getSuppressed()).contains(rollback));
        assertFalse(calls.contains("setAutoCommit[true]"));
        assertTrue(calls.contains("close"));
        assertFalse(tx.hasBinding(ds));
    }

    private void insert(DataSource ds) {
        try { DlzConnectionHolder.get(ds).createStatement().executeUpdate("INSERT INTO t VALUES(1)"); }
        catch (SQLException e) { throw new RuntimeException(e); }
    }
}