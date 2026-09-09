package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.option.*;
import com.dlz.db.plugin.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class LogicDeletePluginTest extends BaseDBTest {
    static final String TABLE="logic_plugin_case";
    List<DbOptionPlugin> saved;
    @TableName(TABLE) public static class Row { public Long id; public String label, state; }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,state TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'one','active'),(2,'two','active'),(3,'three','removed')");
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    LogicDeletePlugin plugin() {
        return LogicDeletePlugin.of(context->TABLE.equals(context.getTableName())
                ? new LogicDeletePlugin.Rule("state","active","removed") : null);
    }
    String state(int id) {return DB.jdbc.selectWrapper("SELECT state FROM "+TABLE+" WHERE id=?",id).queryStr();}

    @Test void pluginSuppliesConsistentInsertFilterAndDeleteMarkers() {
        DefaultPlugins.register(plugin());
        assertEquals(2,DB.table.selectWrapper(TABLE).count());
        DB.table.insertWrapper(TABLE).value("id",4).value("label","new").execute();
        assertEquals("active",state(4));
        DB.table.deleteWrapper(TABLE).eq("id",1).execute();
        assertEquals("removed",state(1));
        assertEquals(2,DB.table.selectWrapper(TABLE).count());
    }
    @Test void ruleIsResolvedOnceForDeleteDecisionAndWhere() {
        AtomicInteger calls=new AtomicInteger();
        DefaultPlugins.register(LogicDeletePlugin.of(context->{
            calls.incrementAndGet();
            return new LogicDeletePlugin.Rule("state","active","removed");
        }));
        DB.table.deleteWrapper(TABLE).eq("id",1).execute();
        assertEquals(1,calls.get());
        assertEquals("removed",state(1));
    }
    @Test void wrapperPhysicalModeDoesNotAffectOtherWrappersOrQueries() {
        DefaultPlugins.register(plugin());
        TableDelete physical=DB.table.deleteWrapper(TABLE).ignoreLogicDelete(true).eq("id",1);
        assertEquals(2,DB.table.selectWrapper(TABLE).count());
        DB.table.deleteWrapper(TABLE).eq("id",2).execute();
        assertEquals("removed",state(2));
        physical.execute();
        assertNull(state(1));
        assertTrue(physical.getDbOptions().has(DeleteOption.PHYSICAL));
        physical.ignoreLogicDelete(false);
        assertFalse(physical.getDbOptions().has(DeleteOption.PHYSICAL));
    }
    @Test void physicalConvenienceRestoresPojoOptions() {
        DefaultPlugins.register(plugin());
        PojoDelete<Row> delete=DB.pojo.deleteWrapper(Row.class).eq("id",1);
        DbOptions original=DbOptions.resolve(DbOperation.DELETE,DeleteOption.LOGIC);
        delete.options(original);
        delete.physical();
        assertSame(original,delete.getDbOptions());
        assertNull(state(1));
    }
    @Test void nullNormalMarkerUsesIsNullAndNullDeletedMarkerIsWritten() {
        DB.jdbc.execute("UPDATE "+TABLE+" SET state=NULL WHERE id=1");
        LogicDeleteOption option=new LogicDeleteOption(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("state",null,"gone")));
        assertEquals(1,DB.table.selectWrapper(TABLE).options(DbOptions.resolve(DbOperation.SELECT,option)).count());
        DB.table.deleteWrapper(TABLE).eq("id",1).options(DbOptions.resolve(DbOperation.DELETE,option)).execute();
        assertEquals("gone",state(1));
        LogicDeleteOption nullDeleted=new LogicDeleteOption(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("state","active",null)));
        DB.table.deleteWrapper(TABLE).eq("id",2).options(DbOptions.resolve(DbOperation.DELETE,nullDeleted)).execute();
        assertNull(state(2));
        assertEquals(1,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE+" WHERE id=2").queryLong());
    }
    @Test void declaredMissingColumnFailsBeforeDeleteInsteadOfFallingBack() {
        DefaultPlugins.register(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("missing","a","b")));
        assertThrows(RuntimeException.class,()->DB.table.deleteWrapper(TABLE).eq("id",1).execute());
        assertEquals("active",state(1));
    }
    @Test void batchDefaultsComeFromTheSameRuleWithoutInputMutation() {
        DefaultPlugins.register(plugin());
        JSONMap value=new JSONMap().set("id",1).set("label","changed");
        DB.table.updateWrapper(TABLE).batch(Collections.singletonList(value)).throwIfFailed();
        assertEquals("active",state(1));
        assertFalse(value.containsKey("state"));
        Row row=new Row();row.id=2L;row.label="changed";
        DB.pojo.updateWrapper(Row.class).batch(Collections.singletonList(row)).throwIfFailed();
        assertEquals("active",state(2));
        assertNull(row.state);
    }
    @Test void explicitNullInTableBatchIsNotRestoredByDefaultFilling() {
        DefaultPlugins.register(plugin());
        JSONMap row=new JSONMap().set("id",1).set("label","changed").set("state",null);
        DB.table.updateWrapper(TABLE).batch(Collections.singletonList(row)).throwIfFailed();
        assertNull(state(1));assertTrue(row.containsKey("state"));assertNull(row.get("state"));
    }
    @Test void laterPluginCannotReplaceTheDecidedDeleteMarker() {
        DefaultPlugins.register(plugin());
        assertThrows(RuntimeException.class,()->DB.table.deleteWrapper(TABLE).eq("id",1)
                .options(DbOptions.resolve(DbOperation.DELETE,
                        new FieldContributionPipelineTest.Fill("conflict","state","active",true))).execute());
        assertEquals("active",state(1));
    }
    @Test void ruleCanChooseDifferentColumnsForDifferentTables() {
        String second="logic_plugin_other";
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+second+"(id INTEGER PRIMARY KEY,removed INTEGER)");
        DB.jdbc.execute("DELETE FROM "+second);DB.jdbc.execute("INSERT INTO "+second+" VALUES(1,0)");
        DefaultPlugins.register(LogicDeletePlugin.of(context->TABLE.equals(context.getTableName())
                ? new LogicDeletePlugin.Rule("state","active","removed")
                : new LogicDeletePlugin.Rule("removed",0,1)));
        DB.table.deleteWrapper(TABLE).eq("id",1).execute();
        DB.table.deleteWrapper(second).eq("id",1).execute();
        assertEquals("removed",state(1));
        assertEquals(1,DB.jdbc.selectWrapper("SELECT removed FROM "+second).queryLong());
    }
}
