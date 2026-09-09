package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.exception.OptimisticLockException;
import com.dlz.db.option.*;
import com.dlz.db.plugin.*;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class OptimisticLockPluginTest extends BaseDBTest {
    static final String TABLE="optimistic_plugin_case";
    List<DbOptionPlugin> saved;
    final AtomicInteger calls=new AtomicInteger();
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id=1L;
        public String label="changed";
        public Integer version=4;
    }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,version INTEGER,tenant_id INTEGER,owner_id INTEGER,updated_by INTEGER,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'one',4,7,9,0,0),(2,'two',4,8,10,0,0)");
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    OptimisticLockPlugin plugin() {
        return OptimisticLockPlugin.of(context->{calls.incrementAndGet();return new OptimisticLockPlugin.Rule("version");});
    }
    void install() {DefaultPlugins.register(plugin());}
    TableUpdate update(int id,Object version) {
        return DB.table.updateWrapper(TABLE).set("label","changed").set("version",version).eq("id",id);
    }
    long version(int id) {return DB.jdbc.selectWrapper("SELECT version FROM "+TABLE+" WHERE id=?",id).queryLong();}
    void conflict(Runnable action) {
        RuntimeException error=assertThrows(RuntimeException.class,action::run);
        Throwable cause=error;
        while (!(cause instanceof OptimisticLockException) && cause.getCause()!=null) cause=cause.getCause();
        assertInstanceOf(OptimisticLockException.class,cause);
    }

    @Test void updateChecksOldVersionAndIncrementsOnce() {
        install();TableUpdate update=update(1,4);
        assertEquals(1,update.execute());assertEquals(5,version(1));assertEquals(1,calls.get());
        conflict(update::execute);assertEquals(5,version(1));
    }
    @Test void previewsDoNotMutateTheInputOrAccumulateVersionPredicates() {
        install();TableUpdate update=update(1,4);
        assertEquals(update.jdbcSql().sql,update.jdbcSql().sql);
        assertEquals(4,version(1));assertEquals(1,update.execute());assertEquals(5,version(1));
        assertEquals(3,calls.get());
    }
    @Test void pojoKeepsTheClientsOldVersionUntilTheyReload() {
        install();Row row=new Row();
        PojoUpdate<Row> update=DB.pojo.updateWrapper(Row.class).set(row).eq("id",1);
        update.jdbcSql();update.jdbcSql();assertEquals(4,row.version);
        assertEquals(1,update.execute());assertEquals(4,row.version);assertEquals(5,version(1));
        conflict(update::execute);
    }
    @Test void missingWrongTypedAndOverflowingVersionsRejectBeforeWriting() {
        install();
        for (Object invalid:Arrays.asList(null,"4",4.0,-1,Integer.MAX_VALUE,Long.MAX_VALUE,"sql:version+1"))
            assertThrows(RuntimeException.class,()->update(1,invalid).execute());
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","changed").eq("id",1).execute());
        assertEquals(4,version(1));
    }
    @Test void primaryKeyEqualityIsRequiredAndOrBranchesAreNotUniqueProof() {
        install();
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","changed").set("version",4).ge("id",1).execute());
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","changed").set("version",4)
                .ors(or->or.eq("id",1).eq("id",2)).execute());
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","changed").set("version",4)
                .sql("id = #{id}",new JSONMap("id",1)).execute());
        assertEquals(1,DB.table.updateWrapper(TABLE).set("label","changed").set("version",4)
                .ands(and->and.eq("id",1).ors(or->or.eq("label","one").eq("label","two"))).execute());
        assertEquals(4,version(2));
    }
    @Test void tablesWithoutSingleDatabasePrimaryKeyAreRejected() {
        install();
        for (String table:Arrays.asList("optimistic_no_pk","optimistic_composite_pk")) {
            DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+table+"(id INTEGER,other_id INTEGER,label TEXT,version INTEGER"
                    +(table.contains("composite")?",PRIMARY KEY(id,other_id)":"")+")");
            assertThrows(RuntimeException.class,()->DB.table.updateWrapper(table).set("label","changed").set("version",4).eq("id",1).jdbcSql());
        }
    }
    @Test void insertInitialVersionAndExplicitHistoricalVersionAreSupported() {
        install();
        JSONMap input=new JSONMap().set("id",3).set("label","new");
        DB.table.insertWrapper(TABLE).value(input).execute();
        assertEquals(0,version(3));assertFalse(input.containsKey("version"));
        DB.table.insertWrapper(TABLE).value("id",4).value("version",9).execute();assertEquals(9,version(4));
        assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).value("id",5).value("version",null).execute());
    }
    @Test void batchAndBothDeleteModesAreRejectedBeforeSql() {
        install();
        JSONMap row=new JSONMap().set("id",1).set("label","changed").set("version",4);
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).batch(Collections.singletonList(row)));
        assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).batch(Collections.singletonList(row)));
        assertThrows(RuntimeException.class,()->DB.pojo.updateWrapper(Row.class).batch(Collections.singletonList(new Row())));
        assertThrows(RuntimeException.class,()->DB.table.deleteWrapper(TABLE).eq("id",1).execute());
        DefaultPlugins.register(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("deleted",0,1)));
        assertThrows(RuntimeException.class,()->DB.table.deleteWrapper(TABLE).eq("id",1).execute());
        assertEquals(4,version(1));
    }
    @Test void ignoredOrConflictingVersionContributionsCannotDisableTheCheck() {
        install();
        assertThrows(RuntimeException.class,()->update(1,4).ignore((name,value)->"version".equals(name)).execute());
        DefaultPlugins.register(AuditFieldPlugin.of(context->new AuditFieldPlugin.Rule(
                Collections.emptyMap(),Collections.singletonMap("version",8))));
        assertThrows(RuntimeException.class,()->update(1,4).execute());
        assertEquals(4,version(1));
    }
    @Test void tenantPermissionAuditAndVersionShareTheActualUpdate() {
        install();
        DefaultPlugins.register(TenantPlugin.of(context->new TenantPlugin.Rule("tenant_id",7)));
        DefaultPlugins.register(DataPermissionPlugin.of(context->DataPermissionPlugin.Rule.filter(
                SqlFragment.of("owner_id = #{owner}",new JSONMap("owner",9)))));
        DefaultPlugins.register(AuditFieldPlugin.of(context->AuditFieldPlugin.Rule.fields(null,null,"updated_by",null,11,null)));
        DefaultPlugins.register(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("deleted",0,1)));
        assertEquals(1,update(1,4).execute());
        assertEquals(11,DB.jdbc.selectWrapper("SELECT updated_by FROM "+TABLE+" WHERE id=1").queryLong());
        conflict(()->update(2,4).execute());conflict(()->update(999,4).execute());
        assertEquals(4,version(2));
    }
    @Test void explicitOptionAndExternalExpectedVersionUseTheSamePipeline() {
        OptimisticLockOption option=new OptimisticLockOption(OptimisticLockPlugin.of(
                context->new OptimisticLockPlugin.Rule("version",0,4)));
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","changed").eq("id",1)
                .options(DbOptions.resolve(DbOperation.UPDATE,option));
        assertEquals(1,update.execute());assertEquals(5,version(1));
        conflict(update::execute);
    }
    @Test void operationRulesCanExcludeUnsupportedPathsExplicitly() {
        DefaultPlugins.register(OptimisticLockPlugin.of(context->context.isBatch() || context.getOperation()==DbOperation.DELETE
                ? null : new OptimisticLockPlugin.Rule("version")));
        assertEquals(1,DB.table.deleteWrapper(TABLE).eq("id",1).execute());
    }
}
