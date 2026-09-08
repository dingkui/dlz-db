package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.model.BatchResult;
import com.dlz.db.model.Page;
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

class WherePointParameterIsolationTest extends BaseDBTest {
    private static final String TABLE = "where_point_params";
    @TableName(TABLE) public static class Entity { public Long id; public Integer tenantId, status, deleted; public String label; }
    static class Filter implements DbOption, WherePoint {
        final String key, sql; final JSONMap params;
        Filter(String key, String sql, JSONMap params) { this.key = key; this.sql = sql; this.params = params; }
        public String key() { return key; }
        public SqlFragment contributeWhere(CrudContext c) { return SqlFragment.of(sql, params); }
    }
    private Filter tenant(int id) { return new Filter("tenant", "tenant_id=#{scope}", new JSONMap().set("scope", id)); }
    private Filter status(int id) { return new Filter("status", "status=#{scope}", new JSONMap().set("scope", id)); }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,tenant_id INTEGER,status INTEGER,deleted INTEGER,label TEXT)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,1,2,0,'one'),(2,2,2,0,'two'),(3,1,1,0,'three'),(4,1,2,1,'deleted')");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM " + TABLE); }
    private String label(int id) { return DB.jdbc.selectWrapper("SELECT label FROM " + TABLE + " WHERE id=?", id).queryStr(); }
    @Test void sameParameterNameInDifferentOptionsDoesNotChangeTenant() {
        TableQuery query = DB.table.selectWrapper(TABLE).options(tenant(1), status(2));
        assertEquals(1, query.queryList().size()); assertEquals(1, query.queryOne().getInt("id")); assertEquals(1, query.count());
    }
    @Test void businessSqlAndSetParametersRemainIndependentOfPluginParameters() {
        Filter scope = new Filter("tenant", "tenant_id=#{label}", new JSONMap().set("label", 1));
        assertEquals(0, DB.table.selectWrapper(TABLE).sql("id=#{scope}", new JSONMap().set("scope", 2)).options(tenant(1)).count());
        TableUpdate update = DB.table.updateWrapper(TABLE).set("label", "changed")
                .eq("id", 1).options(DbOptions.resolve(DbOperation.UPDATE, scope));
        assertEquals(1, update.execute()); assertEquals("changed", label(1)); assertEquals("two", label(2));
    }
    @Test void logicalAndPhysicalDeleteKeepIndependentPermissionParameters() {
        DbOptions options = DbOptions.resolve(DbOperation.DELETE, tenant(1), status(2));
        assertEquals(0, DB.table.deleteWrapper(TABLE).eq("id", 2).options(options).execute());
        PojoDelete<Entity> delete = DB.pojo.deleteWrapper(Entity.class).eq("id", 1); delete.options(options);
        assertEquals(1, delete.execute()); assertEquals("two", label(2));
        assertEquals(0, DB.table.deleteWrapper(TABLE).eq("id", 2)
                .options(DbOptions.resolve(DbOperation.DELETE, tenant(1), status(2), DeleteOption.PHYSICAL)).execute());
    }
    @Test void tableAndPojoBatchesKeepIndependentPermissionParameters() {
        List<JSONMap> values = Arrays.asList(new JSONMap().set("id", 1).set("label", "changed"), new JSONMap().set("id", 2).set("label", "blocked"));
        BatchResult result = DB.table.updateWrapper(TABLE).options(DbOptions.resolve(DbOperation.UPDATE, tenant(1), status(2))).batch(values, 1);
        result.throwIfFailed(); assertEquals(1, result.knownAffectedRows()); assertEquals("two", label(2));
        Entity row = new Entity(); row.id = 2L; row.label = "blocked"; row.tenantId = 2; row.status = 2; row.deleted = 0;
        PojoUpdate<Entity> pojo = DB.pojo.updateWrapper(Entity.class); pojo.options(DbOptions.resolve(DbOperation.UPDATE, tenant(1), status(2)));
        BatchResult blocked = pojo.batch(Collections.singletonList(row)); blocked.throwIfFailed();
        assertEquals(0, blocked.knownAffectedRows()); assertEquals("two", label(2));
    }
    @Test void nestedRepeatedAndNullParametersKeepTheirValuesAndDoNotMutateInput() {
        JSONMap params = new JSONMap().set("scope", new JSONMap().set("tenant", 1)).set("empty", null);
        Filter nested = new Filter("nested", "(tenant_id=#{scope.tenant} OR tenant_id=#{scope.tenant}) AND #{empty} IS NULL", params);
        TableQuery query = DB.table.selectWrapper(TABLE).eq("id", 1).options(nested, status(2));
        assertEquals(1, query.count()); assertTrue(params.containsKey("empty")); assertNull(params.get("empty"));
        assertEquals(2, params.size()); assertEquals(1, ((JSONMap) params.get("scope")).getInt("tenant"));
    }
    @Test void optionalAndTextParametersAreExpandedWithinTheirOwnFragment() {
        Filter first = new Filter("tenant", "[tenant_id=#{scope} ^#{enabled}] AND status IN (${statuses})", new JSONMap().set("scope", 1).set("enabled", true).set("statuses", Arrays.asList(1, 2)));
        Filter second = new Filter("status", "status=#{scope}", new JSONMap().set("scope", 2).set("enabled", false).set("statuses", Arrays.asList(9)));
        assertEquals(1, DB.table.selectWrapper(TABLE).options(first, second).queryOne().getInt("id"));
    }
    @Test void quotedPlaceholderTextIsNotRewrittenOrBound() {
        Filter text = new Filter("literal", "tenant_id=#{scope} AND '#{scope}'='#{scope}' /* #{unused} */", new JSONMap().set("scope", 1));
        TableQuery query = DB.table.selectWrapper(TABLE).eq("id", 1).options(text, status(2));
        JdbcItem jdbc = query.jdbcSql(); assertTrue(jdbc.sql.contains("'#{scope}'='#{scope}'")); assertEquals(1, query.queryOne().getInt("id"));
    }
    @Test void repeatedBuildsReleaseOldInternalBindingsAndKeepUserParameters() {
        TableQuery query = DB.table.selectWrapper(TABLE).options(tenant(1), status(2));
        query.addPara("callerValue", "keep"); query.jdbcSql();
        int size = query.getPara().size();
        for (int i = 0; i < 20; i++) { query.jdbcSql(); assertEquals(size, query.getPara().size()); }
        assertEquals("keep", query.getPara().get("callerValue"));
        query.options(DbOptions.EMPTY); query.jdbcSql();
        assertTrue(query.getPara().size() < size); assertEquals("keep", query.getPara().get("callerValue"));
    }    @Test void reusePagingAndChangingOptionsDoNotReuseOldValues() {
        Filter tenant = tenant(1); TableQuery query = DB.table.selectWrapper(TABLE).options(tenant, status(2)).page(Page.build(1, 1));
        JdbcItem first = query.jdbcSql();
        for (int i = 0; i < 3; i++) {
            assertEquals(1, query.queryPage().getRecords().get(0).getInt("id"));
            JdbcItem next = query.jdbcSql(); assertEquals(first.sql, next.sql); assertArrayEquals(first.paras, next.paras);
        }
        tenant.params.put("scope", 2); assertEquals(2, query.queryPage().getRecords().get(0).getInt("id"));
        query.options(tenant(1), status(1)); assertEquals(3, query.queryPage().getRecords().get(0).getInt("id"));
    }
}