package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** 重点验证补值不会掩盖原始输入或恢复被最后一次空值赋值取消的字段。 */
class FieldContributionPipelineTest extends BaseDBTest {
    static final String TABLE = "field_contribution_case";
    @TableName(TABLE) static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label, note;
        Row(long id) { this.id=id; this.label="changed"; }
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,label TEXT,note TEXT,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,'old','old-note',0),(2,'old','old-note',0)");
    }
    static class Fill implements DbOption, InsertFieldPoint, UpdateFieldPoint {
        final String key;
        final String field;
        final Object value;
        final boolean replace;
        final List<FieldContext> seen = new ArrayList<>();
        Fill(String key,String field,Object value,boolean replace) {
            this.key=key;this.field=field;this.value=value;this.replace=replace;
        }
        public String key() { return key; }
        public FieldContribution contributeInsertFields(FieldContext context) { return contributeUpdateFields(context); }
        public FieldContribution contributeUpdateFields(FieldContext context) {
            seen.add(context);
            return new FieldContribution(Collections.singletonList(new FieldValue(field,value,replace)));
        }
    }
    String note(long id) { return (String) DB.jdbc.one("SELECT note FROM " + TABLE + " WHERE id=?",id).get("note"); }
    TableUpdate update(DbOption... options) {
        return DB.table.updateWrapper(TABLE).set("label","changed").eq("id",1)
                .options(DbOptions.resolve(DbOperation.UPDATE,options));
    }
    @Test void absentFieldIsFilledAndPreviewDoesNotAccumulateChanges() {
        Fill fill=new Fill("fill","note","filled",false);
        TableUpdate update=update(fill);
        update.jdbcSql();update.jdbcSql();update.execute();
        assertEquals("filled",note(1));
        assertEquals(3,fill.seen.size());
        for (FieldContext context:fill.seen) assertFalse(context.getInputValues().containsKey("note"));
    }
    @Test void explicitFinalNullDoesNotRestoreThePreviousSetOrDefault() {
        Fill fill=new Fill("fill","note","filled",false);
        update(fill).set("note","earlier").set(Collections.singletonMap("note",null)).execute();
        assertEquals("old-note",note(1));
        assertTrue(fill.seen.get(0).getInputValues().containsKey("note"));
        assertNull(fill.seen.get(0).getInputValues().get("note"));
        assertEquals(FieldSource.EXPLICIT,fill.seen.get(0).getInputSources().get("note"));
        update(fill,UpdateOption.INCLUDE_NULL).set("note",null).execute();
        assertNull(note(1));
    }
    @Test void explicitNullOnInsertKeepsDatabaseDefaultBehavior() {
        Fill fill=new Fill("fill","note","filled",false);
        TableInsert insert=DB.table.insertWrapper(TABLE).value("id",3).value("note",null);
        insert.options(DbOptions.resolve(DbOperation.INSERT,fill));
        insert.execute();
        assertNull(note(3));
    }
    @Test void serverReplacementKeepsOriginalIntentVisibleToFollowingPoints() {
        Fill replace=new Fill("replace","note","server",true);
        Fill observe=new Fill("observe","label","unused",false) { public int order() { return 10; } };
        update(replace,observe).set("note","client").execute();
        FieldContext context=observe.seen.get(0);
        assertEquals("client",context.getInputValues().get("note"));
        assertEquals("server",context.getWriteValues().get("note"));
        assertEquals(FieldSource.OPTION,context.getWriteSources().get("note"));
        assertThrows(UnsupportedOperationException.class,()->context.getInputValues().put("note","changed"));
        assertThrows(UnsupportedOperationException.class,()->context.getWriteValues().clear());
        assertEquals("server",note(1));
    }
    @Test void conflictingServerReplacementsFailBeforeSql() {
        assertThrows(RuntimeException.class,()->update(new Fill("one","note","a",true),
                new Fill("two","note","b",true)).execute());
        assertEquals("old-note",note(1));
    }
    @Test void explicitIgnoreAlsoFiltersPluginContributions() {
        update(new Fill("fill","note","server",true)).ignore((name,value)->"note".equals(name)).execute();
        assertEquals("old-note",note(1));
    }
    @Test void noBusinessFieldsCannotBecomeAnOptionOnlyUpdate() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("note",null).eq("id",1)
                .options(DbOptions.resolve(DbOperation.UPDATE,new Fill("fill","label","server",true)));
        assertThrows(RuntimeException.class,update::execute);
        assertEquals("old-note",note(1));
    }
    @Test void pojoNullAndExplicitNullKeepDifferentSources() {
        Fill fill=new Fill("fill","note","filled",false);
        Row row=new Row(1);
        PojoUpdate<Row> update=DB.pojo.updateWrapper(Row.class).set(row).eq("id",1);
        update.options(DbOptions.resolve(DbOperation.UPDATE,fill));
        update.execute();
        assertEquals("filled",note(1));
        assertNull(row.note);
        assertEquals(FieldSource.BEAN,fill.seen.get(0).getInputSources().get("note"));
        update.set("note","earlier").set("note",null).execute();
        assertEquals("filled",note(1));
        assertEquals(FieldSource.EXPLICIT,fill.seen.get(1).getInputSources().get("note"));
    }
    @Test void logicalDeleteReceivesDeleteIntentAndUpdateSqlOperation() {
        Fill fill=new Fill("fill","note","deleted-note",true);
        DB.table.deleteWrapper(TABLE).eq("id",1)
                .options(DbOptions.resolve(DbOperation.DELETE,new LogicDeleteOption("deleted"),fill)).execute();
        FieldContext context=fill.seen.get(0);
        assertEquals(DbOperation.DELETE,context.getOperation());
        assertEquals(DbOperation.UPDATE,context.getSqlOperation());
        assertEquals(FieldSource.INTERNAL,context.getInputSources().get("deleted"));
        assertEquals("deleted-note",note(1));
    }
    @Test void tableBatchUpdatesFillWithoutMutatingInput() {
        Fill fill=new Fill("fill","note","batch",false);
        JSONMap one=new JSONMap().set("id",1).set("label","changed");
        TableUpdate update=DB.table.updateWrapper(TABLE).options(DbOptions.resolve(DbOperation.UPDATE,fill));
        update.batch(Arrays.asList(one,new JSONMap().set("id",2).set("label","changed")),1).throwIfFailed();
        assertEquals("batch",note(1));assertEquals("batch",note(2));
        assertFalse(one.containsKey("note"));
        assertTrue(fill.seen.stream().allMatch(FieldContext::isBatch));
    }
    @Test void pojoBatchUpdatesShareBusinessValuesAcrossChunks() {
        AtomicInteger reads=new AtomicInteger();
        Fill fill=new Fill("fill","note",null,false) {
            @Override public FieldContribution contributeUpdateFields(FieldContext context) {
                return new FieldContribution(Collections.singletonList(
                        new FieldValue("note","value-"+context.once(this,reads::incrementAndGet))));
            }
        };
        Row row=new Row(1);
        PojoUpdate<Row> update=DB.pojo.updateWrapper(Row.class);
        update.options(DbOptions.resolve(DbOperation.UPDATE,fill));
        update.batch(Arrays.asList(row,new Row(2)),1).throwIfFailed();
        assertEquals(1,reads.get());assertEquals("value-1",note(1));assertEquals("value-1",note(2));
        assertNull(row.note);
    }
    @Test void batchSqlExpressionContributionIsRejectedRatherThanStoredAsText() {
        Fill fill=new Fill("fill","note","sql:upper(note)",true);
        TableUpdate update=DB.table.updateWrapper(TABLE).options(DbOptions.resolve(DbOperation.UPDATE,fill));
        assertThrows(RuntimeException.class,()->update.batch(Collections.singletonList(
                new JSONMap().set("id",1).set("label","changed"))));
        assertEquals("old-note",note(1));
    }
    @Test void invalidContributionInLaterChunkPreventsAllWrites() {
        Fill fill=new Fill("fill","note",null,false) {
            @Override public FieldContribution contributeUpdateFields(FieldContext context) {
                return new FieldContribution(Collections.singletonList(new FieldValue(
                        ((Number)context.getInputValues().get("id")).intValue()==2?"missing_column":"note","changed")));
            }
        };
        TableUpdate update=DB.table.updateWrapper(TABLE).options(DbOptions.resolve(DbOperation.UPDATE,fill));
        assertThrows(RuntimeException.class,()->update.batch(Arrays.asList(
                new JSONMap().set("id",1).set("label","changed"),
                new JSONMap().set("id",2).set("label","changed")),1));
        assertEquals("old-note",note(1));
        assertEquals("old-note",note(2));
    }
}
