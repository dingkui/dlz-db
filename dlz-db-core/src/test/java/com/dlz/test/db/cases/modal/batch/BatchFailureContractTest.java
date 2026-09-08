package com.dlz.test.db.cases.modal.batch;

import com.dlz.db.DB;
import com.dlz.db.core.ISqlExecutor;
import com.dlz.db.core.jdbc.JdbcSqlExecutor;
import com.dlz.db.exception.*;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.model.*;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.lang.reflect.Field;
import java.sql.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class BatchFailureContractTest extends BaseDBTest {
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS batch_failure_case(id INTEGER PRIMARY KEY)");
        DB.jdbc.execute("DELETE FROM batch_failure_case");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM batch_failure_case"); }
    private List<Object[]> duplicates() { return Arrays.asList(new Object[]{1},new Object[]{1}); }

    @Test void explicitFailureCheckRollsBackTheWholeTransaction() {
        assertThrows(DbException.class, () -> DB.tx.run(() ->
                DB.batch.execute("INSERT INTO batch_failure_case VALUES(?)", duplicates()).throwIfFailed()));
        assertEquals(0,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM batch_failure_case").queryLong());
    }
    @Test void unknownFailureDoesNotInventAnExactRow() {
        BatchResult result=BatchResult.builder(5,5).failed(0,new SQLException("连接失败")).build();
        assertFalse(result.isSuccess());
        assertTrue(result.failedPositions().isEmpty());
        assertEquals(Collections.singletonList(0),result.failedBatchStarts());
        assertThrows(BatchException.class,result::throwIfFailed);
    }
    @Test void jdbcPartialCountsRetainSuccessfulWorkAndLocateStoppedCommand() {
        BatchUpdateException jdbc=new BatchUpdateException("失败",null,0,new int[]{2});
        BatchResult result=BatchResult.builder(6,3).completed(0,new int[]{1,0,Statement.SUCCESS_NO_INFO})
                .failed(3,new DbException("包装",1001,jdbc)).build();
        assertEquals(BatchStatus.PARTIAL_FAILURE,result.status());
        assertEquals(3,result.knownAffectedRows()); assertEquals(1,result.unknownAffectedRows());
        assertEquals(Collections.singletonList(4),result.failedPositions());
        assertEquals(Collections.singletonList(3),result.failedBatchStarts());
        BatchResult continued=BatchResult.builder(3,3)
                .failed(0,new BatchUpdateException("继续执行",null,0,new int[]{1,Statement.EXECUTE_FAILED,1})).build();
        assertEquals(Collections.singletonList(1),continued.failedPositions());
        assertEquals(2,continued.knownAffectedRows());
    }
    @Test void errorsEscapeBatchAndTriggerRollback() throws Exception {
        Field executorField=DBHolder.class.getDeclaredField("sqlExecutor"); executorField.setAccessible(true);
        ISqlExecutor original=(ISqlExecutor)executorField.get(null);
        AssertionError failure=new AssertionError("批执行故障");
        try {
            executorField.set(null,new JdbcSqlExecutor() {
                @Override public int[] batch(String sql,List<Object[]> args) { throw failure; }
            });
            assertSame(failure,assertThrows(AssertionError.class,() -> DB.tx.run(() -> {
                DB.jdbc.execute("INSERT INTO batch_failure_case VALUES(5)");
                DB.batch.execute("INSERT INTO batch_failure_case VALUES(?)",duplicates());
            })));
        } finally { executorField.set(null,original); }
        assertEquals(0,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM batch_failure_case").queryLong());
    }
}