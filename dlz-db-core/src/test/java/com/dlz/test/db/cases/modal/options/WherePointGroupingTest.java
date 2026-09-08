package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.model.BatchResult;
import com.dlz.db.option.*;
import com.dlz.db.option.point.WherePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class WherePointGroupingTest extends BaseDBTest {
    private static final String TABLE = "where_point_grouping";
    @TableName(TABLE) public static class Entity { public Long id; public Integer tenantId, shared, deleted; public String label; }
    static class Scope implements DbOption, WherePoint {
        public SqlFragment contributeWhere(CrudContext c) { return SqlFragment.trusted("tenant_id=1 OR shared=1 -- 权限备注"); }
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,tenant_id INTEGER,shared INTEGER,deleted INTEGER,label TEXT)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,1,0,0,'one'),(2,2,0,0,'two'),(3,2,1,0,'shared'),(4,1,1,1,'deleted')");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM " + TABLE); }
    private String label(int id) { return DB.jdbc.selectWrapper("SELECT label FROM " + TABLE + " WHERE id=?", id).queryStr(); }
    @Test void selectAndCountIntersectBusinessScopeAndLogicalDeleteFilter() {
        TableQuery query = DB.table.selectWrapper(TABLE).eq("id", 1).options(new Scope());
        assertEquals(1, query.count()); assertEquals(1, query.queryList().size()); assertEquals(1, query.queryOne().getInt("id"));
        assertEquals(0, DB.table.selectWrapper(TABLE).eq("id", 4).options(new Scope()).count());
    }
    @Test void updateDoesNotReachOtherSharedRows() {
        assertEquals(1, DB.table.updateWrapper(TABLE).set("label", "changed").eq("id", 1).options(DbOptions.resolve(DbOperation.UPDATE, new Scope())).execute());
        assertEquals("changed", label(1)); assertEquals("shared", label(3)); assertEquals("deleted", label(4));
    }
    @Test void physicalAndLogicalDeletePreserveBusinessScope() {
        assertEquals(1, DB.table.deleteWrapper(TABLE).eq("id", 1).options(DbOptions.resolve(DbOperation.DELETE, new Scope(), DeleteOption.PHYSICAL)).execute());
        assertEquals("shared", label(3)); assertEquals("deleted", label(4));
        assertEquals(1, DB.table.deleteWrapper(TABLE).eq("id", 3).options(DbOptions.resolve(DbOperation.DELETE, new Scope())).execute());
        assertEquals("two", label(2));
    }
    @Test void tableAndPojoBatchKeepExplicitConditionsInsidePrimaryKeyScope() {
        List<JSONMap> rows = Arrays.asList(new JSONMap().set("id", 1).set("label", "changed"), new JSONMap().set("id", 3).set("label", "blocked"));
        BatchResult table = DB.table.updateWrapper(TABLE).eq("id", 1).options(DbOptions.resolve(DbOperation.UPDATE, new Scope())).batch(rows, 1);
        table.throwIfFailed(); assertEquals(1, table.knownAffectedRows()); assertEquals("shared", label(3));
        Entity row = new Entity(); row.id = 3L; row.label = "blocked"; row.tenantId = 2; row.shared = 1; row.deleted = 0;
        PojoUpdate<Entity> update = DB.pojo.updateWrapper(Entity.class).eq("id", 1);
        update.options(DbOptions.resolve(DbOperation.UPDATE, new Scope()));
        BatchResult pojo = update.batch(Collections.singletonList(row)); pojo.throwIfFailed();
        assertEquals(0, pojo.knownAffectedRows()); assertEquals("shared", label(3));
    }
    static class OptionalScope implements DbOption, WherePoint {
        public SqlFragment contributeWhere(CrudContext c) { return SqlFragment.of("[tenant_id=#{tenant}]", new JSONMap().set("tenant", null)); }
    }
    @Test void omittedOptionalFragmentDoesNotLeaveEmptyParentheses() {
        assertEquals(1, DB.table.selectWrapper(TABLE).eq("id", 1).options(new OptionalScope()).count());
    }
}
