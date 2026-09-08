package com.dlz.test.db.cases.page;

import com.dlz.db.DB;
import com.dlz.db.model.Page;
import com.dlz.db.model.ResultMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class PageSizeBoundaryTest extends BaseDBTest {
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS page_size_boundary(id INTEGER PRIMARY KEY)");
        DB.jdbc.execute("DELETE FROM page_size_boundary");
        DB.jdbc.execute("INSERT INTO page_size_boundary VALUES(1),(2),(3)");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM page_size_boundary"); }
    @Test void zeroSizeKeepsAConsistentUnpagedStateWithoutRecursion() {
        Page<String> page = Page.build(1, 0);
        page.setTotal(100).setCurrent(5);
        assertEquals(0, page.getCurrent()); assertEquals(1, page.getPages());
        assertFalse(page.hasNext()); assertFalse(page.hasPrevious());
        page.setSize(2).setCurrent(1);
        assertEquals(50, page.getPages()); assertTrue(page.hasNext());
    }
    @Test void zeroSizeReturnsAllRowsForJdbcSqlAndTableQueries() {
        Page<ResultMap> jdbc = DB.jdbc.selectWrapper("SELECT * FROM page_size_boundary").page(1, 0).queryPage();
        Page<ResultMap> sql = DB.sql.selectWrapper("SELECT * FROM page_size_boundary").page(1, 0).queryPage();
        Page<ResultMap> table = DB.table.selectWrapper("page_size_boundary").setAllowFullQuery(true).page(1, 0).queryPage();
        for (Page<ResultMap> page : java.util.Arrays.asList(jdbc, sql, table)) {
            assertEquals(3, page.getTotal()); assertEquals(3, page.getRecords().size());
            assertFalse(page.hasNext());
        }
    }
    @Test void negativeSizeIsRejectedBeforeChangingExistingState() {
        assertThrows(IllegalArgumentException.class, () -> Page.build(1, -1));
        Page<?> page = Page.build(1, 10);
        assertThrows(IllegalArgumentException.class, () -> page.setSize(Long.MIN_VALUE));
        assertEquals(10, page.getSize()); assertEquals(1, page.getCurrent());
    }
}