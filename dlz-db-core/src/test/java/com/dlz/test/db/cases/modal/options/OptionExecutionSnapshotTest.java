package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.interceptor.DbPlugin;
import com.dlz.db.interceptor.SqlBuildInterceptor;
import com.dlz.db.model.Page;
import com.dlz.db.model.ResultMap;
import com.dlz.db.option.*;
import com.dlz.db.option.point.WherePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.wrapper.TableQuery;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class OptionExecutionSnapshotTest extends BaseDBTest {
    private static final String TABLE = "option_snapshot_case";
    private List<SqlBuildInterceptor> original;
    private final AtomicInteger supplied = new AtomicInteger();

    @TableName(TABLE) public static class Entity { public Long id; public Long tenantId; }

    static final class Tenant implements DbOption, WherePoint {
        final int id;
        Tenant(int id) { this.id = id; }
        public SqlFragment contributeWhere(CrudContext context) {
            return SqlFragment.trusted("tenant_id = " + id);
        }
    }

    @BeforeEach void prepare() {
        original = new ArrayList<>(DbPlugin.getInterceptors());
        DbPlugin.clearInterceptors();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,tenant_id INTEGER)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,1),(2,2),(3,2)");
    }

    @AfterEach void clean() {
        DbPlugin.clearInterceptors();
        original.forEach(DbPlugin::registerInterceptor);
        DB.jdbc.execute("DELETE FROM " + TABLE);
    }

    private void registerChangingTenant() {
        DbPlugin.registerInterceptor((operation, table) -> {
            if (operation != DbOperation.SELECT || !TABLE.equals(table)) return Collections.emptyList();
            int tenant = (supplied.incrementAndGet() - 1) % 2 + 1;
            return Arrays.asList(new Tenant(tenant), new ConvertOption(column -> column));
        });
    }

    @Test void countAndRowsShareOptionsButTheNextExecutionRefreshesThem() {
        registerChangingTenant();
        TableQuery query = DB.table.selectWrapper(TABLE).page(Page.build(1, 10));
        Page<ResultMap> first = query.queryPage();
        assertEquals(1, supplied.get());
        assertEquals(1, first.getTotal());
        assertEquals(1, first.getRecords().size());
        assertEquals(1, first.getRecords().get(0).getInt("tenant_id"));
        Page<ResultMap> second = query.queryPage();
        assertEquals(2, supplied.get());
        assertEquals(2, second.getTotal());
        assertEquals(2, second.getRecords().size());
        assertEquals(2, second.getRecords().get(0).getInt("tenant_id"));
    }

    @Test void pojoQueriesUseTheSameSnapshotAsTheirTableBuilder() {
        registerChangingTenant();
        Page<ResultMap> page = DB.pojo.selectWrapper(Entity.class).page(Page.build(1, 10)).queryPage();
        assertEquals(1, supplied.get());
        assertEquals(1, page.getTotal());
        assertEquals(1, page.getRecords().get(0).getInt("tenant_id"));
    }

    @Test void nestedQueriesAndFailuresRestoreTheOuterSnapshot() {
        registerChangingTenant();
        AtomicBoolean entered = new AtomicBoolean();
        AtomicReference<TableQuery> outer = new AtomicReference<>();
        TableQuery query = DB.table.selectWrapper(TABLE).convert(column -> {
            if (entered.compareAndSet(false, true)) {
                assertEquals(2, DB.table.selectWrapper(TABLE).eq("id", 2).queryOne().getInt("tenant_id"));
                assertThrows(RuntimeException.class, () -> DB.table.selectWrapper(TABLE)
                        .select("missing_column").queryOne());
                assertTrue(outer.get().jdbcSql().sql.contains("tenant_id = 1"));
            }
            return "outer_" + column;
        });
        outer.set(query);
        assertEquals(1, query.queryOne().getInt("outer_tenant_id"));
        assertEquals(3, supplied.get());
        assertEquals(2, query.queryList().size());
        assertEquals(4, supplied.get());
    }

    @Test void standaloneBuildResolvesOnceAndIncludesDefaultLockOptions() {
        DbPlugin.registerInterceptor((operation, table) -> {
            if (!TABLE.equals(table)) return Collections.emptyList();
            supplied.incrementAndGet();
            return Arrays.asList(new Tenant(1), SelectOption.FOR_UPDATE);
        });
        TableQuery query = DB.table.selectWrapper(TABLE);
        assertTrue(query.jdbcSql().sql.contains("FOR UPDATE"));
        assertEquals(1, supplied.get());
        query.jdbcSql();
        assertEquals(2, supplied.get());
    }

    @Test void failedOptionSupplyDoesNotLeakIntoTheNextExecution() {
        DbPlugin.registerInterceptor((operation, table) -> {
            if (!TABLE.equals(table)) return Collections.emptyList();
            if (supplied.incrementAndGet() == 1) throw new IllegalStateException("模拟选项获取失败");
            return Collections.singletonList(new Tenant(1));
        });
        TableQuery query = DB.table.selectWrapper(TABLE);
        assertThrows(IllegalStateException.class, query::queryOne);
        assertEquals(1, query.queryOne().getInt("id"));
        assertEquals(2, supplied.get());
    }
}