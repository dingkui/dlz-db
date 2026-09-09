package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.IdType;
import com.dlz.db.core.anno.TableId;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.interceptor.DbPlugin;
import com.dlz.db.plugin.DbOptionPlugin;
import com.dlz.db.option.*;
import com.dlz.db.wrapper.PojoUpdate;
import com.dlz.db.wrapper.TableInsert;
import com.dlz.db.wrapper.TableUpdate;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 所有赋值入口只保留最终值，过滤后不回退到旧值。 */
class UpdateSetOrderTest extends BaseDBTest {
    private static final String TABLE = "update_set_final_value";
    private List<DbOptionPlugin> plugins;

    @TableName(TABLE)
    public static class Row {
        @TableId(type = IdType.INPUT)
        public Long id;
        public String label;
        public String memo = "bean memo";

        public Row(long id, String label) {
            this.id = id;
            this.label = label;
        }

        public String getLabel() {
            return label;
        }
    }

    @BeforeEach
    void prepare() {
        plugins = new ArrayList<>(DefaultPlugins.snapshot());
        DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,label TEXT DEFAULT 'default',memo TEXT)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,'old','old'),(2,'old','old')");
    }

    @AfterEach
    void restore() {
        DefaultPlugins.clear();
        plugins.forEach(DefaultPlugins::register);
    }

    private JSONMap values(String label) {
        return new JSONMap().set("label", label);
    }

    private Object label(long id) {
        JSONMap row = DB.jdbc.one("SELECT label FROM " + TABLE + " WHERE id=?", id);
        assertNotNull(row, "目标记录应当仍然存在");
        return row.get("label");
    }

    private void setLabel(TableUpdate update, String form, String value) {
        switch (form) {
            case "direct": update.set("label", value); break;
            case "map": update.set(values(value)); break;
            case "lambda": update.set(Row::getLabel, value); break;
            default: throw new IllegalArgumentException(form);
        }
    }

    @Test
    void laterMapOverridesEarlierDirectSet() {
        DB.table.updateWrapper(TABLE).set("label", "first").set(values("second")).eq("id", 1).execute();
        assertEquals("second", label(1));
    }

    @Test
    void laterDirectSetOverridesEarlierMap() {
        DB.table.updateWrapper(TABLE).set(values("first")).set("label", "second").eq("id", 1).execute();
        assertEquals("second", label(1));
    }

    @Test
    void alternatingSetCallsKeepLatestValue() {
        TableUpdate update = DB.table.updateWrapper(TABLE).set("label", "one").set(values("two")).eq("id", 1);
        update.jdbcSql();
        update.set("label", "three").execute();
        assertEquals("three", label(1));
        update.set(values("four")).execute();
        assertEquals("four", label(1));
    }

    @ParameterizedTest
    @CsvSource({"direct,direct", "direct,map", "direct,lambda",
            "map,direct", "map,map", "map,lambda",
            "lambda,direct", "lambda,map", "lambda,lambda"})
    void lastNullUsesCurrentOptionForEverySetCombination(String first, String last) {
        TableUpdate update = DB.table.updateWrapper(TABLE).set("memo", "changed").eq("id", 1);
        setLabel(update, first, "discarded");
        setLabel(update, last, null);
        update.jdbcSql();
        update.execute();
        assertEquals("old", label(1));
        assertEquals("changed", DB.jdbc.one("SELECT memo FROM " + TABLE + " WHERE id=1").get("memo"));

        update.options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.INCLUDE_NULL)).execute();
        assertNull(label(1));
        DB.jdbc.execute("UPDATE " + TABLE + " SET label='restored' WHERE id=1");
        update.options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.IGNORE_NULL)).execute();
        assertEquals("restored", label(1));
    }

    @ParameterizedTest
    @ValueSource(strings = {"direct", "map", "lambda"})
    void ignoredFinalValueNeverRestoresEarlierValue(String form) {
        TableUpdate update = DB.table.updateWrapper(TABLE).set("memo", "changed")
                .set("label", "earlier").set(values("middle")).eq("id", 1);
        setLabel(update, form, "ignored");
        update.ignore((name, value) -> "ignored".equals(value)).execute();
        assertEquals("old", label(1));
        update.ignore((name, value) -> false).execute();
        assertEquals("ignored", label(1));
    }

    @Test
    void globalNullOptionAlsoAppliesToDirectSet() {
        DefaultPlugins.register(() -> Collections.singletonList(UpdateOption.INCLUDE_NULL));
        DB.table.updateWrapper(TABLE).set("label", null).eq("id", 1).execute();
        assertNull(label(1));
    }

    @Test
    void directNullCanBeOverriddenByLaterMap() {
        DB.table.updateWrapper(TABLE).set("label", null).set(values("mapped")).eq("id", 1).execute();
        assertEquals("mapped", label(1));
    }

    @Test
    void allIgnoredFieldsStillRejectEmptyUpdate() {
        TableUpdate update = DB.table.updateWrapper(TABLE).set("label", "discarded").set(values(null)).eq("id", 1);
        RuntimeException error = assertThrows(RuntimeException.class, update::execute);
        assertTrue(error.getMessage().contains("更新字段信息未设置"));
        assertEquals("old", label(1));
        update.options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.INCLUDE_NULL)).execute();
        assertNull(label(1));
    }

    @Test
    void pojoExplicitNullMasksBeanAndUsesCurrentOption() {
        PojoUpdate<Row> update = DB.pojo.updateWrapper(Row.class).set("label", null)
                .set(new Row(1, "bean")).eq("id", 1);
        update.jdbcSql();
        update.set(new Row(1, "changed")).execute();
        assertEquals("old", label(1));
        update.options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.INCLUDE_NULL));
        update.execute();
        assertNull(label(1));

        DB.pojo.updateWrapper(Row.class).set(new Row(2, "bean"))
                .set("label", "direct").eq("id", 2).execute();
        assertEquals("direct", label(2));
    }

    @Test
    void primaryKeyProtectionAlsoUsesOneRule() {
        DB.table.updateWrapper(TABLE).set("id", 10).set("label", "direct").eq("id", 1).execute();
        DB.table.updateWrapper(TABLE).set(new JSONMap().set("id", 20).set("label", "mapped")).eq("id", 2).execute();
        assertEquals("direct", label(1));
        assertEquals("mapped", label(2));

        DB.table.updateWrapper(TABLE).set("id", 10).ignore((name, value) -> value == null).eq("id", 1).execute();
        assertEquals("direct", label(10));
    }

    @ParameterizedTest
    @ValueSource(strings = {"direct", "map", "lambda"})
    void insertFinalNullIsOmittedOrBoundWithoutRestoringOldValue(String form) {
        TableInsert insert = DB.table.insertWrapper(TABLE).value("id", 3).value("label", "discarded");
        switch (form) {
            case "direct": insert.value("label", null); break;
            case "map": insert.value(values(null)); break;
            case "lambda": insert.value(Row::getLabel, null); break;
            default: throw new IllegalArgumentException(form);
        }
        insert.jdbcSql();
        insert.execute();
        assertEquals("default", label(3));

        insert.value("id", 4).options(DbOptions.resolve(DbOperation.INSERT, InsertOption.INCLUDE_NULL));
        insert.execute();
        assertNull(label(4));
    }

    @Test
    void tableSqlKeepsInputOrderWhenValuesAreOverwritten() {
        java.util.Map<String,Object> values = new java.util.LinkedHashMap<>();
        values.put("label","first");
        values.put("memo","changed");
        TableUpdate update = DB.table.updateWrapper(TABLE).set(values).set("label","final").eq("id",1);
        com.dlz.db.internal.items.JdbcItem first = update.jdbcSql();
        assertTrue(first.sql.indexOf("label=") < first.sql.indexOf("memo="), first.sql);
        com.dlz.db.internal.items.JdbcItem second = update.jdbcSql();
        assertEquals(first.sql,second.sql);
        assertArrayEquals(first.paras,second.paras);
        assertEquals(1,update.execute());
        assertEquals("final",label(1));
    }

    @Test
    void pojoExplicitSetOrderSurvivesPreviewAndRestore() {
        PojoUpdate<Row> update = DB.pojo.updateWrapper(Row.class)
                .set("label","first").set("memo","changed").set("label","changed").eq("id",1);
        com.dlz.db.internal.items.JdbcItem first = update.jdbcSql();
        assertTrue(first.sql.indexOf("label=") < first.sql.indexOf("memo="), first.sql);
        com.dlz.db.internal.items.JdbcItem second = update.jdbcSql();
        assertEquals(first.sql,second.sql);
        assertArrayEquals(first.paras,second.paras);
        assertEquals(1,update.execute());
        assertEquals("changed",label(1));
    }

    @Test
    void sqlExpressionKeepsItsRequestedAssignmentPosition() {
        TableUpdate update = DB.table.updateWrapper(TABLE)
                .set("label","sql:memo").set("memo","changed").eq("id",1);
        com.dlz.db.internal.items.JdbcItem sql = update.jdbcSql();
        assertTrue(sql.sql.indexOf("label=memo") >= 0,sql.sql);
        assertTrue(sql.sql.indexOf("label=memo") < sql.sql.indexOf("memo=?"),sql.sql);
        assertEquals(1,update.execute());
        assertEquals("old",label(1));
    }
}
