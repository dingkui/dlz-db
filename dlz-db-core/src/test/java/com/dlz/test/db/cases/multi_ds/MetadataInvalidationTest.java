package com.dlz.test.db.cases.multi_ds;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.internal.bean.TableInfo;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 表级失效同时刷新结构、字段、主键和逻辑删除映射。 */
class MetadataInvalidationTest extends BaseDBTest {
    static final String TABLE="metadata_invalidation";
    static final String ONE="metadata-invalidate-one",TWO="metadata-invalidate-two";
    @TempDir Path temp;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        @TableId(type=IdType.INPUT) public Long code;
        public String label, added;
        public Integer deleted;
    }
    @BeforeEach void prepare() {
        for(String name:Arrays.asList(ONE,TWO)) {
            DataSourceProperty p=new DataSourceProperty();p.setName(name);p.setUrl("jdbc:sqlite:"+temp.resolve(name+".sqlite"));
            DB.ds.setDataSource(p);
            SQLiteDataSource source=new SQLiteDataSource();source.setUrl(p.getUrl());
            DB.ds.use(name,()-> {
                DB.ds.getCurrentConfig().setDataSource(source);
                DB.jdbc.execute("CREATE TABLE "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,deleted INTEGER)");
                DB.jdbc.execute("CREATE TABLE metadata_untouched(id INTEGER PRIMARY KEY)");
                PojoCache.getTableInfo(TABLE);PojoCache.getTableColumnsInfo(TABLE);
                PojoCache.getBeanFields(Row.class);PojoCache.getIdInfo(Row.class);PojoCache.getLogicDeleteInfo(Row.class,"deleted");
            });
        }
    }
    @AfterEach void clean() {DB.ds.removeDataSource(ONE);DB.ds.removeDataSource(TWO);}
    @Test void recreatingTableRefreshesEveryDependentMapping() {
        DB.ds.use(ONE,()-> {
            assertEquals("id",PojoCache.getIdInfo(Row.class).getField().getName());
            assertNotNull(PojoCache.getLogicDeleteInfo(Row.class,"deleted"));
            DB.jdbc.execute("DROP TABLE "+TABLE);
            DB.jdbc.execute("CREATE TABLE "+TABLE+"(code INTEGER PRIMARY KEY,label TEXT,added TEXT)");
            DB.ds.clearMetadata(TABLE);
            assertEquals("code",PojoCache.getTableInfo(TABLE).requireSinglePrimaryKey().getDbName());
            assertFalse(PojoCache.getTableColumnsInfo(TABLE).containsKey("id"));
            assertTrue(PojoCache.getBeanFields(Row.class).stream().anyMatch(f->f.getName().equals("added")));
            assertEquals("code",PojoCache.getIdInfo(Row.class).getField().getName());
            assertNull(PojoCache.getLogicDeleteInfo(Row.class,"deleted"));
        });
    }
    @Test void clearingOneTablePreservesOtherTablesAndSources() {
        TableInfo otherTable=DB.ds.use(ONE,()->PojoCache.getTableInfo("metadata_untouched"));
        TableInfo otherSource=DB.ds.use(TWO,()->PojoCache.getTableInfo(TABLE));
        DB.ds.use(ONE,()->DB.ds.clearMetadata(TABLE));
        assertSame(otherTable,DB.ds.use(ONE,()->PojoCache.getTableInfo("metadata_untouched")));
        assertSame(otherSource,DB.ds.use(TWO,()->PojoCache.getTableInfo(TABLE)));
    }
    @Test void clearingCurrentSourceReloadsBothTables() {
        DB.ds.use(ONE,()-> {
            TableInfo before=PojoCache.getTableInfo(TABLE);
            TableInfo other=PojoCache.getTableInfo("metadata_untouched");
            DB.ds.clearMetadata();
            assertNotSame(before,PojoCache.getTableInfo(TABLE));
            assertNotSame(other,PojoCache.getTableInfo("metadata_untouched"));
        });
    }
}
