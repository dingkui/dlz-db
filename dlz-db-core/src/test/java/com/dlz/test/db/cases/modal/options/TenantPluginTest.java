package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.model.*;
import com.dlz.db.option.*;
import com.dlz.db.plugin.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class TenantPluginTest extends BaseDBTest {
    static final String TABLE="tenant_plugin_case";
    List<DbOptionPlugin> saved;
    final ThreadLocal<Integer> tenant=new ThreadLocal<>();
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();tenant.set(1);
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,tenant_id INTEGER,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'one',1,0),(2,'two',2,0),(3,'three',2,0)");
    }
    @AfterEach void restore() {tenant.remove();DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    void install() {DefaultPlugins.register(TenantPlugin.of(context->new TenantPlugin.Rule("tenant_id",tenant.get())));}
    String label(int id) {return DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=?",id).queryStr();}

    @Test void explicitWhereCannotReplaceMandatoryTenantCondition() {
        install();
        assertEquals(1,DB.table.selectWrapper(TABLE).count());
        assertEquals(0,DB.table.selectWrapper(TABLE).eq("tenant_id",2).count());
        assertEquals(0,DB.table.updateWrapper(TABLE).set("label","wrong").eq("id",2).execute());
        assertEquals("two",label(2));
    }
    @Test void missingTenantIsFilledWithoutChangingInput() {
        install();
        JSONMap row=new JSONMap().set("id",11).set("label","new");
        DB.table.insertWrapper(TABLE).value(row).execute();
        assertFalse(row.containsKey("tenant_id"));
        assertEquals(1,DB.jdbc.selectWrapper("SELECT tenant_id FROM "+TABLE+" WHERE id=11").queryLong());
    }
    @Test void explicitForeignOrNullTenantIsRejectedEvenIfOverwrittenOrIgnored() {
        install();
        TableInsert insert=DB.table.insertWrapper(TABLE).value("id",11).value("tenant_id",2);
        insert.options(DbOptions.resolve(DbOperation.INSERT,
                new FieldContributionPipelineTest.Fill("overwrite","tenant_id",1,true)));
        assertThrows(RuntimeException.class,insert::execute);
        assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).value("id",12).value("tenant_id",null).execute());
        assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","wrong")
                .set("tenant_id",null).eq("id",1).execute());
        assertEquals(3,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
        assertEquals("one",label(1));
    }
    @Test void tenantRemovedByIgnoreFailsBeforeInsert() {
        install();
        assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).value("id",11)
                .ignore((name,value)->"tenant_id".equals(name)).execute());
        assertEquals(3,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void missingIdentityAndMissingConfiguredColumnAreErrors() {
        install();tenant.remove();
        assertThrows(RuntimeException.class,()->DB.table.selectWrapper(TABLE).queryList());
        DefaultPlugins.clear();
        DefaultPlugins.register(TenantPlugin.of(context->new TenantPlugin.Rule("missing",1)));
        assertThrows(RuntimeException.class,()->DB.table.deleteWrapper(TABLE).eq("id",1).execute());
        assertEquals("one",label(1));
    }
    @Test void logicalAndPhysicalDeleteBothHonorTenant() {
        install();DefaultPlugins.register(LogicDeletePlugin.of(context->new LogicDeletePlugin.Rule("deleted",0,1)));
        assertEquals(0,DB.table.deleteWrapper(TABLE).eq("id",2).execute());
        assertEquals(0,DB.table.deleteWrapper(TABLE).eq("id",2).ignoreLogicDelete(true).execute());
        assertEquals(1,DB.table.deleteWrapper(TABLE).eq("id",1).execute());
        assertEquals(1,DB.jdbc.selectWrapper("SELECT deleted FROM "+TABLE+" WHERE id=1").queryLong());
    }
    @Test void pagingCapturesIdentityOnceAndRefreshesForNextCall() {
        AtomicInteger calls=new AtomicInteger();
        DefaultPlugins.register(TenantPlugin.of(context->new TenantPlugin.Rule("tenant_id",calls.incrementAndGet())));
        TableQuery query=DB.table.selectWrapper(TABLE).page(Page.build(1,10));
        Page<ResultMap> first=query.queryPage();
        assertEquals(1,first.getTotal());assertEquals(1,first.getRecords().size());assertEquals(1,calls.get());
        Page<ResultMap> second=query.queryPage();
        assertEquals(2,second.getTotal());assertEquals(2,second.getRecords().size());assertEquals(2,calls.get());
    }
    @Test void invalidLastBatchRowPreventsEveryInsert() {
        install();
        assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).batch(Arrays.asList(
                new JSONMap().set("id",11).set("label","first"),
                new JSONMap().set("id",12).set("label","second").set("tenant_id",2)),1));
        assertEquals(3,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void concurrentIdentitiesDoNotShareTheirSnapshot() throws Exception {
        install();
        ExecutorService pool=Executors.newFixedThreadPool(2);
        CountDownLatch ready=new CountDownLatch(2);
        try {
            List<Future<Long>> futures=new ArrayList<>();
            for (int id=1;id<=2;id++) {
                final int current=id;
                futures.add(pool.submit(()->{
                    tenant.set(current);
                    try {
                        ready.countDown();assertTrue(ready.await(5,TimeUnit.SECONDS));
                        return DB.table.selectWrapper(TABLE).count();
                    } finally {tenant.remove();}
                }));
            }
            assertEquals(1L,futures.get(0).get(10,TimeUnit.SECONDS));
            assertEquals(2L,futures.get(1).get(10,TimeUnit.SECONDS));
        } finally {pool.shutdownNow();}
    }
    @Test void sameTableNameInAnotherDatasourceUsesItsOwnColumns(@TempDir Path directory) {
        String ds="tenant_other";
        DataSourceProperty properties=new DataSourceProperty();
        properties.setName(ds);properties.setDriverClassName("org.sqlite.JDBC");
        properties.setUrl("jdbc:sqlite:"+directory.resolve("other.db"));
        DB.ds.setDataSource(properties);
        try {
            DB.ds.use(ds,()->{
                DB.jdbc.execute("CREATE TABLE "+TABLE+"(id INTEGER PRIMARY KEY,org_id INTEGER)");
                DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,1),(2,2)");
            });
            DefaultPlugins.register(TenantPlugin.of(context->new TenantPlugin.Rule(
                    context.hasColumn("tenant_id")?"tenant_id":"org_id",tenant.get())));
            assertEquals(1,DB.table.selectWrapper(TABLE).count());
            assertEquals(1L,DB.ds.use(ds,()->DB.table.selectWrapper(TABLE).count()));
            assertEquals(1,DB.table.selectWrapper(TABLE).count());
        } finally {DB.ds.removeDataSource(ds);}
    }
}
