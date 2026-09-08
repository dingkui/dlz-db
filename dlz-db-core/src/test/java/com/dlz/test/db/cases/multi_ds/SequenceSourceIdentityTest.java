package com.dlz.test.db.cases.multi_ds;

import com.dlz.db.DB;
import com.dlz.db.core.ds.*;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import java.nio.file.Path;
import java.sql.*;
import static org.junit.jupiter.api.Assertions.*;

class SequenceSourceIdentityTest extends BaseDBTest {
    @TempDir Path directory;
    private DataSourceProperty property(String file) {
        DataSourceProperty p = new DataSourceProperty(); p.setName("seq-source-test");
        p.setUrl("jdbc:sqlite:" + directory.resolve(file)); p.setDriverClassName("org.sqlite.JDBC");
        p.setMinIdle(0); p.setMaxPoolSize(2); return p;
    }
    private SQLiteDataSource initialize(String file, long max) throws Exception {
        SQLiteDataSource ds = new SQLiteDataSource(); ds.setUrl("jdbc:sqlite:" + directory.resolve(file));
        try (Connection c = ds.getConnection(); Statement statement = c.createStatement()) {
            statement.execute("CREATE TABLE source_seq(id INTEGER PRIMARY KEY)");
            if (max > 0) statement.execute("INSERT INTO source_seq VALUES(" + max + ")");
        }
        return ds;
    }
    @AfterEach void close() { DB.ds.removeDataSource("seq-source-test"); }

    @Test void replacingARegisteredNameDoesNotReuseTheOldSegment() throws Exception {
        initialize("a.db", 0); initialize("b.db", 5000);
        DB.ds.setDataSource(property("a.db"));
        assertEquals(1L, DB.ds.use("seq-source-test", () -> DBHolder.sequence("source_seq")));
        DB.ds.setDataSource(property("b.db"));
        DB.ds.use("seq-source-test", () -> {
            long id = DBHolder.sequence("source_seq"); assertEquals(5001, id);
            DB.jdbc.execute("INSERT INTO source_seq VALUES(?)", id);
            assertEquals(5002, DBHolder.sequence("source_seq")); return null;
        });
    }

    @Test void replacingTheSourceInsideTheSameConfigAlsoGetsANewSegment() throws Exception {
        initialize("a.db", 0); SQLiteDataSource replacement = initialize("b.db", 7000);
        DB.ds.setDataSource(property("a.db"));
        DB.ds.use("seq-source-test", () -> {
            assertEquals(1, DBHolder.sequence("source_seq"));
            DataSourceConfig config = DB.ds.getCurrentConfig();
            assertDoesNotThrow(config::close); config.setDataSource(replacement);
            assertEquals(7001, DBHolder.sequence("source_seq")); return null;
        });
    }

    @Test void closingAndReopeningDiscardsUnusedIdsWithoutReissuingThem() throws Exception {
        initialize("a.db", 0); DB.ds.setDataSource(property("a.db"));
        DB.ds.use("seq-source-test", () -> {
            long first = DBHolder.sequence("source_seq");
            long reserved = DB.jdbc.selectWrapper("SELECT id FROM sys_seq WHERE k='source_seq'").queryLong();
            assertDoesNotThrow(DB.ds.getCurrentConfig()::close);
            long next = DBHolder.sequence("source_seq");
            assertTrue(next > first); assertEquals(reserved + 1, next); return null;
        });
    }
}