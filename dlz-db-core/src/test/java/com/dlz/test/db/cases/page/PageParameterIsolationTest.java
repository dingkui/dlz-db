package com.dlz.test.db.cases.page;

import com.dlz.db.DB;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.model.Order;
import com.dlz.db.model.Page;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

/** 分页模板变量与原查询参数分别解释。 */
class PageParameterIsolationTest extends BaseDBTest {
    static final String TABLE="page_parameter_isolation";
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'one'),(2,'two'),(3,'three')");
    }
    @Test void countAndRowsKeepAllFormerPageNamesAsBusinessParameters() {
        TableQuery query=DB.table.selectWrapper(TABLE).sql(
                "id>#{_begin} AND id<=#{_end} AND label<>#{_pageSize} AND #{_sql}='keep' AND #{_orderBy}='keep'",
                new JSONMap().set("_begin",0).set("_end",2).set("_pageSize","excluded").set("_sql","keep").set("_orderBy","keep"))
                .page(1,1,Order.asc("id"));
        assertEquals(2,query.count());assertEquals(1,query.queryPage().getRecords().get(0).getInt("id"));
        query.page(2,1,Order.asc("id"));
        assertEquals(2,query.queryPage().getTotal());assertEquals(2,query.queryList().get(0).getInt("id"));
    }
    @Test void namedSqlCanBeRepagedAndReturnToUnpagedWithoutOldBindings() {
        SqlQuery query=DB.sql.selectWrapper("SELECT * FROM "+TABLE+" WHERE id>#{_begin} ORDER BY id");
        query.addPara("_begin",1);query.page(1,1);
        assertEquals(2,query.queryPage().getTotal());assertEquals(2,query.queryList().get(0).getInt("id"));
        query.page(2,1);assertEquals(3,query.queryList().get(0).getInt("id"));
        query.setPage(null);assertEquals(2,query.queryList().size());
        assertFalse(query.getPara().keySet().stream().anyMatch(key->key.startsWith("_dlz_page_")));
        assertEquals(1,query.getPara().getInt("_begin"));
    }
    @Test void jdbcPositionalValuesStillPrecedePageValues() {
        JdbcItem sql=DB.jdbc.selectWrapper("SELECT * FROM "+TABLE+" WHERE id>?",1).page(2,1).jdbcSql();
        assertArrayEquals(new Object[]{1,1L,1L},sql.paras);
        assertEquals(3,DB.jdbc.selectWrapper("SELECT * FROM "+TABLE+" WHERE id>? ORDER BY id",1).page(2,1).queryOne().getInt("id"));
    }
    @Test void customLegacyTemplateKeepsAliasesAndLiteralPlaceholderText() {
        String previous=SqlHolder.getSql("key.comm.pageSql");
        try {
            SqlHolder.addSqlSetting("key.comm.pageSql","${_sql} AND '#{_begin}'='#{_begin}' ${_orderBy} [LIMIT #{_pageSize} OFFSET #{_begin}]",true);
            TableQuery query=DB.table.selectWrapper(TABLE).sql("id>#{_begin}",new JSONMap().set("_begin",1)).page(1,1);
            assertTrue(query.jdbcSql().sql.contains("'#{_begin}'='#{_begin}'"));
            assertEquals(2,query.queryOne().getInt("id"));
        } finally {SqlHolder.addSqlSetting("key.comm.pageSql",previous,true);}
    }
}