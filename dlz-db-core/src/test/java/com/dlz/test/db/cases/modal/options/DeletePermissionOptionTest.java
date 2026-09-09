package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.interceptor.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.WherePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.sql.SqlFragment;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class DeletePermissionOptionTest extends BaseDBTest {
    private static final String TABLE = "delete_permission_case";
    private List<DbOptionPlugin> original;
    @TableName(TABLE) public static class Entity { public Long id; public Integer tenantId, deleted; }
    static class Tenant implements DbOption, WherePoint {
        public boolean supports(DbOperation operation) { return operation == DbOperation.DELETE; }
        public SqlFragment contributeWhere(CrudContext context) {
            assertEquals(DbOperation.DELETE, context.getOperation());
            return SqlFragment.trusted("tenant_id = 1");
        }
    }
    @BeforeEach void prepare() {
        original = new ArrayList<>(DefaultPlugins.snapshot());
        DefaultPlugins.clear();
        DefaultPlugins.register(new LogicDeleteInterceptor("deleted"));
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,tenant_id INTEGER,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,1,0),(2,2,0)");
    }
    @AfterEach void clean() {
        DefaultPlugins.clear(); original.forEach(DefaultPlugins::register);
        DB.jdbc.execute("DELETE FROM " + TABLE);
    }
    @Test void logicalDeletePreservesDeleteOnlyOptionsForTableAndPojo() {
        DbOptions options = DbOptions.resolve(DbOperation.DELETE, new Tenant());
        assertEquals(0, DB.table.deleteWrapper(TABLE).eq("id", 2).options(options).execute());
        com.dlz.db.wrapper.PojoDelete<Entity> blocked = DB.pojo.deleteWrapper(Entity.class).eq("id", 2);
        blocked.options(options);
        assertEquals(0, blocked.execute());
        assertEquals(0, DB.jdbc.selectWrapper("SELECT deleted FROM " + TABLE + " WHERE id=2").queryInt());
        com.dlz.db.wrapper.PojoDelete<Entity> allowed = DB.pojo.deleteWrapper(Entity.class).eq("id", 1);
        allowed.options(options);
        assertEquals(1, allowed.execute());
        assertEquals(1, DB.jdbc.selectWrapper("SELECT deleted FROM " + TABLE + " WHERE id=1").queryInt());
    }
    @Test void physicalDeleteAlsoPreservesTheDeleteOperation() {
        DbOptions options = DbOptions.resolve(DbOperation.DELETE, new Tenant(), DeleteOption.PHYSICAL);
        assertEquals(0, DB.table.deleteWrapper(TABLE).eq("id", 2).options(options).execute());
        assertEquals(1, DB.table.deleteWrapper(TABLE).eq("id", 1).options(options).execute());
        assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM " + TABLE).queryLong());
    }
    @Test void interceptorOptionsAreResolvedOncePerDeleteAndDoNotLeakToUpdates() {
        AtomicInteger calls = new AtomicInteger();
        DefaultPlugins.register(() -> Collections.singletonList(new Tenant() {
            @Override public SqlFragment contributeWhere(CrudContext context) {
                if (!TABLE.equals(context.getTableName())) return null;
                context.once(this,calls::incrementAndGet);
                return super.contributeWhere(context);
            }
        }));
        assertEquals(0, DB.table.deleteWrapper(TABLE).eq("id", 2).execute());
        assertEquals(1, calls.get());
        assertEquals(1, DB.table.updateWrapper(TABLE).eq("id", 2).set("tenant_id", 3).execute());
        assertEquals(1, calls.get());
    }
}