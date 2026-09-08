package com.dlz.test.db.cases.multi_ds;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.core.ds.*;
import com.dlz.db.dialect.SchemaDialect;
import com.dlz.db.internal.bean.TableInfo;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import java.lang.reflect.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

/** 定向释放数据源引用，并阻止清理期间的旧加载回填。 */
class MetadataLifecycleTest extends BaseDBTest {
    static final String TABLE="metadata_lifecycle";
    static final String ONE="metadata-lifecycle-one", TWO="metadata-lifecycle-two";
    @TempDir Path temp;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label;
        public Integer deleted;
    }
    DataSourceProperty property(String name) {
        DataSourceProperty p=new DataSourceProperty();p.setName(name);
        p.setUrl("jdbc:sqlite:"+temp.resolve(name+".sqlite"));return p;
    }
    SQLiteDataSource source(String name) {
        SQLiteDataSource source=new SQLiteDataSource();source.setUrl(property(name).getUrl());return source;
    }
    DataSourceConfig config(String name) {return DB.ds.use(name,DB.ds::getCurrentConfig);}
    @BeforeEach void prepare() {
        for(String name:Arrays.asList(ONE,TWO)) {
            DB.ds.setDataSource(property(name));
            config(name).setDataSource(source(name));
            DB.ds.use(name,()->DB.jdbc.execute("CREATE TABLE "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,deleted INTEGER)"));
            warm(name);
        }
    }
    void warm(String name) {
        DB.ds.use(name,()-> {
            PojoCache.getTableInfo(TABLE);PojoCache.getTableColumnsInfo(TABLE);
            PojoCache.getBeanFields(Row.class);PojoCache.getIdInfo(Row.class);PojoCache.getLogicDeleteInfo(Row.class,"deleted");
        });
    }
    @AfterEach void clean() {DB.ds.removeDataSource(ONE);DB.ds.removeDataSource(TWO);}
    static int entries(DataSourceConfig config) throws Exception {
        int count=0;
        for(String name:Arrays.asList("tableInfoCache","tableColumnsInfoCache","tableFieldCache","idFieldCache","deletedFieldCache")) {
            Field f=PojoCache.class.getDeclaredField(name);f.setAccessible(true);
            for(Object key:((Map<?,?>)f.get(null)).keySet()) {
                Field owner=key.getClass().getDeclaredField("config");owner.setAccessible(true);
                if(owner.get(key)==config)count++;
            }
        }
        return count;
    }
    @Test void removalClearsAllDerivedMetadataAndKeepsOtherSource() throws Exception {
        DataSourceConfig old=config(ONE);
        TableInfo other=DB.ds.use(TWO,()->PojoCache.getTableInfo(TABLE));
        assertTrue(entries(old)>=5);
        assertTrue(DB.ds.removeDataSource(ONE));
        assertEquals(0,entries(old));
        assertSame(other,DB.ds.use(TWO,()->PojoCache.getTableInfo(TABLE)));
    }
    @Test void replacementWithinConfigAndReplacementByNameBothClearOldEntries() throws Exception {
        DataSourceConfig old=config(ONE);
        old.setDataSource(source(ONE));assertEquals(0,entries(old));
        warm(ONE);assertTrue(entries(old)>=5);
        DB.ds.setDataSource(property(ONE));
        assertEquals(0,entries(old));assertNotSame(old,config(ONE));
    }
    @Test void replacingDefaultSourceReleasesPreviousConfiguration() throws Exception {
        javax.sql.DataSource original=DB.ds.getDataSource();
        try {
            DB.ds.setDefaultDataSource(source(ONE));
            DataSourceConfig previous=DB.ds.getCurrentConfig();
            PojoCache.getTableInfo(TABLE);
            assertTrue(entries(previous)>0);
            DB.ds.setDefaultDataSource(source(TWO));
            assertEquals(0,entries(previous));
            assertNotNull(PojoCache.getTableInfo(TABLE));
        } finally {DB.ds.setDefaultDataSource(original);}
    }
    @Test void closeFailureStillReleasesCachedReferences() throws Exception {
        DataSourceConfig old=config(ONE);
        FailingSource failing=new FailingSource();failing.setUrl(property(ONE).getUrl());
        old.setDataSource(failing);warm(ONE);
        assertFalse(DB.ds.removeDataSource(ONE));assertEquals(0,entries(old));
    }
    static class FailingSource extends SQLiteDataSource implements AutoCloseable {
        public void close() {throw new IllegalStateException("模拟关闭失败");}
    }
    @Test @Timeout(10) void inFlightLoadCannotRepopulateRemovedSource() throws Exception {
        DataSourceConfig old=config(ONE);PojoCache.clearDataSource(old);
        SchemaDialect original=old.getSchemaDialect();
        CountDownLatch loaded=new CountDownLatch(1), release=new CountDownLatch(1);
        SchemaDialect blocked=(SchemaDialect)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{SchemaDialect.class},
                (proxy,method,args)-> {
                    Object value=method.invoke(original,args);
                    if(method.getName().equals("getTableInfo")) {
                        loaded.countDown();assertTrue(release.await(4,TimeUnit.SECONDS));
                    }
                    return value;
                });
        Field field=DataSourceConfig.class.getDeclaredField("schemaDialect");field.setAccessible(true);field.set(old,blocked);
        ExecutorService pool=Executors.newSingleThreadExecutor();
        try {
            Future<TableInfo> loading=pool.submit(()->DB.ds.use(ONE,()->PojoCache.getTableInfo(TABLE)));
            assertTrue(loaded.await(4,TimeUnit.SECONDS));
            assertTrue(DB.ds.removeDataSource(ONE));release.countDown();
            assertNotNull(loading.get(4,TimeUnit.SECONDS));assertEquals(0,entries(old));
        } finally {release.countDown();pool.shutdownNow();}
    }
}
