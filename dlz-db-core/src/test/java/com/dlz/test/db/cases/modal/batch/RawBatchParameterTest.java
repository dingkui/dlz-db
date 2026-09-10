package com.dlz.test.db.cases.modal.batch;

import com.dlz.db.DB;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.util.NativeSqlUtil;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 漏传参数必须在第一批写入前失败，显式 null 不得继承上一行。 */
class RawBatchParameterTest extends BaseDBTest {
    static final String TABLE="raw_batch_parameters";
    static final String SQL="INSERT INTO "+TABLE+"(id,label,code) VALUES(?,?,?)";
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,code TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
    }
    @Test void missingParameterInLaterBatchDoesNotWriteEarlierRows() {
        assertThrows(DbParameterException.class,()->DB.batch.execute(SQL,Arrays.asList(
                new Object[]{1,"first","keep"},new Object[]{2,"second"}),1));
        assertEquals(0,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void allRowsShortNullRowsAndExtraParametersAreRejected() {
        for(Object[] row:Arrays.asList(new Object[]{1,"short"},null,new Object[0],new Object[]{1,"a","b","extra"}))
            assertThrows(DbParameterException.class,()->DB.batch.execute(SQL,Collections.singletonList(row)));
        assertEquals(0,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void explicitNullIsBoundAsNullRatherThanPreviousValue() {
        assertTrue(DB.batch.execute(SQL,Arrays.asList(new Object[]{1,"first","keep"},new Object[]{2,"second",null})).isSuccess());
        assertEquals("keep",DB.jdbc.selectWrapper("SELECT code FROM "+TABLE+" WHERE id=1").queryStr());
        assertNull(DB.jdbc.selectWrapper("SELECT code FROM "+TABLE+" WHERE id=2").queryStr());
    }
    @Test void quotedAndCommentQuestionMarksDoNotCountAsParameters() {
        assertTrue(DB.batch.execute("INSERT INTO "+TABLE+"(id,label,code) VALUES(?, '?', ?) /* ? */",
                Collections.singletonList(new Object[]{1,"value"})).isSuccess());
        assertEquals("?",DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=1").queryStr());
        assertDoesNotThrow(()->NativeSqlUtil.validateBatchArgs("UPDATE t SET \"?\"=?, x=$$?$$ WHERE data ?? 'key' -- ?",
                Collections.singletonList(new Object[]{1})));
    }
}