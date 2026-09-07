package com.dlz.test.db.cases.util;
import com.dlz.db.DB;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CteEntryTest extends BaseDBTest {
    @Test void directCteAndCommentsExecute() {
        assertEquals(7L, DB.sql.selectWrapper("-- 入口说明\nWITH c AS (SELECT #{id} AS id)\nSELECT id FROM c").addPara("id",7).queryLong());
        assertEquals(1L, DB.sql.selectWrapper("/* 说明 */ SELECT\n1").queryLong());
    }
    @Test void recursiveAndRegisteredCteExecute() {
        String sql = "WITH RECURSIVE c(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM c WHERE n<3) SELECT SUM(n) FROM c";
        assertEquals(6L, DB.sql.selectWrapper(sql).queryLong());
        SqlHolder.addSqlSetting("key.test.cte", sql, true);
        assertEquals(6L, DB.sql.selectWrapper("key.test.cte").queryLong());
    }
    @Test void recognizesWholeKeywordWithoutAcceptingInvalidKeys() {
        assertThrows(Exception.class, () -> SqlHolder.getSql("selection"));
        assertThrows(Exception.class, () -> SqlHolder.getSql("withdraw"));
        assertThrows(Exception.class, () -> SqlHolder.getSql("missing.key"));
        assertEquals("select\n1", SqlHolder.getSql("select\n1"));
    }
}