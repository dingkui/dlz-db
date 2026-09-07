package com.dlz.test.db.cases.util;
import com.dlz.db.core.ISqlExecutor;
import com.dlz.db.util.SqlUtil;
import com.dlz.db.exception.DbException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;
import org.slf4j.LoggerFactory;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.Level;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import static org.junit.jupiter.api.Assertions.*;
class SqlDiagnosticFailureTest {
    @TempDir Path directory;
    @Test void onlyRealPlaceholdersConsumeParameters() {
        String sql = "SELECT '?', 'it''s ?', \"?\", `?`, [?], $$?$$, ? /* ? */ -- ?\n";
        assertEquals(sql.replace(", ? /*", ", 7 /*"), SqlUtil.getRunSqlByJdbc(sql, 7));
        assertEquals("SELECT NULL", SqlUtil.getRunSqlByJdbc("SELECT ?", (Object)null));
    }
    @Test void diagnosticFailureCannotChangeDatabaseOutcome() throws Exception {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve("log.db"));
        ISqlExecutor executor = () -> ds::getConnection;
        Logger logger = (Logger) LoggerFactory.getLogger("com.dlz.db.util.DbLogUtil");
        Level previous = logger.getLevel(); logger.setLevel(Level.INFO);
        try {
            Integer result = executor.doDb(c -> { c.createStatement().execute("CREATE TABLE t(id INTEGER)"); return 1; },
                    (time,value) -> { throw new IllegalArgumentException("日志格式错误"); });
            assertEquals(1, result);
            SQLException original = new SQLException("数据库原始异常");
            DbException failure = assertThrows(DbException.class, () -> executor.doDb(c -> { throw original; },
                    (time,value) -> { throw new LinkageError("日志依赖错误"); }));
            assertSame(original, failure.getCause());
            try (Connection c = ds.getConnection()) { assertTrue(c.createStatement().execute("SELECT * FROM t")); }
        } finally { logger.setLevel(previous); }
    }
}