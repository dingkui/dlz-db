package com.dlz.test.db.cases.modal;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.internal.holder.SqlRunThreadHolder;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.model.Page;
import com.dlz.db.wrapper.*;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class PojoBeanWhereTest extends BaseDBTest {
    @TableName("pojo_bean_where") public static class Entity { public Long id; public String label; public Integer deleted; }
    private Entity bean(Long id, String label) { Entity e = new Entity(); e.id = id; e.label = label; return e; }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS pojo_bean_where(id INTEGER PRIMARY KEY,label TEXT,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM pojo_bean_where");
        DB.jdbc.execute("INSERT INTO pojo_bean_where VALUES(1,'one',0),(2,'two',0),(3,'three',0)");
    }
    @AfterEach void clean() { SqlRunThreadHolder.removeLogicDeleteSetting(); DB.jdbc.execute("DELETE FROM pojo_bean_where"); }
    private String label(int id) { return DB.jdbc.selectWrapper("SELECT label FROM pojo_bean_where WHERE id=?", id).queryStr(); }
    private int deleted(int id) { return DB.jdbc.selectWrapper("SELECT deleted FROM pojo_bean_where WHERE id=?", id).queryInt(); }

    @Test void beanWhereDoesNotReplaceUpdateValuesInEitherCallOrder() {
        assertEquals(1, DB.pojo.updateWrapper(Entity.class).set(bean(null, "changed")).where(bean(1L, "one")).ge("id", 1).execute());
        assertEquals("changed", label(1)); assertEquals("two", label(2));
        assertEquals(1, DB.pojo.updateWrapper(Entity.class).where(bean(2L, "two")).set(bean(null, "next")).ge("id", 1).execute());
        assertEquals("next", label(2)); assertEquals("three", label(3));
    }
    @Test void repeatedUpdateBuildsAndBeanChangesKeepConditionsScoped() {
        Entity filter = bean(1L, null);
        PojoUpdate<Entity> update = DB.pojo.updateWrapper(Entity.class).set("label", "changed").where(filter).ge("id", 1);
        JdbcItem first = update.jdbcSql();
        for (int i = 0; i < 5; i++) { JdbcItem next = update.jdbcSql(); assertEquals(first.sql, next.sql); assertArrayEquals(first.paras, next.paras); }
        filter.id = 2L; assertEquals(1, update.execute());
        assertEquals("one", label(1)); assertEquals("changed", label(2));
        update.where(bean(3L, null)); assertEquals(1, update.execute()); assertEquals("changed", label(3));
    }
    @Test void physicalDeletePreviewAndReuseDoNotAccumulateBeanConditions() {
        Entity filter = bean(1L, null);
        PojoDelete<Entity> delete = DB.pojo.deleteWrapper(Entity.class).where(filter).ge("id", 1);
        JdbcItem first = delete.jdbcSql();
        for (int i = 0; i < 5; i++) { JdbcItem next = delete.jdbcSql(); assertEquals(first.sql, next.sql); assertArrayEquals(first.paras, next.paras); }
        filter.id = 2L; assertEquals(1, delete.physical()); assertEquals("one", label(1)); assertNull(label(2));
        delete.where(bean(3L, null)); assertEquals(1, delete.physical()); assertEquals("one", label(1));
    }
    @Test void logicalDeleteUsesCurrentBeanAndKeepsOtherRows() {
        PojoDelete<Entity> delete = DB.pojo.deleteWrapper(Entity.class).where(bean(1L, null)).ge("id", 1);
        delete.jdbcSql(); assertEquals(1, delete.execute()); assertEquals(1, deleted(1)); assertEquals(0, deleted(2));
        delete.where(bean(2L, null)); assertEquals(1, delete.execute()); assertEquals(1, deleted(2)); assertEquals(0, deleted(3));
    }
    @Test void failedBeanBuildRestoresConditionsAndOneShotDeleteSetting() {
        PojoDelete<Entity> delete = DB.pojo.deleteWrapper(Entity.class).where(bean(1L, "one")).ge("id", 1);
        delete.queryIgnore((name, value) -> { if ("label".equals(name)) throw new IllegalStateException("模拟条件构建失败"); return value == null; });
        assertThrows(IllegalStateException.class, () -> delete.ignoreLogicDelete(true).execute());
        assertFalse(SqlRunThreadHolder.isIgnoreLogicDelete());
        delete.queryIgnore((name, value) -> value == null).where(bean(2L, "two"));
        assertEquals(1, delete.execute()); assertEquals(0, deleted(1)); assertEquals(1, deleted(2));
    }
    @Test void queryCountAndPagingKeepBeanConditionsScoped() {
        Entity filter = bean(1L, null);
        PojoQuery<Entity> query = DB.pojo.selectWrapper(Entity.class).where(filter).ge("id", 1).page(Page.build(1, 1));
        JdbcItem first = query.jdbcSql();
        for (int i = 0; i < 5; i++) {
            assertEquals(1, query.count()); assertEquals(1L, query.queryBeanPage().getRecords().get(0).id);
            JdbcItem next = query.jdbcSql(); assertEquals(first.sql, next.sql); assertArrayEquals(first.paras, next.paras);
        }
        filter.id = 2L; assertEquals(2L, query.queryBeanPage().getRecords().get(0).id);
    }
}