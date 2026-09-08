package com.dlz.test.db.cases.id_strategy;

import com.dlz.db.DB;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.internal.SegmentIdGenerator;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** 单号与不同大小批次在补段边界混合执行。 */
class SegmentAllocationTest extends BaseDBTest {
    @TempDir Path directory;
    private static final String SOURCE = "segment-allocation";

    @BeforeEach void initialize() {
        DataSourceProperty p = new DataSourceProperty();
        p.setName(SOURCE);
        p.setUrl("jdbc:sqlite:" + directory.resolve("sequence.db"));
        p.setDriverClassName("org.sqlite.JDBC");
        p.setMinIdle(0);
        p.setMaxPoolSize(4);
        DB.ds.setDataSource(p);
        DB.ds.use(SOURCE, () -> DB.jdbc.execute("CREATE TABLE orders(id INTEGER PRIMARY KEY)"));
    }

    @AfterEach void close() { DB.ds.removeDataSource(SOURCE); }

    @Test void firstLargeBatchReservesOnlyOneSegment() {
        DB.ds.use(SOURCE, () -> {
            SegmentIdGenerator generator = new SegmentIdGenerator(1000);
            assertEquals(2000, generator.nextId("orders", 2000));
            assertEquals(2000, DB.jdbc.selectWrapper("SELECT id FROM sys_seq WHERE k='orders'").queryLong());
        });
    }

    @Test void mixedConcurrentBatchesNeverOverlap() throws Exception {
        SegmentIdGenerator generator = new SegmentIdGenerator(1000);
        ExecutorService executor = Executors.newFixedThreadPool(8);
        List<Future<List<long[]>>> tasks = new ArrayList<>();
        int[] sizes = {1, 2, 499, 999, 1000, 1001, 2000};
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (int worker = 0; worker < 8; worker++) {
                final int offset = worker;
                tasks.add(executor.submit(() -> {
                    start.await();
                    return DB.ds.use(SOURCE, () -> {
                        List<long[]> ranges = new ArrayList<>();
                        for (int i = 0; i < 128; i++) {
                            int size = sizes[(i + offset) % sizes.length];
                            long end = generator.nextId("orders", size);
                            ranges.add(new long[]{end - size + 1, end});
                        }
                        return ranges;
                    });
                }));
            }
            start.countDown();
            List<long[]> ranges = new ArrayList<>();
            for (Future<List<long[]>> task : tasks) ranges.addAll(task.get(30, TimeUnit.SECONDS));
            ranges.sort(Comparator.comparingLong(range -> range[0]));
            assertEquals(1024, ranges.size());
            long previous = 0;
            for (long[] range : ranges) {
                assertEquals(previous + 1, range[0], "单实例拼接后的批次应连续且不重叠");
                previous = range[1];
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test void invalidSizesFailBeforeAccessingDatabase() {
        assertThrows(IllegalArgumentException.class, () -> new SegmentIdGenerator(0));
        assertThrows(IllegalArgumentException.class, () -> new SegmentIdGenerator(-1));
        SegmentIdGenerator generator = new SegmentIdGenerator(10);
        assertThrows(IllegalArgumentException.class, () -> generator.nextId("orders", 0));
        assertThrows(IllegalArgumentException.class, () -> generator.nextId("orders", -1));
        assertThrows(IllegalArgumentException.class, () -> generator.nextId("orders", 1L + Integer.MAX_VALUE));
    }
}
