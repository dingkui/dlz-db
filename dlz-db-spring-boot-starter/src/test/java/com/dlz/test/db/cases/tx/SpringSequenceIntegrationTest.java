package com.dlz.test.db.cases.tx;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.exception.DbException;
import com.dlz.db.internal.SegmentIdGenerator;
import com.dlz.test.config.BaseDBTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class SpringSequenceIntegrationTest extends BaseDBTest {
    private static final String SOURCE = "spring-sequence";
    @TempDir Path directory;
    SQLiteDataSource raw;
    TransactionTemplate transaction;

    @BeforeEach void initialize() {
        raw = new SQLiteDataSource();
        String url = "jdbc:sqlite:" + directory.resolve("sequence.db");
        raw.setUrl(url);
        new JdbcTemplate(raw).execute("CREATE TABLE spring_sequence(id INTEGER PRIMARY KEY)");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(raw));
        DataSourceProperty p = new DataSourceProperty();
        p.setName(SOURCE); p.setUrl(url);
        DB.ds.setDataSource(p);
        DB.ds.use(SOURCE, () -> DB.ds.getCurrentConfig().setDataSource(new TransactionAwareDataSourceProxy(raw)));
    }

    @AfterEach void close() { DB.ds.removeDataSource(SOURCE); }

    @Test void externalSpringTransactionIsDetectedThroughTheProxy() {
        transaction.execute(status -> {
            new JdbcTemplate(raw).update("INSERT INTO spring_sequence VALUES(50)");
            DB.ds.use(SOURCE, () -> {
                DbException error = assertThrows(DbException.class,
                        () -> new SegmentIdGenerator(10).nextId("spring_sequence", 1));
                assertTrue(error.getMessage().contains("事务外"));
            });
            status.setRollbackOnly();
            return null;
        });
        assertEquals(0, new JdbcTemplate(raw).queryForObject("SELECT COUNT(*) FROM spring_sequence", Integer.class));
    }

    @TableName("spring_sequence") public static class Entity {
        @TableId(type = IdType.SEQ) public Long id;
    }

    @Test void preparedIdsWorkInsideAnExternalSpringTransaction() {
        DB.ds.use(SOURCE, () -> {
            Entity entity = DB.pojo.prepareId(new Entity());
            transaction.execute(status -> {
                DB.pojo.insert(entity);
                return null;
            });
            assertEquals(1, new JdbcTemplate(raw).queryForObject("SELECT COUNT(*) FROM spring_sequence", Integer.class));
        });
    }
}
