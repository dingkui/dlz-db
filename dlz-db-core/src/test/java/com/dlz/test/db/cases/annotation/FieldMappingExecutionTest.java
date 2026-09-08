package com.dlz.test.db.cases.annotation;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.lang.annotation.*;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

class FieldMappingExecutionTest extends BaseDBTest {
    @TableField @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.FIELD)
    public @interface Mapped { String value(); boolean exist() default true; }
    @TableName("field_mapping_case") public static class Entity {
        @TableId("id") public Long recordId;
        @TableField("name") public String displayName;
        @Mapped("note") public String memo;
        @TableField(exist=false) public String ignored;
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS field_mapping_case(id INTEGER PRIMARY KEY,name TEXT,note TEXT,ignored TEXT DEFAULT 'keep')");
        DB.jdbc.execute("DELETE FROM field_mapping_case");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM field_mapping_case"); }
    private Entity entity(long id) {
        Entity value = new Entity(); value.recordId=id; value.displayName="mapped"; value.memo="meta"; value.ignored="wrong";
        return value;
    }
    @Test void singleInsertAndUpdateHonorAliasesAndIgnoredFields() {
        Entity value = entity(1);
        DB.pojo.insert(value);
        assertEquals("mapped", DB.jdbc.selectWrapper("SELECT name FROM field_mapping_case WHERE id=1").queryStr());
        assertEquals("meta", DB.jdbc.selectWrapper("SELECT note FROM field_mapping_case WHERE id=1").queryStr());
        assertEquals("keep", DB.jdbc.selectWrapper("SELECT ignored FROM field_mapping_case WHERE id=1").queryStr());
        value.displayName="updated";
        DB.pojo.updateWrapper(Entity.class).set(value).eq("id",1).execute();
        assertEquals("updated", DB.jdbc.selectWrapper("SELECT name FROM field_mapping_case WHERE id=1").queryStr());
        assertEquals("keep", DB.jdbc.selectWrapper("SELECT ignored FROM field_mapping_case WHERE id=1").queryStr());
        assertEquals("recordId", PojoCache.getIdFieldName(Entity.class));
    }
    @Test void batchInsertAndUpdateUseTheSameMappedFields() {
        Entity value=entity(2);
        assertTrue(DB.batch.insert(Collections.singletonList(value)).isSuccess());
        value.displayName="batch-updated";
        assertTrue(DB.batch.update(Collections.singletonList(value)).isSuccess());
        assertEquals("batch-updated", DB.jdbc.selectWrapper("SELECT name FROM field_mapping_case WHERE id=2").queryStr());
        assertEquals("keep", DB.jdbc.selectWrapper("SELECT ignored FROM field_mapping_case WHERE id=2").queryStr());
    }
}