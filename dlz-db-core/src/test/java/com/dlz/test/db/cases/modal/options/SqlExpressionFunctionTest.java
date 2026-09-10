package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.UpdateFieldPoint;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.DbOptionPlugin;
import com.dlz.db.wrapper.*;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** sql: 是开发者提供的数据库表达式，不经过 Bean 命名转换。 */
class SqlExpressionFunctionTest extends BaseDBTest {
    static final String TABLE="sql_expression_functions";
    List<DbOptionPlugin> saved;
    @TableName(TABLE) public static class Row {@TableId(type=IdType.INPUT) public Long id; public String label;}
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,n INTEGER,label TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,4,'old')");
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    String label(long id) {return DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=?",id).queryStr();}
    @Test void nestedFunctionsExecuteWithoutChangingFunctionNames() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","sql:UPPER(COALESCE(label, 'fallback'))").eq("id",1);
        assertTrue(update.jdbcSql().sql.contains("UPPER(COALESCE(label, 'fallback'))"));
        assertEquals(1,update.execute());assertEquals("OLD",label(1));
    }
    @Test void insertSupportsFunctionsAndPreservesLiteralSpaces() {
        TableInsert insert=DB.table.insertWrapper(TABLE).value("id",2).value("n",3)
                .value("label","sql:printf('%s  %s', 'Hello', 'World')");
        insert.execute();assertEquals("Hello  World",label(2));
    }
    @Test void literalCaseQuotesAndSemicolonRemainData() {
        DB.table.updateWrapper(TABLE).set("label","sql:COALESCE(NULL, 'MiXeD  Value; It''s OK')").eq("id",1).execute();
        assertEquals("MiXeD  Value; It's OK",label(1));
    }
    @Test void quotedColumnsAndColumnArithmeticStillWork() {
        DB.table.updateWrapper(TABLE).set("label","sql:UPPER(\"label\")").set("n","sql:n + 1").eq("id",1).execute();
        assertEquals("OLD",label(1));
        assertEquals(5,DB.jdbc.selectWrapper("SELECT n FROM "+TABLE+" WHERE id=1").queryLong());
    }
    @Test void sequenceAndDialectExpressionsArePassedThroughDuringPreview() {
        for(String expression:Arrays.asList("nextval('OrderSeq')","MySeq.NEXTVAL","CURRENT_TIMESTAMP","CASE WHEN n > 0 THEN 'Yes' ELSE 'No' END")) {
            String sql=DB.table.updateWrapper(TABLE).set("label","sql:"+expression).eq("id",1).jdbcSql().sql;
            assertTrue(sql.contains("label="+expression),sql);
        }
        assertEquals("old",label(1));
    }
    static class Fill implements DbOption,UpdateFieldPoint {
        public FieldContribution contributeUpdateFields(FieldContext context) {
            return new FieldContribution(Collections.singletonList(new FieldValue("label","sql:UPPER(label)",true)));
        }
    }
    @Test void customOptionCanContributeAnExpressionForSingleWrites() {
        DefaultPlugins.register(DbOptionPlugin.of(new Fill()));
        DB.table.updateWrapper(TABLE).set("n",8).eq("id",1).execute();
        assertEquals("OLD",label(1));
    }
    @Test void pojoSetSqlUsesTheSameFunctionPath() {
        DB.pojo.updateWrapper(Row.class).setSql("label = upper(label)").eq("id",1).execute();
        assertEquals("OLD",label(1));
    }
    @Test void commentsAreRejectedBeforeAnyRowIsWritten() {
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(2,4,'other')");
        for(String expression:Arrays.asList("UPPER(label) -- comment\n", "UPPER(/* comment */ label)",
                "UPPER(label) # comment", "UPPER(label) /*! comment */", "/* only comment */")) {
            assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","sql:"+expression).eq("id",1).execute());
            assertThrows(RuntimeException.class,()->DB.table.insertWrapper(TABLE).value("id",3).value("label","sql:"+expression).execute());
        }
        assertEquals("old",label(1));assertEquals("other",label(2));
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void commentSymbolsInsideLiteralsRemainData() {
        DB.table.updateWrapper(TABLE).set("label","sql:COALESCE(NULL, 'a--b /*text*/ #text')").eq("id",1).execute();
        assertEquals("a--b /*text*/ #text",label(1));
        for(String expression:Arrays.asList("UPPER(#{name})", "$$-- /* #$$", "q'[-- /* #]'", "\"a--b\""))
            assertEquals(expression,com.dlz.db.util.DbConvertUtil.requireSqlExpression(expression));
    }
    @Test void emptyExpressionsAndMultipleStatementsAreRejected() {
        for(String expression:Arrays.asList("", "  ", "upper(label); DELETE FROM "+TABLE))
            assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","sql:"+expression).eq("id",1).execute());
        assertEquals("old",label(1));
    }
    @Test void inAndNotInRejectCommentsAndInvalidExpressions() {
        for(String expression:Arrays.asList("SELECT id FROM "+TABLE+" /* comment */",
                "SELECT id FROM "+TABLE+" -- comment\n", "SELECT id FROM "+TABLE+" # comment",
                "SELECT 1; SELECT 2", "  ")) {
            assertThrows(RuntimeException.class,()->DB.table.selectWrapper(TABLE).in("id","sql:"+expression).queryList());
            assertThrows(RuntimeException.class,()->DB.table.selectWrapper(TABLE).notIn("id","sql:"+expression).queryList());
            assertThrows(RuntimeException.class,()->DB.table.updateWrapper(TABLE).set("label","changed").in("id","sql:"+expression).execute());
        }
        assertEquals("old",label(1));
    }
    @Test void inSubqueryFunctionsAndLiteralCommentSymbolsStillExecute() {
        assertEquals(1,DB.table.selectWrapper(TABLE).in("id","sql:SELECT abs(-1)").queryList().size());
        assertEquals(0,DB.table.selectWrapper(TABLE).notIn("id","sql:SELECT abs(-1)").queryList().size());
        DB.table.updateWrapper(TABLE).set("label","a--b /*text*/ #text").eq("id",1).execute();
        assertEquals(1,DB.table.selectWrapper(TABLE).in("label","sql:SELECT 'a--b /*text*/ #text'").queryList().size());
        TableQuery query=DB.table.selectWrapper(TABLE).in("id","sql:SELECT #{chosen}");
        query.addPara("chosen",1);
        assertEquals(1,query.queryList().size());
    }
}