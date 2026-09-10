package com.dlz.test.db.cases.condition;

import com.dlz.db.DB;
import com.dlz.db.internal.condition.Condition;
import com.dlz.db.internal.enums.DbBuildEnum;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.plugin.*;
import com.dlz.db.sql.SqlFragment;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 连接词只连接条件节点，不能改写 SQL 文本中的字符串、标识符或注释。 */
class ConditionLiteralTest extends BaseDBTest {
    static final String TABLE="condition_literal_case";
    List<DbOptionPlugin> saved;
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'BRAND ORIGIN'),(2,'BRORIGIN')");
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    static String sql(Condition condition) {return condition.getRunsql(new ParaMap<>());}
    static Condition raw(String text) {return new Condition((String)null).setRunSql(text);}

    @Test void keywordsInsideLiteralsRemainUnchangedInAndAndOrGroups() {
        for(String literal:Arrays.asList("BRAND ORIGIN","AND AND","OR AND","OR OR","it''s AND OR")) {
            String fragment="label = '"+literal+"'";
            Condition root=Condition.where();root.addChildren(raw(fragment));root.addChildren(raw("id > 0"));
            assertEquals("WHERE "+fragment+" AND id > 0",sql(root));
            Condition nested=Condition.where().ors(o->{o.addChildren(raw(fragment));o.addChildren(raw("id = 0"));});
            assertEquals("WHERE ("+fragment+" OR id = 0)",sql(nested));
        }
    }
    @Test void literalQueryReturnsTheRequestedRowAfterRepeatedPreview() {
        com.dlz.db.wrapper.TableQuery query=DB.table.selectWrapper(TABLE).select("id")
                .sql("label = 'BRAND ORIGIN'",new JSONMap());
        assertTrue(query.jdbcSql().sql.contains("'BRAND ORIGIN'"));
        assertTrue(query.jdbcSql().sql.contains("'BRAND ORIGIN'"));
        assertEquals(1,query.queryLong());
    }
    @Test void permissionFragmentDoesNotChangeItsLiteralValue() {
        DefaultPlugins.register(DataPermissionPlugin.of(c->DataPermissionPlugin.Rule.filter(
                SqlFragment.trusted("label = 'BRAND ORIGIN'"))));
        assertEquals(1,DB.table.selectWrapper(TABLE).select("id").queryLong());
    }
    @Test void quotedIdentifiersAndCommentsArePreserved() {
        String fragment="\"BRAND ORIGIN\" = 'AND OR' /* OR AND */ AND `OR OR` = 1";
        Condition root=Condition.where();root.addChildren(raw(fragment));
        assertEquals("WHERE "+fragment,sql(root));
    }
    @Test void legacyPrefixNodesChooseOnlyTheirOwnConnector() {
        Condition root=Condition.where();root.addChildren(raw("a = 1"));
        Condition or=DbBuildEnum.ors.build(null);root.addChildren(or);or.addChildren(raw("b = 2"));
        Condition and=DbBuildEnum.ands.build(null);root.addChildren(and);and.addChildren(raw("c = 'AND OR'"));
        assertEquals("WHERE a = 1 OR b = 2 AND c = 'AND OR'",sql(root));
    }
    @Test void firstLegacyPrefixDoesNotProduceLeadingConnector() {
        for(DbBuildEnum prefix:Arrays.asList(DbBuildEnum.ands,DbBuildEnum.ors)) {
            Condition root=Condition.where();Condition child=prefix.build(null);
            root.addChildren(child);child.addChildren(raw("a = 1"));
            assertEquals("WHERE a = 1",sql(root));
        }
    }
    @Test void emptyGroupsDoNotCreateEmptyParenthesesOrConnectors() {
        Condition empty=Condition.where().ands(a->a.ands(b->{}).ors(b->{}));
        assertEquals("",sql(empty));
        Condition root=Condition.where().ands(a->{}).ors(o->{});
        root.addChildren(raw("id = 1"));
        assertEquals("WHERE id = 1",sql(root));
    }
}