package com.dlz.test.db.cases.modal.batch;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.interceptor.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.WherePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class BatchWherePermissionTest extends BaseDBTest {
    private static final String TABLE = "batch_where_permission";
    private List<DbOptionPlugin> original;
    @TableName(TABLE) public static class Entity { public Long id; public Integer tenantId, deleted; public String label; }
    static class Tenant implements DbOption, WherePoint {
        final int id;
        Tenant(int id) { this.id = id; }
        public SqlFragment contributeWhere(CrudContext context) {
            return SqlFragment.of("tenant_id = #{batchTenant}", new JSONMap().set("batchTenant", id));
        }
    }
    @BeforeEach void prepare() {
        original = new ArrayList<>(DefaultPlugins.snapshot()); DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,tenant_id INTEGER,deleted INTEGER,label TEXT)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,1,0,'one'),(2,2,0,'two'),(3,1,1,'deleted')");
    }
    @AfterEach void clean() { DefaultPlugins.clear(); original.forEach(DefaultPlugins::register); DB.jdbc.execute("DELETE FROM " + TABLE); }
    private JSONMap row(long id, int tenant) { return new JSONMap().set("id", id).set("tenantId", tenant).set("deleted", 0).set("label", "changed"); }
    private String label(int id) { return DB.jdbc.selectWrapper("SELECT label FROM " + TABLE + " WHERE id=?", id).queryStr(); }

    @Test void globalPermissionAndExplicitConditionRestrictEveryBatchRow() {
        AtomicInteger calls = new AtomicInteger();
        DefaultPlugins.register(() -> Collections.singletonList(new Tenant(1) {
            @Override public boolean supports(DbOperation operation) { return operation == DbOperation.UPDATE; }
            @Override public SqlFragment contributeWhere(CrudContext context) {
                if (!TABLE.equals(context.getTableName())) return null;
                context.once(this,calls::incrementAndGet);
                return super.contributeWhere(context);
            }
        }));
        DB.table.updateWrapper(TABLE).in("id", Arrays.asList(1, 2))
                .batch(Arrays.asList(row(1, 1), row(2, 2), row(3, 1)), 1).throwIfFailed();
        assertEquals(1, calls.get());
        assertEquals("changed", label(1)); assertEquals("two", label(2)); assertEquals("deleted", label(3));
    }
    @Test void pojoBatchHonorsItsOwnPermissionOption() {
        Entity entity = new Entity(); entity.id = 2L; entity.tenantId = 2; entity.deleted = 0; entity.label = "changed";
        PojoUpdate<Entity> update = DB.pojo.updateWrapper(Entity.class);
        update.options(DbOptions.resolve(DbOperation.UPDATE, new Tenant(1)));
        update.batch(Collections.singletonList(entity)).throwIfFailed();
        assertEquals("two", label(2));
        update.options(DbOptions.resolve(DbOperation.UPDATE, new Tenant(2)));
        update.batch(Collections.singletonList(entity)).throwIfFailed();
        assertEquals("changed", label(2));
    }
    @Test void batchUpdatesDoNotReviveLogicallyDeletedRows() {
        DefaultPlugins.register(new LogicDeleteInterceptor("deleted"));
        DB.batch.update(TABLE, Collections.singletonList(row(3, 1))).throwIfFailed();
        assertEquals("deleted", label(3));
        assertEquals(1, DB.jdbc.selectWrapper("SELECT deleted FROM " + TABLE + " WHERE id=3").queryInt());
    }
    @Test void unsupportedOptionsAndSetValuesFailBeforeAnyWrite() {
        TableUpdate update = DB.table.updateWrapper(TABLE).options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.IGNORE_NULL));
        assertThrows(DbParameterException.class, () -> update.batch(Collections.singletonList(row(1, 1))));
        assertThrows(DbParameterException.class, () -> DB.table.updateWrapper(TABLE).set("label", "extra").batch(Collections.singletonList(row(1, 1))));
        assertEquals("one", label(1));
    }
}