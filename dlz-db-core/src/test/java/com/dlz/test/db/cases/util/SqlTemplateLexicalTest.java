package com.dlz.test.db.cases.util;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.util.SqlUtil;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

class SqlTemplateLexicalTest extends BaseDBTest {
    private ParaMap<?> query(String sql) {
        SqlHolder.addSqlSetting("key.test.lexical", sql, true);
        return new ParaMap<>("key.test.lexical");
    }
    @Test void preservesLiteralWhitespaceBracketsAndCommentMarkers() {
        String sql = "SELECT 'a  b', '[abc]', 'it''s -- [x]', 'a\nb' AS v";
        assertEquals(sql, query(sql).jdbcSql().sql);
    }
    @Test void compactsOnlySqlAndDoesNotBindCommentParameters() {
        JdbcItem item = query("SELECT\n  #{id} AS id /* #{ignored} [x] */ -- #{missing}\n FROM user").addPara("id", 7).jdbcSql();
        assertEquals("SELECT ? AS id FROM user", item.sql);
        assertArrayEquals(new Object[]{7}, item.paras);
    }
    @Test void quotedPlaceholdersStayLiteralButTextReplacementRemainsSupported() {
        JdbcItem item = query("SELECT '#{literal}', '${text}', #{id}").addPara("text", "a  b").addPara("id", 2).jdbcSql();
        assertEquals("SELECT '#{literal}', 'a  b', ?", item.sql);
        assertArrayEquals(new Object[]{2}, item.paras);
    }
    @Test void bracketIdentifiersAndNestedConditionsCoexist() {
        String sql = "SELECT [some  column] FROM user [WHERE [id] = #{id} [AND name = #{name}]]";
        JdbcItem item = query(sql).addPara("id", 7).jdbcSql();
        assertEquals("SELECT [some  column] FROM user WHERE [id] = ?", item.sql);
        assertArrayEquals(new Object[]{7}, item.paras);
        assertEquals("SELECT [some  column] FROM user", query(sql).jdbcSql().sql);
    }
    @Test void preservesAlternativeQuotesAndHints() {
        String sql = "SELECT /*+ INDEX(t idx) */ $$a  [b]$$, q'[a  b]', `a  b` FROM t";
        assertEquals(sql, query(sql).jdbcSql().sql);
    }
    @Test void directTemplateCallsIgnoreComments() {
        assertEquals("SELECT '[abc]' -- [#{id}]", SqlUtil.getConditionStr("SELECT '[abc]' -- [#{id}]", Collections.emptyMap()));
        assertEquals("SELECT 1 /* ${name} */", SqlUtil.replaceSql("SELECT 1 /* ${name} */", Collections.emptyMap(), 0));
    }
    @Test void reusedFragmentsKeepTokenSeparators() {
        SqlHolder.addSqlSetting("key.test.table_fragment", " user ", true);
        assertEquals("SELECT * FROM user WHERE id=1", query("SELECT * FROM${key.test.table_fragment}WHERE id=1").jdbcSql().sql);
    }}