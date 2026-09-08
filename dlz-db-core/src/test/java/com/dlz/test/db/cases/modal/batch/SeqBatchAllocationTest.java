package com.dlz.test.db.cases.modal.batch;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class SeqBatchAllocationTest extends BaseDBTest {
    @TableName("seq_batch_allocation") public static class Entity {
        @TableId(type = IdType.SEQ) public Long id;
        public String label = "value";
    }
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS seq_batch_allocation(id INTEGER PRIMARY KEY,label TEXT)");
        DB.jdbc.execute("DELETE FROM seq_batch_allocation");
    }
    @AfterEach void clean() { DB.jdbc.execute("DELETE FROM seq_batch_allocation"); }

    @Test void nextBatchDoesNotReuseIdsFromThePreviousBatch() {
        Entity a = new Entity(), b = new Entity(), c = new Entity();
        DB.batch.insert(Arrays.asList(a, b)).throwIfFailed();
        DB.batch.insert(Collections.singletonList(c)).throwIfFailed();
        assertEquals(a.id + 1, b.id.longValue());
        assertEquals(b.id + 1, c.id.longValue());
        assertEquals(3, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM seq_batch_allocation").queryLong());
    }

    @Test void chunkedInsertAcrossSegmentBoundariesKeepsIdsUniqueAndOrdered() {
        List<Entity> rows = new ArrayList<>();
        for (int i = 0; i < 2003; i++) rows.add(new Entity());
        DB.batch.insert(rows, 777).throwIfFailed();
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            assertTrue(ids.add(rows.get(i).id));
            if (i > 0) assertEquals(rows.get(i - 1).id + 1, rows.get(i).id.longValue());
        }
        Entity next = new Entity();
        DB.batch.insert(Collections.singletonList(next)).throwIfFailed();
        assertEquals(rows.get(rows.size() - 1).id + 1, next.id.longValue());
        assertEquals(2004, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM seq_batch_allocation").queryLong());
    }
}