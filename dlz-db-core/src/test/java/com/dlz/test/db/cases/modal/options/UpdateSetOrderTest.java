package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.IdType;
import com.dlz.db.core.anno.TableId;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.interceptor.DbPlugin;
import com.dlz.db.interceptor.SqlBuildInterceptor;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;
import com.dlz.db.option.UpdateOption;
import com.dlz.db.wrapper.PojoUpdate;
import com.dlz.db.wrapper.TableUpdate;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** 混合赋值按调用顺序覆盖；Map 过滤和 Pojo 自动字段仍遵守各自规则。 */
class UpdateSetOrderTest extends BaseDBTest {
    private static final String TABLE = "update_set_order";
    private List<SqlBuildInterceptor> plugins;

    @TableName(TABLE)
    public static class Row {
        @TableId(type = IdType.INPUT)
        public Long id;
        public String label;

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
        plugins = new ArrayList<>(DbPlugin.getInterceptors());
        DbPlugin.clearInterceptors();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,label TEXT)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,'old'),(2,'old')");
    }

    @AfterEach
    void restore() {
        DbPlugin.clearInterceptors();
        plugins.forEach(DbPlugin::registerInterceptor);
    }

    private JSONMap values(String label) {
        return new JSONMap().set("label", label);
    }

    private Object label(long id) {
        return DB.jdbc.one("SELECT label FROM " + TABLE + " WHERE id=?", id).get("label");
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

    @Test
    void laterMapNullUsesCurrentOptionAfterPreview() {
        TableUpdate update = DB.table.updateWrapper(TABLE).set("label", "fallback").set(values(null)).eq("id", 1);
        update.jdbcSql();
        update.execute();
        assertEquals("fallback", label(1));

        update.options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.INCLUDE_NULL)).execute();
        assertNull(label(1));
        update.options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.IGNORE_NULL)).execute();
        assertEquals("fallback", label(1));
    }

    @Test
    void ignoredLaterMapPreservesDirectValue() {
        TableUpdate update = DB.table.updateWrapper(TABLE).set("label", "direct").set(values("mapped")).eq("id", 1);
        update.ignore((name, value) -> true).execute();
        assertEquals("direct", label(1));
        update.ignore((name, value) -> false).execute();
        assertEquals("mapped", label(1));
    }

    @Test
    void directNullCanBeOverriddenByLaterMap() {
        DB.table.updateWrapper(TABLE).set("label", null).set(values("mapped")).eq("id", 1).execute();
        assertEquals("mapped", label(1));
    }

    @Test
    void laterDirectNullOverridesEarlierMap() {
        DB.table.updateWrapper(TABLE).set(values("mapped")).set("label", null).eq("id", 1).execute();
        assertNull(label(1));
    }

    @Test
    void lambdaAndMapFollowSameOrder() {
        TableUpdate first = DB.table.updateWrapper(TABLE).eq("id", 1);
        first.set(Row::getLabel, "lambda");
        first.set(values("mapped")).execute();
        assertEquals("mapped", label(1));

        TableUpdate second = DB.table.updateWrapper(TABLE).set(values("mapped")).eq("id", 2);
        second.set(Row::getLabel, "lambda");
        second.execute();
        assertEquals("lambda", label(2));
    }

    @Test
    void pojoDirectValuesStillOverrideBeanAfterPreview() {
        PojoUpdate<Row> update = DB.pojo.updateWrapper(Row.class).set("label", null)
                .set(new Row(1, "bean")).eq("id", 1);
        update.jdbcSql();
        update.set(new Row(1, "changed")).execute();
        assertNull(label(1));

        DB.pojo.updateWrapper(Row.class).set(new Row(2, "bean"))
                .set("label", "direct").eq("id", 2).execute();
        assertEquals("direct", label(2));
    }
}
