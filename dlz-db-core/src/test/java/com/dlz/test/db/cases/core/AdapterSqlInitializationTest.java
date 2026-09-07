package com.dlz.test.db.cases.core;

import com.dlz.db.core.*;
import com.dlz.db.core.jdbc.JdbcSqlExecutor;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.db.model.ResultMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class AdapterSqlInitializationTest extends BaseDBTest {
    @Test void databaseSqlUsesTheInitializingExecutor() {
        DlzDbProperties properties = new DlzDbProperties();
        properties.setUseDbSql(true);
        AtomicInteger calls = new AtomicInteger();
        ISqlExecutor executor = new JdbcSqlExecutor() {
            @Override public List<ResultMap> getList(String sql, Object... args) {
                calls.incrementAndGet();
                ResultMap row = new ResultMap();
                row.put("k", "adapter.initialized");
                row.put("s", "SELECT 42");
                return Collections.singletonList(row);
            }
        };
        DlzDbAdapter adapter = new DlzDbAdapter(properties, () -> null, () -> executor, ds -> null);
        assertSame(executor, adapter.getSqlExecutor());
        assertSame(executor, adapter.getSqlExecutor());
        assertEquals(1, calls.get());
        assertEquals("SELECT 42", SqlHolder.getSql("key.adapter.initialized"));
    }

    @Test void failedSqlLoadRetriesWithoutRecreatingTheDataSource() {
        DlzDbProperties properties = new DlzDbProperties();
        properties.setUseDbSql(true);
        AtomicInteger sources = new AtomicInteger();
        AtomicInteger calls = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("配置查询失败");
        ISqlExecutor executor = new JdbcSqlExecutor() {
            @Override public List<ResultMap> getList(String sql, Object... args) {
                if (calls.incrementAndGet() == 1) throw failure;
                return Collections.emptyList();
            }
        };
        DlzDbAdapter adapter = new DlzDbAdapter(properties,
                () -> { sources.incrementAndGet(); return null; }, () -> executor, ds -> null);
        assertSame(failure, assertThrows(IllegalStateException.class, adapter::getSqlExecutor));
        assertSame(executor, adapter.getSqlExecutor());
        assertEquals(2, calls.get());
        assertEquals(1, sources.get());
    }
}