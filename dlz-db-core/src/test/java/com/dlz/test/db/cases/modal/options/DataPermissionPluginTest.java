package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.model.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.SelectLockPoint;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.*;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class DataPermissionPluginTest extends BaseDBTest {
    static final String TABLE="permission_plugin_case";
    List<DbOptionPlugin> saved;
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,owner_id INTEGER,dept_id INTEGER,tenant_id INTEGER,label TEXT,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,7,10,1,'one',0),(2,8,20,1,'two',0),(3,7,20,2,'three',0)");
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    DataPermissionPlugin.Rule filter(String sql,JSONMap values) {return DataPermissionPlugin.Rule.filter(SqlFragment.of(sql,values));}
    void install(DataPermissionPlugin.Rule rule) {DefaultPlugins.register(DataPermissionPlugin.of(context->rule));}

    @Test void fourDecisionsHaveExplicitMeaning() {
        assertNotEquals(DataPermissionPlugin.Rule.notApplicable().getDecision(),DataPermissionPlugin.Rule.all().getDecision());
        install(DataPermissionPlugin.Rule.notApplicable());assertEquals(3,DB.table.selectWrapper(TABLE).setAllowFullQuery(true).count());
        DefaultPlugins.clear();install(DataPermissionPlugin.Rule.all());assertEquals(3,DB.table.selectWrapper(TABLE).setAllowFullQuery(true).count());
        DefaultPlugins.clear();install(DataPermissionPlugin.Rule.deny());assertEquals(0,DB.table.selectWrapper(TABLE).count());
        assertEquals(0,DB.table.updateWrapper(TABLE).eq("id",1).set("label","wrong").execute());
        assertEquals(0,DB.table.deleteWrapper(TABLE).eq("id",1).execute());
        DefaultPlugins.clear();install(DataPermissionPlugin.Rule.all());
        assertEquals(0,DB.table.updateWrapper(TABLE).set("label","wrong").execute());
    }
    @Test void internalOrIsGroupedBeforeCombiningTenantAndBusinessConditions() {
        install(filter("owner_id = #{owner} OR dept_id = #{dept}",new JSONMap().set("owner",7).set("dept",20)));
        DefaultPlugins.register(TenantPlugin.of(context->new TenantPlugin.Rule("tenant_id",1)));
        assertEquals(2,DB.table.selectWrapper(TABLE).count());
        assertEquals(1,DB.table.selectWrapper(TABLE).eq("id",1).count());
        assertEquals(0,DB.table.selectWrapper(TABLE).eq("id",3).count());
    }
    @Test void operationsCanHaveDifferentPermissionDecisions() {
        DefaultPlugins.register(DataPermissionPlugin.of(context->context.getOperation()==DbOperation.SELECT
                ? DataPermissionPlugin.Rule.all() : DataPermissionPlugin.Rule.deny()));
        assertEquals(3,DB.table.selectWrapper(TABLE).setAllowFullQuery(true).count());
        assertEquals(0,DB.table.updateWrapper(TABLE).set("label","wrong").eq("id",1).execute());
        assertEquals(0,DB.table.deleteWrapper(TABLE).eq("id",1).execute());
    }
    @Test void nullOrFailedRuleDoesNotGrantAccess() {
        DefaultPlugins.register(DataPermissionPlugin.of(context->null));
        assertThrows(RuntimeException.class,()->DB.table.selectWrapper(TABLE).queryList());
        DefaultPlugins.clear();
        DefaultPlugins.register(DataPermissionPlugin.of(context->{throw new IllegalStateException("权限加载失败");}));
        assertThrows(RuntimeException.class,()->DB.table.selectWrapper(TABLE).queryList());
    }
    @Test void expandedEmptyPermissionCannotDisappearSilently() {
        install(filter("[AND owner_id = #{missing}]",new JSONMap()));
        assertThrows(RuntimeException.class,()->DB.table.selectWrapper(TABLE).queryList());
    }
    static class MutateOnSecondBuild implements DbOption, SelectLockPoint {
        final JSONMap values;int builds;
        MutateOnSecondBuild(JSONMap values) {this.values=values;}
        public SelectLockMode chooseSelectLock(CrudContext context) {
            if (++builds==2) values.set("owner",8);
            return SelectLockMode.NONE;
        }
    }
    @Test void pageCountAndRowsShareExpandedParameters() {
        JSONMap values=new JSONMap().set("owner",7);
        AtomicInteger calls=new AtomicInteger();
        DefaultPlugins.register(DataPermissionPlugin.of(context->{
            calls.incrementAndGet();return filter("owner_id = #{owner}",values);
        }));
        TableQuery query=DB.table.selectWrapper(TABLE).page(Page.build(1,10))
                .options(DbOptions.resolve(DbOperation.SELECT,new MutateOnSecondBuild(values)));
        Page<ResultMap> page=query.queryPage();
        assertEquals(2,page.getTotal());assertEquals(2,page.getRecords().size());assertEquals(1,calls.get());
        assertEquals(1,query.queryPage().getTotal());assertEquals(2,calls.get());
    }
    @Test void sameNamedParametersCannotOverwriteAnotherPlugin() {
        install(filter("owner_id = #{dlzTenant}",new JSONMap().set("dlzTenant",7)));
        DefaultPlugins.register(TenantPlugin.of(context->new TenantPlugin.Rule("tenant_id",1)));
        assertEquals(1,DB.table.selectWrapper(TABLE).count());
    }
    @Test void existsExpressionWorksAndDeleteRewriteKeepsDeletePermissions() {
        install(filter("EXISTS (SELECT 1 WHERE owner_id = #{owner})",new JSONMap().set("owner",7)));
        DefaultPlugins.register(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("deleted",0,1)));
        assertEquals(0,DB.table.deleteWrapper(TABLE).eq("id",2).execute());
        assertEquals(1,DB.table.deleteWrapper(TABLE).eq("id",1).execute());
        assertEquals(1,DB.jdbc.selectWrapper("SELECT deleted FROM "+TABLE+" WHERE id=1").queryLong());
    }
    @Test void batchUpdateAppliesPermissionToEveryRow() {
        install(filter("owner_id = #{owner}",new JSONMap().set("owner",7)));
        DB.table.updateWrapper(TABLE).batch(Arrays.asList(
                new JSONMap().set("id",1).set("label","changed"),
                new JSONMap().set("id",2).set("label","wrong")),1).throwIfFailed();
        assertEquals("changed",DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=1").queryStr());
        assertEquals("two",DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=2").queryStr());
    }
    @Test void rawQueryAndInsertRejectExplicitRowPermissionOption() {
        DataPermissionOption option=new DataPermissionOption(DataPermissionPlugin.of(context->DataPermissionPlugin.Rule.deny()));
        assertThrows(RuntimeException.class,()->DB.jdbc.selectWrapper("SELECT * FROM "+TABLE)
                .options(DbOptions.resolve(DbOperation.SELECT,option)).queryList());
        assertThrows(RuntimeException.class,()->DbOptions.resolve(DbOperation.INSERT,option));
    }
}
