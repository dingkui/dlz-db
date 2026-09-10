package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.mapper.name.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.WriteValidationPoint;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.*;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 同字段的内部身份唯一，执行名称独立保留。 */
class ColumnIdentityContractTest extends BaseDBTest {
    static final String TABLE="column_identity_contract";
    List<DbOptionPlugin> saved; INameConverter names;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id=1L;
        public String label="bean";
        public String getLabel() {return label;}
    }
    @TableName(TABLE) public static class ExplicitRow {
        @TableId(type=IdType.INPUT) public Long id=1L;
        @TableField("`LaBeL`") public String label="annotated";
        public String getLabel() {return label;}
    }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();names=DbConvertUtil.defaultNameConvert;
        DbConvertUtil.defaultNameConvert=new NameConvertCamel();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(ID INTEGER PRIMARY KEY,tenant_id INTEGER,VERSION INTEGER,UPDATED_BY INTEGER,DELETED INTEGER,LaBeL TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,1,4,7,0,'old')");
    }
    @AfterEach void restore() {DbConvertUtil.defaultNameConvert=names;DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    long number(String column) {return DB.jdbc.selectWrapper("SELECT "+column+" FROM "+TABLE+" WHERE id=1").queryLong();}
    @Test void metadataHasOneNormalizedKeyAndRetainsActualNames() {
        assertEquals(new HashSet<>(Arrays.asList("id","tenant_id","version","updated_by","deleted","label")),PojoCache.getTableColumnsInfo(TABLE).keySet());
        for(String column:Arrays.asList("LABEL","label","`LaBeL`","\"LABEL\"")) {
            assertTrue(PojoCache.isColumnExists(TABLE,column));
            assertNotNull(PojoCache.getTableColumnType(TABLE,column));
            assertEquals("LaBeL",PojoCache.getTableInfo(TABLE).getColumnByDbName(column).getDbName());
        }
    }
    @Test void lastSpellingAndValueWinWithoutMovingTheSetPosition() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("TENANT_ID",1).set("LABEL","new").set("`tenant_id`",2).eq("\"ID\"",1);
        assertTrue(update.jdbcSql().sql.contains("SET `tenant_id`=?,LABEL=? WHERE \"ID\" ="),update.jdbcSql().sql);
        assertEquals(1,update.execute());assertEquals(2,number("tenant_id"));
        update.set("\"tenant_id\"",null).execute();assertEquals(2,number("tenant_id"));
        update.options(DbOptions.resolve(DbOperation.UPDATE,UpdateOption.INCLUDE_NULL)).execute();
        assertNull(DB.jdbc.selectWrapper("SELECT tenant_id FROM "+TABLE+" WHERE ID=1").queryOne().get("tenant_id"));
    }
    @Test void everyQuotedAliasIsSubjectToTenantValidationAndPrimaryKeyExclusion() {
        DefaultPlugins.register(TenantPlugin.of(c->new TenantPlugin.Rule("\"tenant_id\"",1)));
        for(String column:Arrays.asList("tenant_id","TENANT_ID","`tenant_id`","\"TENANT_ID\"")) {
            assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set(column,2).eq("ID",1).execute());
            assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).value("id",2).value(column,2).execute());
        }
        DefaultPlugins.clear();
        DB.table.updateWrapper(TABLE).set("`id`",99).set("LABEL","safe").eq("id",1).execute();
        assertEquals(1,number("ID"));assertEquals(1,number("tenant_id"));
    }
    @Test void quotedVersionAndLogicDeleteConditionsShareTheSameIdentity() {
        DefaultPlugins.register(OptimisticLockPlugin.of(c->new OptimisticLockPlugin.Rule("\"VERSION\"")));
        TableUpdate update=DB.table.updateWrapper(TABLE).set("LaBeL","changed").set("`version`",4).eq("`id`",1);
        assertEquals(1,update.execute());assertEquals(5,number("VERSION"));
        assertThrows(RuntimeException.class,update::execute);
        DefaultPlugins.clear();DefaultPlugins.register(LogicDeletePlugin.of(c->new LogicDeletePlugin.Rule("\"DELETED\"",0,1)));
        DB.jdbc.execute("UPDATE "+TABLE+" SET DELETED=1 WHERE ID=1");
        assertEquals(1,DB.table.selectWrapper(TABLE).eq("`deleted`",1).count());
    }
    @Test void defaultPojoAndLambdaUseMetadataButExplicitAnnotationsKeepTheirSpelling() {
        assertTrue(DB.pojo.updateWrapper(Row.class).set(new Row()).jdbcSql().sql.contains("SET LaBeL="));
        assertTrue(DB.pojo.updateWrapper(Row.class).set(Row::getLabel,"lambda").eq("id",1).jdbcSql().sql.contains("SET LaBeL="));
        assertTrue(DB.pojo.updateWrapper(ExplicitRow.class).set(new ExplicitRow()).jdbcSql().sql.contains("SET `LaBeL`="));
        assertTrue(DB.pojo.updateWrapper(ExplicitRow.class).set(ExplicitRow::getLabel,"lambda").eq("id",1).jdbcSql().sql.contains("SET `LaBeL`="));
        DB.pojo.updateWrapper(Row.class).set(new Row()).eq("id",1).execute();
        assertEquals("bean",DB.jdbc.selectWrapper("SELECT LaBeL FROM "+TABLE).queryStr());
    }
    @Test void lambdaSelectAndSortUseMetadataWhileExplicitNamesRemainUnchanged() {
        String sql=DB.pojo.selectWrapper(Row.class).select(Row::getLabel).eq(Row::getLabel,"old")
                .sort(com.dlz.db.model.Order.asc(Row::getLabel)).jdbcSql().sql;
        assertTrue(sql.contains("SELECT LaBeL FROM"),sql);
        assertTrue(sql.contains("WHERE LaBeL ="),sql);
        assertTrue(sql.contains("ORDER BY LaBeL ASC"),sql);
        String explicit=DB.pojo.selectWrapper(ExplicitRow.class).select(ExplicitRow::getLabel)
                .sort(com.dlz.db.model.Order.desc(ExplicitRow::getLabel)).jdbcSql().sql;
        assertTrue(explicit.contains("SELECT `LaBeL` FROM"),explicit);
        assertTrue(explicit.contains("ORDER BY `LaBeL` DESC"),explicit);
        assertEquals("old",DB.pojo.selectWrapper(Row.class).select(Row::getLabel)
                .sort(com.dlz.db.model.Order.asc(Row::getLabel)).queryStr());
        String manual=DB.table.selectWrapper(TABLE).select("\"LABEL\"")
                .sort(com.dlz.db.model.Order.asc("LABEL")).jdbcSql().sql;
        assertTrue(manual.contains("SELECT \"LABEL\" FROM"),manual);
        assertTrue(manual.contains("ORDER BY LABEL ASC"),manual);
    }
    @Test void lambdaOrderRetainsItsMappingAfterSerializationAndExplicitOverride() throws Exception {
        com.dlz.db.model.Order order=com.dlz.db.model.Order.asc(Row::getLabel);
        java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream();
        try(java.io.ObjectOutputStream output=new java.io.ObjectOutputStream(bytes)) {output.writeObject(order);}
        try(java.io.ObjectInputStream input=new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            order=(com.dlz.db.model.Order)input.readObject();
        }
        com.dlz.db.model.Sort<?> sort=new com.dlz.db.model.Sort<>(order);
        assertEquals(" ORDER BY LaBeL ASC",sort.getSortSql(TABLE));
        assertEquals(" ORDER BY label ASC",sort.getSortSql());
        order.setColumn("\"LABEL\"");
        assertEquals(" ORDER BY \"LABEL\" ASC",sort.getSortSql(TABLE));
    }
    @Test void nativeNameConversionDoesNotSilentlyDropUppercaseInput() {
        DbConvertUtil.defaultNameConvert=new NameConvertNative();
        DB.table.updateWrapper(TABLE).set("LABEL","new").set("UPDATED_BY",8).eq("id",1).execute();
        assertEquals("new",DB.table.selectWrapper(TABLE).select("\"LaBeL\"").like("LABEL","ne").queryStr());
    }
    @Test void ignoreUsesNormalizedNamesForInputButKeepsSqlSpelling() {
        long id=2;
        for(String column:Arrays.asList("UPDATED_BY","`updated_by`","\"Updated_By\"")) {
            TableUpdate update=DB.table.updateWrapper(TABLE).set("`LaBeL`","kept").set(column,99)
                    .ignore((name,value)->"updated_by".equals(name)).eq("ID",1);
            assertTrue(update.jdbcSql().sql.contains("SET `LaBeL`=?"));
            update.execute();assertEquals(7,number("UPDATED_BY"));
            DB.table.insertWrapper(TABLE).value("ID",id).value("LaBeL","inserted").value(column,99)
                    .ignore((name,value)->"updated_by".equals(name)).execute();
            assertNull(DB.jdbc.one("SELECT UPDATED_BY AS v FROM "+TABLE+" WHERE ID=?",id++).get("v"));
        }
    }
    static class NamedFill implements DbOption,com.dlz.db.option.point.InsertFieldPoint,com.dlz.db.option.point.UpdateFieldPoint {
        final String column;
        NamedFill(String column) {this.column=column;}
        public FieldContribution contributeInsertFields(FieldContext context) {return contributeUpdateFields(context);}
        public FieldContribution contributeUpdateFields(FieldContext context) {
            return new FieldContribution(Collections.singletonList(new FieldValue(column,99,true)));
        }
    }
    @Test void ignoreUsesNormalizedNamesForPluginContributions() {
        long id=2;
        for(String column:Arrays.asList("UPDATED_BY","`updated_by`","\"Updated_By\"")) {
            NamedFill fill=new NamedFill(column);
            DB.table.updateWrapper(TABLE).set("LaBeL","kept").eq("ID",1)
                    .ignore((name,value)->"updated_by".equals(name))
                    .options(DbOptions.resolve(DbOperation.UPDATE,fill)).execute();
            assertEquals(7,number("UPDATED_BY"));
            TableInsert insert=DB.table.insertWrapper(TABLE).value("ID",id).value("LaBeL","inserted")
                    .ignore((name,value)->"updated_by".equals(name));
            insert.options(DbOptions.resolve(DbOperation.INSERT,fill));insert.execute();
            assertNull(DB.jdbc.one("SELECT UPDATED_BY AS v FROM "+TABLE+" WHERE ID=?",id++).get("v"));
        }
    }
    static class Capture implements DbOption,WriteValidationPoint {
        FieldContext context;
        public void validateWrite(FieldContext context) {this.context=context;}
    }
    @Test void pluginSnapshotsExposeOnlyNormalizedKeys() {
        Capture capture=new Capture();
        DB.table.updateWrapper(TABLE).set("\"LaBeL\"","captured").eq("ID",1)
                .options(DbOptions.resolve(DbOperation.UPDATE,capture)).execute();
        assertEquals(Collections.singleton("label"),capture.context.getInputValues().keySet());
        assertEquals(Collections.singleton("label"),capture.context.getWriteValues().keySet());
        assertEquals(FieldSource.EXPLICIT,capture.context.getInputSources().get("label"));
    }
    @Test void batchQuotedAliasesUseTheSameValidationAndAuditRules() {
        DefaultPlugins.register(TenantPlugin.of(c->new TenantPlugin.Rule("\"tenant_id\"",1)));
        DefaultPlugins.register(AuditFieldPlugin.of(c->new AuditFieldPlugin.Rule(Collections.emptyMap(),Collections.singletonMap("`UPDATED_BY`",11))));
        DB.table.updateWrapper(TABLE).batch(Collections.singletonList(new JSONMap().set("`id`",1).set("\"LaBeL\"","batch")));
        assertEquals(1,number("tenant_id"));assertEquals(11,number("updated_by"));
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).batch(Collections.singletonList(
                new JSONMap().set("ID",1).set("`tenant_id`",2).set("LABEL","bad"))));
        assertEquals(1,number("tenant_id"));
    }
}