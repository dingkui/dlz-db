package com.dlz.test.db.cases.multi_ds;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.wrapper.*;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import static org.junit.jupiter.api.Assertions.*;

class MetadataIdentityTest extends BaseDBTest {
    @TempDir Path directory;
    @TableName("cache_identity_case") public static class Entity {
        public Long id;
        @TableId("alt_id") public Long altId;
        public String name, extra;
        public Integer deleted, archived;
    }
    @TableName("cache_identity_case") public static class Other { public Long id; public String name; }

    private DataSourceProperty source(String name, String file) {
        DataSourceProperty p = new DataSourceProperty();
        p.setName(name); p.setUrl("jdbc:sqlite:" + directory.resolve(file));
        p.setDriverClassName("org.sqlite.JDBC"); p.setMinIdle(0); p.setMaxPoolSize(1);
        return p;
    }
    @BeforeEach void prepare() {
        DB.ds.setDataSource(source("cache-a", "a.db"));
        DB.ds.setDataSource(source("cache-b", "b.db"));
        DB.ds.use("cache-a", () -> DB.jdbc.execute("CREATE TABLE cache_identity_case(id INTEGER PRIMARY KEY,name TEXT,deleted INTEGER,archived INTEGER)"));
        DB.ds.use("cache-b", () -> DB.jdbc.execute("CREATE TABLE cache_identity_case(alt_id INTEGER PRIMARY KEY,extra TEXT,deleted INTEGER,archived INTEGER)"));
    }
    @AfterEach void close() {
        DB.ds.removeDataSource("cache-a"); DB.ds.removeDataSource("cache-b");
    }
    private List<String> fields() {
        return PojoCache.getBeanFields(Entity.class).stream().map(f -> f.getName()).collect(Collectors.toList());
    }
    @Test void entityAndSourceIdentitiesAreIndependent() {
        DB.ds.use("cache-a", () -> {
            assertTrue(fields().contains("name")); assertFalse(fields().contains("extra"));
            assertEquals("id", PojoCache.getIdFieldName(Entity.class));
            assertTrue(PojoCache.getBeanFields(Other.class).stream().allMatch(f -> f.getDeclaringClass() == Other.class));
            assertEquals("deleted", PojoCache.getLogicDeleteInfo(Entity.class,"deleted").getName());
            assertEquals("archived", PojoCache.getLogicDeleteInfo(Entity.class,"archived").getName());
            return null;
        });
        DB.ds.use("cache-b", () -> {
            assertTrue(fields().contains("extra")); assertFalse(fields().contains("name"));
            assertEquals("altId", PojoCache.getIdFieldName(Entity.class));
            Entity value = new Entity(); value.altId=1L; value.extra="saved";
            DB.pojo.insert(value);
            assertEquals("saved", DB.jdbc.selectWrapper("SELECT extra FROM cache_identity_case WHERE alt_id=1").queryStr());
            return null;
        });
        DB.ds.use("cache-a", () -> { assertEquals("id", PojoCache.getIdFieldName(Entity.class)); return null; });
    }
    @Test void wrappersUseTheExecutionSourceAndReplacementInvalidatesMetadata() {
        TableQuery table = DB.ds.use("cache-a", () -> {
            TableQuery q = DB.table.selectWrapper("cache_identity_case");
            assertNotNull(q.getTableInfo().getColumnByDbName("name"));
            fields();
            return q;
        });
        Entity value = new Entity(); value.altId=2L; value.extra="late";
        PojoInsert<Entity> insert = DB.ds.use("cache-a", () -> new PojoInsert<>(Entity.class).value(value));
        DB.ds.use("cache-b", () -> {
            assertNull(table.getTableInfo().getColumnByDbName("name"));
            assertNotNull(table.getTableInfo().getColumnByDbName("extra"));
            insert.execute();
            assertEquals("late",DB.jdbc.selectWrapper("SELECT extra FROM cache_identity_case WHERE alt_id=2").queryStr());
            return null;
        });
        DB.ds.setDataSource(source("cache-a", "b.db"));
        DB.ds.use("cache-a", () -> { assertTrue(fields().contains("extra")); assertFalse(fields().contains("name")); return null; });
    }
}