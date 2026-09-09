package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.model.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.util.*;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;

class AfterExecutionPipelineTest extends BaseDBTest {
    static final String TABLE="after_execution_case";
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.AUTO) public Long id;
        public String label="new";
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY AUTOINCREMENT,label TEXT UNIQUE,deleted INTEGER DEFAULT 0)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+"(id,label,deleted) VALUES(1,'one',0),(2,'two',0)");
    }
    static class After implements DbOption, AfterExecutionPoint {
        final Consumer<ExecutionContext> action;
        After(Consumer<ExecutionContext> action) {this.action=action;}
        public void afterExecution(ExecutionContext context) {action.accept(context);}
    }
    TableUpdate update(After after,int id) {
        return DB.table.updateWrapper(TABLE).set("label","changed").eq("id",id)
                .options(DbOptions.resolve(DbOperation.UPDATE,after));
    }
    @Test void previewsDoNotFireAndActualUpdateFiresOnceWithActualRows() {
        List<ExecutionContext> seen=new ArrayList<>();
        TableUpdate update=update(new After(seen::add),1);
        update.jdbcSql();update.jdbcSql();
        assertTrue(seen.isEmpty());
        assertEquals(1,update.execute());
        assertEquals(1,seen.size());
        assertEquals(1L,seen.get(0).getAffectedRows());
        assertEquals("changed",seen.get(0).getWrite().getWriteValues().get("label"));
    }
    @Test void zeroMatchedRowsStillProducesAResult() {
        List<ExecutionContext> seen=new ArrayList<>();
        assertEquals(0,update(new After(seen::add),999).execute());
        assertEquals(0L,seen.get(0).getAffectedRows());
    }
    @Test void sqlFailureDoesNotProduceASuccessResult() {
        List<ExecutionContext> seen=new ArrayList<>();
        TableUpdate update=update(new After(seen::add),1).set("label","two");
        assertThrows(RuntimeException.class,update::execute);
        assertTrue(seen.isEmpty());
    }
    @Test void callbackFailureIsNotRetriedAndCanRollBackInsideTransaction() {
        List<ExecutionContext> seen=new ArrayList<>();
        After after=new After(context->{seen.add(context);throw new IllegalStateException("结果校验失败");});
        assertThrows(RuntimeException.class,()->DB.tx.run(()->update(after,1).execute()));
        assertEquals(1,seen.size());
        assertEquals("one",DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=1").queryStr());
    }
    @Test void logicalDeleteRewriteFiresOnlyOnceWithBothOperations() {
        List<ExecutionContext> seen=new ArrayList<>();
        DB.table.deleteWrapper(TABLE).eq("id",1).options(DbOptions.resolve(DbOperation.DELETE,
                new LogicDeleteOption("deleted"),new After(seen::add))).execute();
        assertEquals(1,seen.size());
        assertEquals(DbOperation.DELETE,seen.get(0).getOperation());
        assertEquals(DbOperation.UPDATE,seen.get(0).getSqlOperation());
        assertEquals(1L,seen.get(0).getAffectedRows());
    }
    @Test void nestedRawWriteDoesNotFireOuterCallbackAgain() {
        List<ExecutionContext> seen=new ArrayList<>();
        After after=new After(context->{
            seen.add(context);
            DB.jdbc.execute("UPDATE "+TABLE+" SET label='nested' WHERE id=2");
        });
        update(after,1).execute();
        assertEquals(1,seen.size());
        assertEquals(1L,seen.get(0).getAffectedRows());
        assertEquals("nested",DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=2").queryStr());
    }
    @Test void generatedKeyPathDoesNotInventAnAffectedRowCount() {
        List<ExecutionContext> seen=new ArrayList<>();
        TableInsert insert=DB.table.insertWrapper(TABLE).value("label","inserted");
        insert.options(DbOptions.resolve(DbOperation.INSERT,new After(seen::add)));
        Long key=insert.insertWithAutoKey();
        assertEquals(1,seen.size());
        assertEquals(key,seen.get(0).getGeneratedKey());
        assertNull(seen.get(0).getAffectedRows());
    }
    @Test void pojoAutoKeyPathAlsoFiresOnceAndKeepsEntityContext() {
        List<ExecutionContext> seen=new ArrayList<>();
        Row row=new Row();
        PojoInsert<Row> insert=DB.pojo.insertWrapper(Row.class).value(row);
        insert.options(DbOptions.resolve(DbOperation.INSERT,new After(seen::add)));
        assertEquals(1,insert.execute());
        assertEquals(1,seen.size());
        assertEquals(row.id,seen.get(0).getGeneratedKey());
        assertEquals(Row.class,seen.get(0).getEntityType());
        assertNull(seen.get(0).getAffectedRows());
    }
    @Test void batchesFireOnceAfterAllChunksAndPreservePartialResults() {
        List<ExecutionContext> seen=new ArrayList<>();
        TableInsert insert=DB.table.insertWrapper(TABLE);
        insert.options(DbOptions.resolve(DbOperation.INSERT,new After(seen::add)));
        BatchResult result=insert.batch(Arrays.asList(new JSONMap().set("id",11).set("label","new"),
                new JSONMap().set("id",12).set("label","one")),1);
        assertFalse(result.isSuccess());
        assertEquals(1,seen.size());
        assertSame(result,seen.get(0).getBatchResult());
        assertEquals(1,result.knownAffectedRows());
        assertNull(seen.get(0).getWrite());
        assertTrue(seen.get(0).isBatch());
    }
    @Test void emptyBatchDoesNotFire() {
        List<ExecutionContext> seen=new ArrayList<>();
        TableInsert insert=DB.table.insertWrapper(TABLE);
        insert.options(DbOptions.resolve(DbOperation.INSERT,new After(seen::add)));
        insert.batch(Collections.emptyList()).throwIfFailed();
        assertTrue(seen.isEmpty());
    }
}
