package com.dlz.test.db.cases.util;
import com.dlz.db.DB;
import com.dlz.db.util.SqlUtil;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CountSqlRegressionTest extends BaseDBTest {
    @BeforeEach void data() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS count_shape(id INTEGER, label TEXT)");
        DB.jdbc.execute("DELETE FROM count_shape");
        DB.jdbc.execute("INSERT INTO count_shape VALUES(1,'a'),(2,'a'),(3,'b')");
    }
    @Test void countsQueryRowsIncludingDistinctGroupsAndUnion() {
        assertEquals(3, DB.jdbc.selectWrapper("SELECT * FROM count_shape").count());
        assertEquals(2, DB.jdbc.selectWrapper("SELECT DISTINCT label FROM count_shape").count());
        assertEquals(1, DB.jdbc.selectWrapper("SELECT label,COUNT(*) AS n FROM count_shape GROUP BY label HAVING COUNT(*)>1").count());
        assertEquals(2, DB.jdbc.selectWrapper("SELECT label FROM count_shape UNION SELECT label FROM count_shape").count());
        assertEquals(6, DB.jdbc.selectWrapper("SELECT label FROM count_shape UNION ALL SELECT label FROM count_shape").count());
    }
    @Test void keepsProjectionParametersAndSubqueries() {
        assertEquals(2, DB.jdbc.selectWrapper("SELECT ? AS tag FROM count_shape WHERE id>?", "x",1).count());
        assertEquals(3, DB.jdbc.selectWrapper("SELECT (SELECT MAX(id) FROM count_shape) AS n FROM count_shape").count());
        assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM count_shape").count());
        assertEquals(1, DB.jdbc.selectWrapper("SELECT 1").count());
    }
    @Test void handlesOrderingLimitsCteAndTrailingComment() {
        assertEquals(3, DB.jdbc.selectWrapper("SELECT * FROM count_shape ORDER BY id DESC; -- end").count());
        assertEquals(2, DB.jdbc.selectWrapper("SELECT * FROM count_shape ORDER BY id DESC LIMIT ?",2).count());
        assertEquals(2, DB.sql.selectWrapper("WITH c AS (SELECT * FROM count_shape WHERE id>#{id}) SELECT * FROM c").addPara("id",1).count());
        assertEquals(3, DB.jdbc.selectWrapper("WITH RECURSIVE c(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM c WHERE n<3) SELECT n FROM c").count());
    }
    @Test void refusesUnsafeAutomaticRewrites() {
        assertThrows(Exception.class, () -> SqlUtil.getCntSql("SELECT * FROM count_shape FOR UPDATE"));
        assertThrows(Exception.class, () -> SqlUtil.getCntSql("SELECT * FROM count_shape ORDER BY CASE WHEN ? THEN id END"));
        assertThrows(Exception.class, () -> SqlUtil.getCntSql("SELECT 1; DELETE FROM count_shape"));
    }
    @Test void explicitTotalSkipsAutomaticCountAndPreservesPageData() {
        long total = DB.jdbc.selectWrapper("SELECT COUNT(*) FROM count_shape").queryLong();
        com.dlz.db.model.Page<com.dlz.db.model.ResultMap> page = DB.jdbc.selectWrapper("SELECT * FROM count_shape ORDER BY id").page(1,2).queryPage(total);
        assertEquals(3, page.getTotal()); assertEquals(2, page.getRecords().size());
        assertEquals(1, page.getRecords().get(0).getInt("id"));
        // 总数为零时不查询列表，故不会执行这个不存在的表。
        assertTrue(DB.jdbc.selectWrapper("SELECT * FROM absent_table").page(1,2).queryPage(0).getRecords().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> DB.jdbc.selectWrapper("SELECT 1").queryPage(-1));
    }}