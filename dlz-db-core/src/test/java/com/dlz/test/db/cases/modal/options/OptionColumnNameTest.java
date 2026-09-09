package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.internal.condition.Condition;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.mapper.name.INameConverter;
import com.dlz.db.internal.mapper.name.NameConvertCamel;
import com.dlz.db.internal.mapper.name.NameConvertNative;
import com.dlz.db.option.*;
import com.dlz.db.plugin.*;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.db.wrapper.TableUpdate;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 普通列名比较忽略大小写，实际 SQL 保留当前命名策略的输出。 */
class OptionColumnNameTest extends BaseDBTest {
    static final String TABLE = "option_column_case";
    List<DbOptionPlugin> saved;
    INameConverter names;

    @BeforeEach void prepare() {
        saved = DefaultPlugins.snapshot();
        DefaultPlugins.clear();
        names = DbConvertUtil.defaultNameConvert;
        DbConvertUtil.defaultNameConvert = new NameConvertNative();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS " + TABLE
                + "(ID INTEGER PRIMARY KEY,label TEXT,version INTEGER,DELETED INTEGER)");
        DB.jdbc.execute("DELETE FROM " + TABLE);
        DB.jdbc.execute("INSERT INTO " + TABLE + " VALUES(1,'normal',4,0),(2,'removed',4,1)");
    }

    @AfterEach void restore() {
        DbConvertUtil.defaultNameConvert = names;
        DefaultPlugins.clear();
        saved.forEach(DefaultPlugins::register);
    }

    @Test void explicitDeletedConditionWinsInEitherCase() {
        for (String ruleColumn : Arrays.asList("deleted", "DELETED")) {
            DefaultPlugins.clear();
            DefaultPlugins.register(LogicDeletePlugin.of(context -> new LogicDeletePlugin.Rule(ruleColumn,0,1)));
            for (String column : Arrays.asList("deleted", "DELETED")) {
                assertEquals(1, DB.table.selectWrapper(TABLE).eq(column,1).count());
            }
            assertEquals(1, DB.table.selectWrapper(TABLE).count());
        }
    }

    @Test void uppercasePrimaryKeyIsRecognizedWithoutRewritingSql() {
        DefaultPlugins.register(OptimisticLockPlugin.of(context -> new OptimisticLockPlugin.Rule("version")));
        TableUpdate update = DB.table.updateWrapper(TABLE).set("label","changed").set("version",4).eq("ID",1);
        JdbcItem preview = update.jdbcSql();
        assertTrue(preview.sql.contains("ID ="), preview.sql);
        assertEquals(1, update.execute());
        assertEquals(5, DB.jdbc.selectWrapper("SELECT version FROM " + TABLE + " WHERE ID=1").queryLong());
        assertThrows(RuntimeException.class, update::execute);
    }

    @Test void normalizationDoesNotTurnOrRangeOrRawSqlIntoPrimaryKeyEvidence() {
        DefaultPlugins.register(OptimisticLockPlugin.of(context -> new OptimisticLockPlugin.Rule("version")));
        assertThrows(RuntimeException.class, () -> DB.table.updateWrapper(TABLE).set("label","bad").set("version",4)
                .ors(or -> or.eq("ID",1).eq("ID",2)).execute());
        assertThrows(RuntimeException.class, () -> DB.table.updateWrapper(TABLE).set("label","bad").set("version",4)
                .ge("ID",1).execute());
        assertThrows(RuntimeException.class, () -> DB.table.updateWrapper(TABLE).set("label","bad").set("version",4)
                .sql("ID = #{id}",new JSONMap("id",1)).execute());
        assertEquals(4, DB.jdbc.selectWrapper("SELECT version FROM " + TABLE + " WHERE ID=1").queryLong());
    }

    @Test void defaultCamelConversionStillUsesDatabaseColumnNames() {
        DbConvertUtil.defaultNameConvert = new NameConvertCamel();
        Condition condition = Condition.where().eq("orderId",1);
        assertEquals(Collections.singleton("order_id"), condition.getColumns());
        assertEquals(Collections.singleton("order_id"), condition.getEqualityColumns());
    }

    @Test void quotedIdentifiersAreNotFoldedIntoOrdinaryColumnNames() {
        Condition condition = Condition.where();
        condition.addChildren(new Condition((String)null).setRunSql("\"DELETED\" = 1"));
        assertEquals(Collections.singleton("\"DELETED\""), condition.getColumns());
        assertTrue(condition.getEqualityColumns().isEmpty());
    }
}