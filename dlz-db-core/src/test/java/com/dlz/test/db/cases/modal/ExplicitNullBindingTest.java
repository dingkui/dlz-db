package com.dlz.test.db.cases.modal;

import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.option.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class ExplicitNullBindingTest extends BaseDBTest {
    @TableName("explicit_null_case") public static class Entity { public Long id; public String label; public Integer amount; }
    @BeforeEach void prepare() {
        DB.jdbc.execute("DROP TABLE IF EXISTS explicit_null_case");
        DB.jdbc.execute("CREATE TABLE explicit_null_case(id INTEGER PRIMARY KEY,label TEXT DEFAULT 'fallback',amount INTEGER DEFAULT 9)");
        DB.jdbc.execute("DELETE FROM explicit_null_case");
        DB.jdbc.execute("INSERT INTO explicit_null_case VALUES(1,'before',5)");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM explicit_null_case"); }
    private int nullCount(int id) {
        return DB.jdbc.selectWrapper("SELECT (label IS NULL)+(amount IS NULL) FROM explicit_null_case WHERE id=?", id).queryInt();
    }
    @Test void explicitTableSetBindsJdbcNullInsteadOfAnEmptyString() {
        DB.table.updateWrapper("explicit_null_case").options(DbOptions.resolve(DbOperation.UPDATE, UpdateOption.INCLUDE_NULL))
                .set("label", null).set("amount", null).eq("id", 1).execute();
        assertEquals(2, nullCount(1));
    }
    @Test void includeNullOptionsWorkForPojoInsertAndUpdate() {
        Entity entity = new Entity(); entity.id = 1L;
        DB.pojo.updateById(entity, UpdateOption.INCLUDE_NULL);
        assertEquals(2, nullCount(1));
        entity.id = 2L;
        DB.pojo.insert(entity, InsertOption.INCLUDE_NULL);
        assertEquals(2, nullCount(2));
        entity.id = 3L;
        DB.pojo.insert(entity);
        assertEquals("fallback", DB.jdbc.selectWrapper("SELECT label FROM explicit_null_case WHERE id=3").queryStr());
    }
    @Test void includeNullOptionsWorkForTableInsertAndUpdate() {
        JSONMap row = new JSONMap().set("id", 1).set("label", null).set("amount", null);
        DB.table.updateById("explicit_null_case", row, UpdateOption.INCLUDE_NULL);
        assertEquals(2, nullCount(1));
        row.set("id", 2);
        DB.table.insert("explicit_null_case", row, InsertOption.INCLUDE_NULL);
        assertEquals(2, nullCount(2));
    }
    @Test void optionalTemplatesStillOmitNullWhileRequiredParametersKeepNull() {
        assertEquals(1, DB.sql.selectWrapper("SELECT COUNT(*) FROM explicit_null_case WHERE 1=1 [AND label=#{label}]")
                .addPara("label", null).queryInt());
        assertEquals(1, DB.sql.selectWrapper("SELECT #{label} IS NULL").addPara("label", null).queryInt());
        assertEquals(0, DB.sql.selectWrapper("SELECT #{label} IS NULL").addPara("label", "").queryInt());
    }
}