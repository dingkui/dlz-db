package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.interceptor.*;
import com.dlz.db.option.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** 全局、调用点、Wrapper 的空值选项必须在同一阶段生效。 */
class NullOptionConsistencyTest extends BaseDBTest {
    static final String TABLE="null_option_consistency";
    private List<DbOptionPlugin> plugins;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label;
        public String note="note";
        public Row(long id) {this.id=id;}
    }
    @BeforeEach void prepare() {
        plugins=new ArrayList<>(DefaultPlugins.snapshot()); DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT DEFAULT 'default',note TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
    }
    @AfterEach void restore() { DefaultPlugins.clear(); plugins.forEach(DefaultPlugins::register); }
    JSONMap row(long id) {return new JSONMap().set("id",id).set("label",null).set("note","note");}
    String label(long id) { Object value=DB.jdbc.one("SELECT label FROM "+TABLE+" WHERE id=?",id).get("label"); return value == null ? null : value.toString(); }
    void global(DbOption option) { DefaultPlugins.register(() ->Collections.singletonList(option)); }
    @Test void globalInsertNullWorksForTableAndPojo() {
        global(InsertOption.INCLUDE_NULL);
        DB.table.insert(TABLE,row(1)); DB.pojo.insert(new Row(2));
        assertNull(label(1)); assertNull(label(2));
    }
    @Test void globalUpdateNullWorksForTableAndPojo() {
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'old','note'),(2,'old','note')");
        global(UpdateOption.INCLUDE_NULL);
        DB.table.updateById(TABLE,row(1)); DB.pojo.updateById(new Row(2));
        assertNull(label(1)); assertNull(label(2));
    }
    @Test void insertCanChangeOptionAfterValueAndPreview() {
        TableInsert insert=DB.table.insertWrapper(TABLE);
        insert.value(row(1)); insert.jdbcSql();
        insert.options(DbOptions.resolve(DbOperation.INSERT,InsertOption.INCLUDE_NULL));
        insert.execute(); assertNull(label(1));
    }
    @Test void updateCanChangeOptionAfterValuesAndPreview() {
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'old','note')");
        TableUpdate update=DB.table.updateWrapper(TABLE).set(row(1)).eq("id",1);
        update.jdbcSql(); update.options(DbOptions.resolve(DbOperation.UPDATE,UpdateOption.INCLUDE_NULL));
        update.execute(); assertNull(label(1));
    }
    @Test void userIgnoreNullOverridesGlobalInclude() {
        global(InsertOption.INCLUDE_NULL);
        DB.table.insert(TABLE,row(1),InsertOption.IGNORE_NULL);
        assertEquals("default",label(1));
    }
    @Test void customIgnoreAppliesToEveryUpdateValue() {
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'old','note')");
        TableUpdate update=DB.table.updateWrapper(TABLE).set(row(1)).set("label",null).eq("id",1);
        update.options(DbOptions.resolve(DbOperation.UPDATE,UpdateOption.INCLUDE_NULL));
        update.ignore((name,value)->"id".equals(name)||value==null).execute();
        assertEquals("old",label(1));
        update.ignore((name,value)->"id".equals(name)).execute();
        assertNull(label(1));
        TableInsert insert=DB.table.insertWrapper(TABLE).value(row(2)).ignore((name,value)->value==null);
        insert.options(DbOptions.resolve(DbOperation.INSERT,InsertOption.INCLUDE_NULL));
        insert.execute(); assertEquals("default",label(2));
    }
    @Test void mapUpdateDoesNotRequireAPrimaryKey() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS null_option_no_pk(label TEXT,note TEXT)");
        DB.jdbc.execute("DELETE FROM null_option_no_pk");
        DB.jdbc.execute("INSERT INTO null_option_no_pk VALUES('old','note')");
        DB.table.updateWrapper("null_option_no_pk").set(new JSONMap().set("label","new")).eq("note","note").execute();
        assertEquals("new",DB.jdbc.selectWrapper("SELECT label FROM null_option_no_pk").queryStr());
    }
    @TableName("null_option_entity_no_pk") public static class NoConstraintRow {
        @TableId(type=IdType.INPUT) public Long id=999L;
        public String label="new";
    }
    @Test void entityIdIsExcludedEvenWithoutDatabaseConstraint() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS null_option_entity_no_pk(id INTEGER,label TEXT)");
        DB.jdbc.execute("DELETE FROM null_option_entity_no_pk");
        DB.jdbc.execute("INSERT INTO null_option_entity_no_pk VALUES(1,'old'),(2,'old')");
        DB.pojo.updateWrapper(NoConstraintRow.class).set(new NoConstraintRow()).eq("label","old").execute();
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM null_option_entity_no_pk WHERE id IN (1,2) AND label='new'").queryLong());
    }
    @Test void oneBuildConsultsDefaultsOnce() {
        AtomicInteger calls=new AtomicInteger();
        DefaultPlugins.register(() -> {
            calls.incrementAndGet(); return Collections.singletonList(InsertOption.INCLUDE_NULL);
        });
        DB.pojo.insert(new Row(1));
        assertEquals(1,calls.get()); assertNull(label(1));
    }
}
