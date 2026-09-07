package com.dlz.test.db.cases.core;

import com.dlz.db.core.ISqlExecutor;
import com.dlz.db.exception.NonUniqueResultException;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.Test;
import java.lang.reflect.*;
import java.sql.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class SingleRowReadTest extends BaseDBTest {
    private static final String SQL = "SELECT ? AS n UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4";

    @Test void firstRowStopsImmediatelyAndClosesResources() throws Exception {
        Probe probe = new Probe();
        assertEquals(7, probe.executor.getOne(SQL, false, 7).getInt("n"));
        assertEquals(1, probe.next.get());
        probe.assertClosed();
    }

    @Test void strictQueryStopsAtSecondRowAndClosesResources() throws Exception {
        Probe probe = new Probe();
        assertThrows(NonUniqueResultException.class, () -> probe.executor.getOne(SQL, true, 7));
        assertEquals(2, probe.next.get());
        probe.assertClosed();
    }

    @Test void emptyAndSingleRowKeepTheirContracts() throws Exception {
        Probe empty = new Probe();
        assertNull(empty.executor.getOne("SELECT 1 WHERE 1=0", true));
        assertEquals(1, empty.next.get());
        empty.assertClosed();
        Probe single = new Probe();
        assertEquals(9, single.executor.getOne("SELECT ? AS n", true, 9).getInt("n"));
        assertEquals(2, single.next.get());
        single.assertClosed();
    }

    private static class Probe {
        final AtomicInteger next = new AtomicInteger();
        boolean resultClosed, statementClosed;
        final Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        final ISqlExecutor executor = () -> () -> wrap(Connection.class, connection);
        Probe() throws SQLException { }

        @SuppressWarnings("unchecked")
        <T> T wrap(Class<T> type, T target) {
            return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                if (type == ResultSet.class && method.getName().equals("next")) next.incrementAndGet();
                if (method.getName().equals("close")) {
                    if (type == ResultSet.class) resultClosed = true;
                    if (type == PreparedStatement.class) statementClosed = true;
                }
                try {
                    Object value = method.invoke(target, args);
                    if (method.getReturnType() == PreparedStatement.class) return wrap(PreparedStatement.class, (PreparedStatement) value);
                    if (method.getReturnType() == ResultSet.class) return wrap(ResultSet.class, (ResultSet) value);
                    return value;
                } catch (InvocationTargetException e) { throw e.getCause(); }
            });
        }
        void assertClosed() throws SQLException {
            assertTrue(resultClosed);
            assertTrue(statementClosed);
            assertTrue(connection.isClosed());
        }
    }
}