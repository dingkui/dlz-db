package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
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

class WriteValidationPipelineTest extends BaseDBTest {
    static final String TABLE="write_validation_case";
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,note TEXT,deleted INTEGER DEFAULT 0)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'old','old-note',0),(2,'old','old-note',0)");
    }
    static class Check implements DbOption, WriteValidationPoint {
        final String name; final int order; final Consumer<FieldContext> check;
        Check(String name,int order,Consumer<FieldContext> check) {this.name=name;this.order=order;this.check=check;}
        public String key() {return name;}
        public int order() {return order;}
        public void validateWrite(FieldContext context) {check.accept(context);}
    }
    Check check(Consumer<FieldContext> consumer) {return new Check("check",0,consumer);}
    String label(int id) {return DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=?",id).queryStr();}

    @Test void replacementCannotHideIllegalOriginalInput() {
        Check check=check(context->{
            assertEquals("client",context.getInputValues().get("note"));
            assertEquals("server",context.getWriteValues().get("note"));
            throw new IllegalStateException("拒绝原始输入");
        });
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","changed").set("note","client").eq("id",1)
                .options(DbOptions.resolve(DbOperation.UPDATE,
                        new FieldContributionPipelineTest.Fill("fill","note","server",true),check));
        assertThrows(RuntimeException.class,update::execute);
        assertEquals("old",label(1));
    }
    @Test void ignoredNullRemainsVisibleAsInputButIsAbsentFromWriteValues() {
        List<FieldContext> seen=new ArrayList<>();
        DB.table.updateWrapper(TABLE).set("label","changed").set("note",null).eq("id",1)
                .options(DbOptions.resolve(DbOperation.UPDATE,check(seen::add))).execute();
        FieldContext context=seen.get(0);
        assertTrue(context.getInputValues().containsKey("note"));
        assertFalse(context.getWriteValues().containsKey("note"));
        assertThrows(UnsupportedOperationException.class,()->context.getWriteSources().clear());
    }
    @Test void logicalAndPhysicalDeletesValidateOnceWithTheirActualWriteShape() {
        List<FieldContext> seen=new ArrayList<>();
        Check check=check(seen::add);
        DB.table.deleteWrapper(TABLE).eq("id",1)
                .options(DbOptions.resolve(DbOperation.DELETE,new LogicDeleteOption("deleted"),check)).execute();
        DB.table.deleteWrapper(TABLE).eq("id",2)
                .options(DbOptions.resolve(DbOperation.DELETE,DeleteOption.PHYSICAL,check)).execute();
        assertEquals(2,seen.size());
        assertEquals(DbOperation.DELETE,seen.get(0).getOperation());
        assertEquals(DbOperation.UPDATE,seen.get(0).getSqlOperation());
        assertEquals(1,seen.get(0).getWriteValues().get("deleted"));
        assertEquals(DbOperation.DELETE,seen.get(1).getSqlOperation());
        assertTrue(seen.get(1).getWriteValues().isEmpty());
    }
    @Test void physicalDeleteCanBeRejectedBeforeSql() {
        TableDelete delete=DB.table.deleteWrapper(TABLE).eq("id",1)
                .options(DbOptions.resolve(DbOperation.DELETE,DeleteOption.PHYSICAL,check(context->{
                    throw new IllegalStateException("禁止删除");
                })));
        assertThrows(RuntimeException.class,delete::execute);
        assertEquals("old",label(1));
    }
    @Test void lastBatchRowRejectionPreventsEarlierChunksFromWriting() {
        TableUpdate update=DB.table.updateWrapper(TABLE).options(DbOptions.resolve(DbOperation.UPDATE,check(context->{
            if (((Number)context.getInputValues().get("id")).intValue()==2) throw new IllegalStateException("拒绝第二行");
        })));
        assertThrows(IllegalStateException.class,()->update.batch(Arrays.asList(
                new JSONMap().set("id",1).set("label","changed"),new JSONMap().set("id",2).set("label","changed")),1));
        assertEquals("old",label(1));assertEquals("old",label(2));
    }
    @Test void batchValidationSeesFixedColumnNullsAndTheirSource() {
        List<FieldContext> seen=new ArrayList<>();
        TableUpdate update=DB.table.updateWrapper(TABLE).options(DbOptions.resolve(DbOperation.UPDATE,check(seen::add)));
        update.batch(Arrays.asList(new JSONMap().set("id",1).set("label","changed"),
                new JSONMap().set("id",2).set("label","changed").set("note","explicit")),1).throwIfFailed();
        assertEquals(2,seen.size());
        assertTrue(seen.get(0).getWriteValues().containsKey("note"));
        assertNull(seen.get(0).getWriteValues().get("note"));
        assertEquals(FieldSource.IMPLICIT_NULL,seen.get(0).getWriteSources().get("note"));
        assertEquals(FieldSource.EXPLICIT,seen.get(1).getWriteSources().get("note"));
        assertTrue(seen.stream().allMatch(FieldContext::isBatch));
    }
    @Test void validationChainRunsInOrderAndStopsOnRejection() {
        List<Integer> calls=new ArrayList<>();
        Check late=new Check("late",10,context->calls.add(10));
        Check first=new Check("first",-10,context->{calls.add(-10);throw new IllegalStateException("拒绝");});
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","changed").eq("id",1)
                .options(DbOptions.resolve(DbOperation.UPDATE,late,first));
        assertThrows(RuntimeException.class,update::execute);
        assertEquals(Collections.singletonList(-10),calls);
        assertEquals("old",label(1));
    }
    @Test void autoKeyInsertIsCheckedBeforeWriting() {
        TableInsert insert=DB.table.insertWrapper(TABLE).value("label","new");
        insert.options(DbOptions.resolve(DbOperation.INSERT,check(context->{throw new IllegalStateException("禁止插入");})));
        assertThrows(RuntimeException.class,insert::insertWithAutoKey);
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void rawSqlRejectsExplicitStructuredPolicyInsteadOfIgnoringIt() {
        SqlExecute update=DB.sql.executeWrapper("UPDATE "+TABLE+" SET label='changed'",Collections.emptyMap());
        update.options(DbOptions.resolve(DbOperation.UPDATE,check(context->fail("不应执行未接线策略"))));
        assertThrows(com.dlz.db.exception.DbParameterException.class,update::execute);
        assertEquals("old",label(1));
    }
}
