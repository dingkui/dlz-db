package com.dlz.test.db.cases.convertor;

import com.dlz.db.DB;
import com.dlz.db.exception.DbException;
import com.dlz.db.internal.holder.SqlRunThreadHolder;
import com.dlz.db.model.ResultMap;
import com.dlz.db.option.*;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.entity.SysSql;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.jupiter.api.Assertions.*;

class QueryConvertOptionTest extends BaseDBTest {
    @Test void interleavedQueriesKeepTheirOwnOptionsAcrossRepeatedExecutions() {
        Object previous = SqlRunThreadHolder.HOLDER_ConvertorToFieldName.get();
        com.dlz.db.wrapper.JdbcSelect a = DB.jdbc.selectWrapper("SELECT 1 AS some_name").convertNative();
        com.dlz.db.wrapper.SqlQuery b = DB.sql.selectWrapper("SELECT 2 AS some_name");
        assertSame(previous, SqlRunThreadHolder.HOLDER_ConvertorToFieldName.get());
        assertTrue(b.queryOne().containsKey("someName"));
        assertNull(SqlRunThreadHolder.HOLDER_ConvertorToFieldName.get());
        assertTrue(a.queryOne().containsKey("some_name"));
        assertTrue(a.queryOne().containsKey("some_name"));
        assertTrue(b.queryOne().containsKey("someName"));
        a.convert(null);
        assertTrue(a.queryOne().containsKey("someName"));
    }

    @Test void nestedQueriesAndCaughtFailuresRestoreTheOuterConverter() {
        AtomicBoolean entered = new AtomicBoolean();
        ResultMap row = DB.jdbc.selectWrapper("SELECT 1 AS first_name, 2 AS last_name")
                .convert(column -> {
                    if (entered.compareAndSet(false, true)) {
                        assertTrue(DB.jdbc.selectWrapper("SELECT 3 AS inner_name").queryOne().containsKey("innerName"));
                        assertThrows(DbException.class, () -> DB.jdbc.selectWrapper("SELECT FROM broken").convertNative().queryOne());
                    }
                    return "outer_" + column;
                }).queryOne();
        assertTrue(row.containsKey("outer_first_name"));
        assertTrue(row.containsKey("outer_last_name"));
        assertNull(SqlRunThreadHolder.HOLDER_ConvertorToFieldName.get());
        assertTrue(DB.jdbc.selectWrapper("SELECT 4 AS next_name").queryOne().containsKey("nextName"));
    }

    @Test void allQueryFamiliesAcceptTheSameOption() {
        DB.jdbc.execute("INSERT INTO sys_sql(id,sql_key,deleted) VALUES(998877,'option',0)");
        try {
            ConvertOption option = new ConvertOption(column -> "mapped_" + column.toLowerCase(java.util.Locale.ROOT));
            assertTrue(DB.table.selectWrapper("sys_sql").eq("id",998877).options(option).queryOne().containsKey("mapped_sql_key"));
            assertTrue(DB.pojo.selectWrapper(SysSql.class).eq("id",998877).options(option).queryOne().containsKey("mapped_sql_key"));
            assertTrue(DB.sql.selectWrapper("SELECT sql_key FROM sys_sql WHERE id=998877").options(option).queryOne().containsKey("mapped_sql_key"));
            assertTrue(DB.jdbc.selectWrapper("SELECT sql_key FROM sys_sql WHERE id=?",998877).options(option).queryPage(1).getRecords().get(0).containsKey("mapped_sql_key"));
            assertThrows(RuntimeException.class, () -> DbOptions.resolve(DbOperation.UPDATE, option));
        } finally { DB.jdbc.execute("DELETE FROM sys_sql WHERE id=998877"); }
    }

    @Test void converterFailureDoesNotLeakIntoTheNextQuery() {
        assertThrows(DbException.class, () -> DB.jdbc.selectWrapper("SELECT 1 AS n")
                .convert(column -> { throw new IllegalStateException("转换失败"); }).queryOne());
        assertNull(SqlRunThreadHolder.HOLDER_ConvertorToFieldName.get());
        assertEquals(2, DB.jdbc.selectWrapper("SELECT 2").queryInt());
    }
}