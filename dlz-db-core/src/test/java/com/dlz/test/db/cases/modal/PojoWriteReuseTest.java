package com.dlz.test.db.cases.modal;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.internal.condition.Condition;
import com.dlz.db.wrapper.*;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class PojoWriteReuseTest extends BaseDBTest {
    @TableName("pojo_write_reuse") public static class Entity { public Long id; public String label, memo; }
    private Entity entity(long id, String label, String memo) {
        Entity value = new Entity(); value.id = id; value.label = label; value.memo = memo; return value;
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS pojo_write_reuse(id INTEGER PRIMARY KEY,label TEXT,memo TEXT DEFAULT 'db')");
        DB.jdbc.execute("DELETE FROM pojo_write_reuse");
        DB.jdbc.execute("INSERT INTO pojo_write_reuse VALUES(1,'one','db'),(2,'two','db')");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM pojo_write_reuse"); }
    private String field(int id, String field) { return DB.jdbc.selectWrapper("SELECT " + field + " FROM pojo_write_reuse WHERE id=?", id).queryStr(); }

    @Test void replacingBeanAfterPreviewDoesNotReuseOldOrNowIgnoredFields() {
        PojoUpdate<Entity> update = DB.pojo.updateWrapper(Entity.class).set(entity(1, "before", "stale")).eq("id", 1);
        update.jdbcSql();
        update.set(entity(1, "after", null)).execute();
        assertEquals("after", field(1, "label")); assertEquals("db", field(1, "memo"));
    }
    @Test void repeatedExecutionsUseNewBeansAndConditions() {
        PojoUpdate<Entity> update = DB.pojo.updateWrapper(Entity.class).set(entity(1, "first", null)).eq("id", 1);
        update.execute();
        update.set(entity(2, "second", null)).where(Condition.where().eq("id", 2)).execute();
        assertEquals("first", field(1, "label")); assertEquals("second", field(2, "label"));
    }
    @Test void explicitValuesKeepPrecedenceOverAutomaticBeanFields() {
        PojoUpdate<Entity> update = DB.pojo.updateWrapper(Entity.class).set("label", "explicit").set(entity(1, "bean", null)).eq("id", 1);
        update.jdbcSql(); update.execute();
        assertEquals("explicit", field(1, "label"));
    }
    @Test void insertPreviewAndReuseDoNotCarryPreviousBeanValues() {
        PojoInsert<Entity> insert = new PojoInsert<>(Entity.class).value(entity(3, "old", "stale"));
        insert.jdbcSql();
        insert.value(entity(4, "new", null)).execute();
        assertEquals(0, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM pojo_write_reuse WHERE id=3").queryLong());
        assertEquals("new", field(4, "label")); assertEquals("db", field(4, "memo"));
        insert.value(entity(5, "next", null)).execute();
        assertEquals("next", field(5, "label"));
    }
    @Test void failedBuildRestoresExplicitValuesBeforeRetry() {
        PojoUpdate<Entity> update = DB.pojo.updateWrapper(Entity.class).set("memo", "explicit").set(entity(1, "new", null)).eq("id", 1);
        update.ignore((name, value) -> { throw new IllegalStateException("模拟字段构建失败"); });
        assertThrows(IllegalStateException.class, update::jdbcSql);
        update.ignore((name, value) -> "id".equals(name) || value == null).execute();
        assertEquals("new", field(1, "label")); assertEquals("explicit", field(1, "memo"));
    }
}