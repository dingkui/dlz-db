package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.internal.mapper.name.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.*;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.db.wrapper.TableUpdate;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 大写元数据与不同大小写的写入入口必须遵守同一套字段约束。 */
class OptionWriteColumnTest extends BaseDBTest {
    static final String TABLE="option_write_columns";
    List<DbOptionPlugin> saved;
    INameConverter names;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long ID=1L;
        public Integer TENANT_ID;
        public String LABEL="bean";
    }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        names=DbConvertUtil.defaultNameConvert;DbConvertUtil.defaultNameConvert=new NameConvertNative();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(ID INTEGER PRIMARY KEY,TENANT_ID INTEGER,VERSION INTEGER,UPDATED_BY INTEGER,DELETED INTEGER,LABEL TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,1,4,7,0,'original')");
    }
    @AfterEach void restore() {
        DbConvertUtil.defaultNameConvert=names;
        DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);
    }
    long value(String column) {return DB.jdbc.selectWrapper("SELECT "+column+" FROM "+TABLE+" WHERE id=1").queryLong();}
    void tenant(String column) {DefaultPlugins.register(TenantPlugin.of(c->new TenantPlugin.Rule(column,1)));}

    @Test void tenantRejectsForeignValuesInEitherCaseBeforeWriting() {
        for(String rule:Arrays.asList("tenant_id","TENANT_ID")) {
            DefaultPlugins.clear();tenant(rule);
            for(String input:Arrays.asList("tenant_id","TENANT_ID")) {
                assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set(input,2).eq("id",1).execute());
                assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).value("id",2).value(input,2).execute());
                assertEquals(1,value("tenant_id"));
            }
        }
    }
    @Test void primaryKeyAliasesAreExcludedByDefault() {
        DB.table.updateWrapper(TABLE).set("id",99).set("LABEL","changed").eq("ID",1).execute();
        assertEquals(1,value("id"));
    }
    @Test void optimisticLockReadsUppercaseVersionAndWritesItOnlyOnce() {
        DefaultPlugins.register(OptimisticLockPlugin.of(c->new OptimisticLockPlugin.Rule("version")));
        TableUpdate update=DB.table.updateWrapper(TABLE).set("LABEL","changed").set("VERSION",4).eq("ID",1);
        assertEquals(1,update.execute());assertEquals(5,value("version"));
        assertThrows(RuntimeException.class,update::execute);
    }
    @Test void mixedCaseSetRetainsFirstPositionAndLastNullWins() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("LABEL","first").set("UPDATED_BY",8)
                .set("label","sql:LABEL").eq("id",1);
        assertTrue(update.jdbcSql().sql.contains("SET label=LABEL,UPDATED_BY="),update.jdbcSql().sql);
        update.execute();
        assertEquals("original",DB.jdbc.selectWrapper("SELECT LABEL FROM "+TABLE+" WHERE id=1").queryStr());
        update.set("label",null).execute();
        assertEquals("original",DB.jdbc.selectWrapper("SELECT LABEL FROM "+TABLE+" WHERE id=1").queryStr());
        update.options(DbOptions.resolve(DbOperation.UPDATE,UpdateOption.INCLUDE_NULL)).execute();
        assertNull(DB.jdbc.selectWrapper("SELECT LABEL FROM "+TABLE+" WHERE id=1").queryStr());
    }
    @Test void auditOverridesAliasAndLogicDeletePreservesExplicitMarker() {
        DefaultPlugins.register(AuditFieldPlugin.of(c->new AuditFieldPlugin.Rule(Collections.emptyMap(),Collections.singletonMap("updated_by",11))));
        DB.table.updateWrapper(TABLE).set("UPDATED_BY",99).eq("id",1).execute();
        assertEquals(11,value("updated_by"));
        DefaultPlugins.clear();
        DefaultPlugins.register(LogicDeletePlugin.of(c->new LogicDeletePlugin.Rule("deleted",0,1)));
        DB.table.insertWrapper(TABLE).value("ID",2).value("DELETED",1).execute();
        assertEquals(1,DB.jdbc.selectWrapper("SELECT DELETED FROM "+TABLE+" WHERE id=2").queryLong());
    }
    @Test void batchUsesUppercaseRulesWithoutDuplicateColumns() {
        tenant("TENANT_ID");
        DefaultPlugins.register(AuditFieldPlugin.of(c->new AuditFieldPlugin.Rule(Collections.emptyMap(),Collections.singletonMap("UPDATED_BY",11))));
        DB.table.updateWrapper(TABLE).batch(Collections.singletonList(new JSONMap().set("ID",1).set("LABEL","batch")));
        assertEquals(1,value("tenant_id"));assertEquals(11,value("updated_by"));
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).batch(Collections.singletonList(
                new JSONMap().set("ID",1).set("TENANT_ID",2).set("LABEL","bad"))));
        assertEquals(1,value("tenant_id"));
    }
    @Test void pojoExplicitNullCannotHideBehindBeanColumnCase() {
        tenant("tenant_id");
        assertThrows(RuntimeException.class,()->DB.pojo.updateWrapper(Row.class).set(new Row()).set("tenant_id",null).eq("id",1).execute());
        assertEquals(1,value("tenant_id"));
    }
    static final class ForceField implements DbOption, UpdateFieldPoint {
        final String column; final int value;
        ForceField(String column,int value) {this.column=column;this.value=value;}
        public String key() {return column;}
        public FieldContribution contributeUpdateFields(FieldContext context) {
            return new FieldContribution(Collections.singletonList(new FieldValue(column,value,true)));
        }
    }
    @Test void conflictingPluginAliasesAreRejectedBeforeSql() {
        DefaultPlugins.register(DbOptionPlugin.of(new ForceField("updated_by",8),new ForceField("UPDATED_BY",9)));
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("LABEL","bad").eq("id",1).execute());
        assertEquals(7,value("updated_by"));
    }
    @Test void insertAliasesRespectLastValueAndExplicitNull() {
        DB.table.insertWrapper(TABLE).value("ID",2).value("LABEL","old").value("label","last").execute();
        assertEquals("last",DB.jdbc.selectWrapper("SELECT LABEL FROM "+TABLE+" WHERE ID=2").queryStr());
        DefaultPlugins.register(LogicDeletePlugin.of(c->new LogicDeletePlugin.Rule("deleted",0,1)));
        com.dlz.db.wrapper.TableInsert insert=DB.table.insertWrapper(TABLE).value("ID",3).value("DELETED",1).value("deleted",null);
                insert.options(DbOptions.resolve(DbOperation.INSERT,InsertOption.INCLUDE_NULL));
        insert.execute();
        assertNull(DB.jdbc.selectWrapper("SELECT DELETED FROM "+TABLE+" WHERE ID=3").queryOne().get("DELETED"));
    }
}
