package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.option.*;
import com.dlz.db.plugin.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class AuditFieldPluginTest extends BaseDBTest {
    static final String TABLE="audit_plugin_case";
    List<DbOptionPlugin> saved;
    final AtomicInteger calls=new AtomicInteger();
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label;
        Row(long id) {this.id=id;this.label="changed";}
    }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,created_by INTEGER,created_at INTEGER,updated_by INTEGER,updated_at INTEGER,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'one',5,10,5,10,0),(2,'two',5,10,5,10,0)");
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    void install() {
        DefaultPlugins.register(AuditFieldPlugin.of(context->AuditFieldPlugin.Rule.fields(
                "created_by","created_at","updated_by","updated_at",7,100+calls.incrementAndGet())));
    }
    long value(String field,long id) {return DB.jdbc.selectWrapper("SELECT "+field+" FROM "+TABLE+" WHERE id=?",id).queryLong();}

    @Test void insertInitializesAuditFieldsWithOneUserAndTimeSnapshot() {
        install();
        JSONMap input=new JSONMap().set("id",3).set("label","new");
        DB.table.insertWrapper(TABLE).value(input).execute();
        assertEquals(1,calls.get());
        assertEquals(7,value("created_by",3));assertEquals(7,value("updated_by",3));
        assertEquals(101,value("created_at",3));assertEquals(101,value("updated_at",3));
        assertFalse(input.containsKey("created_by"));
    }
    @Test void updateOverwritesModificationFieldsAndLeavesUnassignedCreationFields() {
        install();
        DB.table.updateWrapper(TABLE).set("label","changed").set("updated_by",99).eq("id",1).execute();
        assertEquals(7,value("updated_by",1));assertEquals(101,value("updated_at",1));
        assertEquals(5,value("created_by",1));assertEquals(10,value("created_at",1));
        assertEquals(1,calls.get());
    }
    @Test void insertCanPreserveHistoricalValuesOrForceServerValues() {
        install();
        DB.table.insertWrapper(TABLE).value("id",3).value("created_by",99).execute();
        assertEquals(99,value("created_by",3));
        DefaultPlugins.clear();
        Map<String,Object> values=new HashMap<>();values.put("created_by",7);
        AuditFieldPlugin.Rule rule=new AuditFieldPlugin.Rule(values,Collections.emptyMap(),true,true);
        values.put("created_by",99);
        DefaultPlugins.register(AuditFieldPlugin.of(context->rule));
        DB.table.insertWrapper(TABLE).value("id",4).value("created_by",99).execute();
        assertEquals(7,value("created_by",4));
    }
    @Test void logicalDeleteUpdatesModificationAuditButPhysicalDeleteDoesNotFill() {
        install();DefaultPlugins.register(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("deleted",0,1)));
        DB.table.deleteWrapper(TABLE).eq("id",1).execute();
        assertEquals(7,value("updated_by",1));assertEquals(101,value("updated_at",1));
        assertEquals(5,value("created_by",1));
        DB.table.deleteWrapper(TABLE).eq("id",2).ignoreLogicDelete(true).execute();
        assertEquals(1,calls.get());
    }
    @Test void ignoredForcedAuditFieldRejectsTheWrite() {
        install();
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","changed").eq("id",1)
                .ignore((name,value)->"updated_at".equals(name)).execute());
        assertEquals(10,value("updated_at",1));
    }
    @Test void pojoBatchFillsColumnsAbsentFromEntityAndSharesTime() {
        install();
        Row first=new Row(1),second=new Row(2);
        DB.pojo.updateWrapper(Row.class).batch(Arrays.asList(first,second),1).throwIfFailed();
        assertEquals(1,calls.get());
        assertEquals(101,value("updated_at",1));assertEquals(101,value("updated_at",2));
        assertEquals(10,value("created_at",1));
        assertEquals("changed",first.label);
    }
    @Test void tableBatchUsesCompleteInputAndFillsModificationFields() {
        install();
        JSONMap first=new JSONMap().set("id",1).set("label","changed").set("created_by",5).set("created_at",10).set("deleted",0);
        DB.table.updateWrapper(TABLE).batch(Collections.singletonList(first)).throwIfFailed();
        assertEquals(101,value("updated_at",1));assertEquals(10,value("created_at",1));
        assertFalse(first.containsKey("updated_at"));
    }
    @Test void aFieldSubsetNeedsOnlyItsOwnMetadata() {
        DefaultPlugins.register(AuditFieldPlugin.of(context->AuditFieldPlugin.Rule.fields(null,null,null,"updated_at",null,42)));
        DB.table.updateWrapper(TABLE).set("label","changed").eq("id",1).execute();
        assertEquals(42,value("updated_at",1));assertEquals(5,value("updated_by",1));
    }
    @Test void emptyBusinessUpdateCannotBecomeAuditOnlyWrite() {
        install();
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).eq("id",1).execute());
        assertEquals(10,value("updated_at",1));assertEquals(0,calls.get());
    }
}
