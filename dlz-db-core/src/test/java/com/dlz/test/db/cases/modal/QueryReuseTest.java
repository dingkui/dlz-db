package com.dlz.test.db.cases.modal;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.db.model.Page;
import com.dlz.db.option.*;
import com.dlz.db.option.point.WherePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.wrapper.*;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class QueryReuseTest extends BaseDBTest {
    @TableName("query_reuse_case") public static class Entity { public Long id; public Long tenantId; }
    static class Tenant implements DbOption, WherePoint {
        final int id;
        Tenant(int id) { this.id=id; }
        public SqlFragment contributeWhere(CrudContext c) { return SqlFragment.trusted("tenant_id = " + id); }
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS query_reuse_case(id INTEGER PRIMARY KEY,tenant_id INTEGER)");
        DB.jdbc.execute("DELETE FROM query_reuse_case");
        DB.jdbc.execute("INSERT INTO query_reuse_case VALUES(1,1),(2,2)");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM query_reuse_case"); }
    @Test void changedConditionsAndProjectionTakeEffectAfterExecution() {
        TableQuery query=DB.table.selectWrapper("query_reuse_case").setAllowFullQuery(true);
        assertEquals(2,query.queryList().size());
        query.eq("id",1).select("id");
        assertEquals(1,query.queryList().size());
        assertEquals(1,query.queryOne().size());
        assertEquals(1,query.count());
    }
    @Test void replacementOptionsAndPagingDoNotLeaveOldPredicates() {
        TableQuery query=DB.table.selectWrapper("query_reuse_case").options(new Tenant(1));
        assertEquals(1,query.queryOne().getInt("id"));
        query.options(new Tenant(2));
        assertEquals(2,query.queryOne().getInt("id"));
        assertFalse(query.where().getColumns().contains("tenant_id"));
        query.page(Page.build(1,10));
        assertEquals(1,query.queryPage().getTotal());
        assertEquals(2,query.queryPage().getRecords().get(0).getInt("id"));
        String first=query.jdbcSql().sql;
        assertEquals(first,query.jdbcSql().sql);
    }
    @Test void dynamicParametersAndReloadedNamedSqlAreReevaluated() {
        SqlQuery query=DB.sql.selectWrapper("SELECT * FROM query_reuse_case WHERE 1=1 [AND id=#{id}]");
        assertEquals(2,query.queryList().size());
        query.addPara("id",2);
        assertEquals(2,query.queryOne().getInt("id"));
        SqlHolder.addSqlSetting("key.test.reusable","SELECT 1",true);
        SqlQuery named=DB.sql.selectWrapper("key.test.reusable");
        assertEquals(1,named.queryInt());
        SqlHolder.addSqlSetting("key.test.reusable","SELECT 2",true);
        assertEquals(2,named.queryInt());
    }
    @Test void pojoAutoConditionsAreScopedToEachExecution() {
        Entity a=new Entity(); a.id=1L;
        Entity b=new Entity(); b.id=2L;
        PojoQuery<Entity> query=DB.pojo.selectWrapper(Entity.class).auto(a);
        assertEquals(1,query.queryOne().getInt("id"));
        query.auto(b);
        assertEquals(2,query.queryOne().getInt("id"));
        assertEquals(1,query.count());
        assertTrue(query.where().getColumns().isEmpty());
    }
}