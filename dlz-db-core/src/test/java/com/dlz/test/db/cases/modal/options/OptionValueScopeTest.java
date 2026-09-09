package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.internal.holder.OptionValues;
import com.dlz.db.model.Page;
import com.dlz.db.model.ResultMap;
import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

/** 业务值按执行保存，覆盖分页、独立构建、逻辑改写和跨分批写入。 */
class OptionValueScopeTest extends BaseDBTest {
    static final String TABLE = "option_value_scope";
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label;
        Row(long id) { this.id = id; this.label = "row"; }
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE
                + "(id INTEGER PRIMARY KEY,label TEXT,tenant_id INTEGER,deleted INTEGER DEFAULT 0)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + "(id,label,tenant_id) VALUES(1,'a',1),(2,'b',2),(3,'c',2)");
    }

    static class Policy implements DbOption, WherePoint, InsertFieldPoint, SelectLockPoint,
            DeleteModePoint, LogicDeleteValuePoint {
        final AtomicInteger reads = new AtomicInteger();
        final List<Integer> observed = new ArrayList<>();
        boolean batch;
        boolean fail;
        public String key() { return "logicDelete"; }
        int value(OperationContext context) {
            assertTrue(context.hasColumn("tenant_id"));
            assertTrue(context.getColumns().contains("id"));
            batch = context.isBatch();
            int value = context.once(this, () -> {
                int result = reads.incrementAndGet();
                if (fail) { fail = false; throw new IllegalStateException("模拟业务值获取失败"); }
                return result;
            });
            observed.add(value);
            return value;
        }
        public SqlFragment contributeWhere(CrudContext context) {
            int value = value(context);
            return SqlFragment.trusted("tenant_id = " + value);
        }
        public FieldContribution contributeInsertFields(FieldContext context) {
            return new FieldContribution(Collections.singletonList(new FieldValue("tenant_id", value(context))));
        }
        public SelectLockMode chooseSelectLock(CrudContext context) { value(context); return SelectLockMode.NONE; }
        public DeleteMode chooseDeleteMode(CrudContext context) { value(context); return DeleteMode.LOGICAL; }
        public String getDbColumnName() { return "deleted"; }
        public Object provideLogicDeleteValue(ValueContext context) { value(context); return 1; }
    }

    TableQuery query(Policy policy) {
        return DB.table.selectWrapper(TABLE).options(DbOptions.resolve(DbOperation.SELECT, policy));
    }

    @Test void pageCountAndRowsShareBusinessValueAndNextCallRefreshes() {
        Policy policy = new Policy();
        TableQuery query = query(policy).page(Page.build(1,10));
        Page<ResultMap> first = query.queryPage();
        assertEquals(1, first.getTotal());
        assertEquals(1, first.getRecords().size());
        assertEquals(1, policy.reads.get());
        Page<ResultMap> second = query.queryPage();
        assertEquals(2, second.getTotal());
        assertEquals(2, second.getRecords().size());
        assertEquals(2, policy.reads.get());
    }

    @Test void standalonePreviewSharesHooksButDoesNotFreezeNextExecution() {
        Policy policy = new Policy();
        TableQuery query = query(policy);
        assertTrue(query.jdbcSql().sql.contains("tenant_id = 1"));
        assertEquals(1, policy.reads.get());
        assertEquals(Arrays.asList(1,1), policy.observed);
        assertEquals(2, query.queryList().size());
        assertEquals(2, policy.reads.get());
    }

    @Test void logicalDeleteSharesModeValueAndWhereSnapshot() {
        Policy policy = new Policy();
        int changed = DB.table.deleteWrapper(TABLE).eq("id",1)
                .options(DbOptions.resolve(DbOperation.DELETE,policy)).execute();
        assertEquals(1, changed);
        assertEquals(1, policy.reads.get());
        assertTrue(policy.observed.size() >= 3);
        assertTrue(policy.observed.stream().allMatch(v -> v == 1));
        assertEquals(1, DB.jdbc.selectWrapper("SELECT deleted FROM " + TABLE + " WHERE id=1").queryLong());
    }

    @Test void tableInsertAllChunksShareValueWithoutMutatingInput() {
        Policy policy = new Policy();
        TableInsert insert = DB.table.insertWrapper(TABLE);
        insert.options(DbOptions.resolve(DbOperation.INSERT,policy));
        List<JSONMap> rows = Arrays.asList(new JSONMap().set("id",11),new JSONMap().set("id",12));
        insert.batch(rows,1).throwIfFailed();
        assertTrue(policy.batch);
        assertEquals(1,policy.reads.get());
        assertFalse(rows.get(0).containsKey("tenant_id"));
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM " + TABLE + " WHERE id>10 AND tenant_id=1").queryLong());
    }

    @Test void pojoInsertAllChunksShareValue() {
        Policy policy = new Policy();
        PojoInsert<Row> insert = DB.pojo.insertWrapper(Row.class);
        insert.options(DbOptions.resolve(DbOperation.INSERT,policy));
        insert.batch(Arrays.asList(new Row(11),new Row(12)),1).throwIfFailed();
        assertTrue(policy.batch);
        assertEquals(1,policy.reads.get());
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM " + TABLE + " WHERE id>10 AND tenant_id=1").queryLong());
    }

    @Test void nestedQueryRestoresOuterValuesAndExceptionsLeaveNoSnapshot() {
        Policy policy = new Policy();
        AtomicBoolean entered = new AtomicBoolean();
        TableQuery outer = query(policy);
        outer.convert(column -> {
            if (entered.compareAndSet(false,true)) {
                assertEquals(2,query(policy).queryList().size());
                assertTrue(outer.jdbcSql().sql.contains("tenant_id = 1"));
            }
            return column;
        });
        assertEquals(1,outer.queryList().size());
        assertEquals(2,policy.reads.get());
        policy.fail = true;
        com.dlz.db.exception.DbException failure = assertThrows(com.dlz.db.exception.DbException.class,outer::queryList);
        assertTrue(failure.getCause() instanceof IllegalStateException);
        assertEquals(0,outer.queryList().size());
        assertEquals(4,policy.reads.get());
    }

    @Test void cachedNullIsDistinctFromNotLoadedAndKeysUseIdentity() {
        OptionValues values = new OptionValues(false);
        AtomicInteger calls = new AtomicInteger();
        Object key = new String("same");
        assertNull(values.once(key, () -> { calls.incrementAndGet(); return null; }));
        assertNull(values.once(key, () -> "wrong"));
        assertEquals("other",values.once(new String("same"), () -> "other"));
        assertEquals(1,calls.get());
    }

    @Test void failedAndRecursiveLoadsAreNotCached() {
        OptionValues values = new OptionValues(false);
        Object key = new Object();
        assertThrows(IllegalStateException.class,() -> values.once(key, () -> values.once(key, () -> 1)));
        assertEquals(2,values.once(key, () -> 2));
    }
}
