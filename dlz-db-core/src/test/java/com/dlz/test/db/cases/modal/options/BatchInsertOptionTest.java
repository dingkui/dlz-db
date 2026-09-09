package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.interceptor.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.InsertFieldPoint;
import com.dlz.db.option.point.context.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** 批量参数也必须执行字段补充，同一调用的分批共享选项。 */
class BatchInsertOptionTest extends BaseDBTest {
    static final String TABLE = "batch_insert_option";
    private List<DbOptionPlugin> plugins;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label;
        public Row(long id) { this.id=id; }
    }
    @BeforeEach void prepare() {
        plugins=new ArrayList<>(DefaultPlugins.snapshot());
        DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(id INTEGER PRIMARY KEY,label TEXT,tenant_id INTEGER,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
    }
    @AfterEach void restore() {
        DefaultPlugins.clear(); plugins.forEach(DefaultPlugins::register);
    }
    static class Tenant implements DbOption, InsertFieldPoint {
        final java.util.function.IntSupplier id;
        Tenant(int id) { this(() -> id); }
        Tenant(java.util.function.IntSupplier id) { this.id=id; }
        public String key() { return "tenant"; }
        public FieldContribution contributeInsertFields(FieldContext context) {
            return new FieldContribution(Collections.emptyList(), Collections.singletonList(new FieldValue("tenant_id",context.once(this,id::getAsInt))));
        }
    }
    @Test void tableBatchesUseOneEffectiveOptionAndPreserveInput() {
        AtomicInteger calls=new AtomicInteger();
        DefaultPlugins.register(() ->Collections.singletonList(new Tenant(calls::incrementAndGet)));
        List<JSONMap> rows=Arrays.asList(new JSONMap().set("id",1),new JSONMap().set("id",2),new JSONMap().set("id",3));
        DB.batch.insert(TABLE,rows,2).throwIfFailed();
        assertEquals(1,calls.get());
        assertEquals(3,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE+" WHERE tenant_id=1").queryLong());
        assertFalse(rows.get(0).containsKey("tenant_id"));
    }
    @Test void pojoBatchesCanFillColumnsAbsentFromEntity() {
        DefaultPlugins.register(() ->Collections.singletonList(new Tenant(7)));
        DefaultPlugins.register(new LogicDeleteInterceptor("deleted"));
        DB.batch.insert(Arrays.asList(new Row(1),new Row(2)),1).throwIfFailed();
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE+" WHERE tenant_id=7 AND deleted=0").queryLong());
    }
    @Test void explicitOptionOverridesGlobalDefault() {
        DefaultPlugins.register(() ->Collections.singletonList(new Tenant(7)));
        TableInsert insert=DB.table.insertWrapper(TABLE);
        insert.options(DbOptions.resolve(DbOperation.INSERT,new Tenant(9)));
        insert.batch(Collections.singletonList(new JSONMap().set("id",1))).throwIfFailed();
        assertEquals(9,DB.jdbc.selectWrapper("SELECT tenant_id FROM "+TABLE).queryLong());
    }
    @Test void suppliedDeletedValueIsPreserved() {
        DefaultPlugins.register(new LogicDeleteInterceptor("deleted"));
        JSONMap row=new JSONMap().set("id",1).set("deleted",1);
        DB.batch.insert(TABLE,Collections.singletonList(row)).throwIfFailed();
        assertEquals(1,DB.jdbc.selectWrapper("SELECT deleted FROM "+TABLE).queryLong());
        assertEquals(1,row.getInt("deleted"));
    }
    @Test void unsupportedNullOptionFailsBeforeAnyWrite() {
        TableInsert insert=DB.table.insertWrapper(TABLE);
        insert.options(DbOptions.resolve(DbOperation.INSERT,InsertOption.INCLUDE_NULL));
        assertThrows(DbParameterException.class,()->insert.batch(Collections.singletonList(new JSONMap().set("id",1))));
        assertEquals(0,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
}
