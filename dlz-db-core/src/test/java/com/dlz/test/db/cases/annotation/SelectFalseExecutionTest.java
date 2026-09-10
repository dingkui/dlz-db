package com.dlz.test.db.cases.annotation;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.plugin.DbOptionPlugin;
import com.dlz.db.wrapper.PojoQuery;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.lang.annotation.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** 默认投影排除字段，显式选择仍可查询，重复构建不污染投影配置。 */
class SelectFalseExecutionTest extends BaseDBTest {
    static final String TABLE="select_false_projection";
    List<DbOptionPlugin> saved;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label;
        @TableField(select=false) public String secret;
        public String getSecret() {return secret;}
    }
    @TableField @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.FIELD)
    public @interface Hidden { boolean select() default false; }
    @TableName(TABLE) public static class MetaRow {
        @TableId(type=IdType.INPUT) public Long id;
        @TableField("\"label\"") public String label;
        @Hidden public String secret;
        @TableField(exist=false) public String extra;
    }
    @TableName(TABLE) public static class EmptyRow {
        @TableField(select=false) public Long id;
        @TableField(select=false) public String secret;
    }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot(); DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,secret TEXT,extra TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'visible','hidden','other'),(2,'second','hidden2','other')");
    }
    @AfterEach void restore() {DefaultPlugins.clear(); saved.forEach(DefaultPlugins::register);}
    @Test void defaultProjectionDoesNotReadTheExcludedColumn() {
        PojoQuery<Row> query=DB.pojo.selectWrapper(Row.class).eq("id",1);
        assertFalse(query.jdbcSql().sql.contains("secret"));
        assertFalse(query.queryOne().containsKey("secret"));
        assertNull(query.queryBean().secret);
        assertEquals("visible",query.queryBean().label);
    }
    @Test void explicitStringAndLambdaSelectionCanReadExcludedColumns() {
        assertEquals("hidden",DB.pojo.selectWrapper(Row.class).select("secret").eq("id",1).queryStr());
        assertEquals("hidden",DB.pojo.selectWrapper(Row.class).select(Row::getSecret).eq("id",1).queryStr());
    }
    @Test void repeatedBuildCountAndPageDoNotRestoreTheExcludedColumn() {
        PojoQuery<Row> query=DB.pojo.selectWrapper(Row.class);
        String sql=query.jdbcSql().sql;
        assertEquals(2,query.count());
        assertEquals(sql,query.jdbcSql().sql);
        assertTrue(query.page(1,1).queryBeanPage().getRecords().stream().allMatch(row -> row.secret==null));
    }
    @Test void metaAnnotationAndExplicitQuotedSpellingArePreserved() {
        PojoQuery<MetaRow> query=DB.pojo.selectWrapper(MetaRow.class).eq("id",1);
        assertTrue(query.jdbcSql().sql.contains("\"label\""));
        assertFalse(query.queryOne().containsKey("secret"));
        assertFalse(query.queryOne().containsKey("extra"));
    }
    @Test void tableQueriesKeepTheirOriginalProjection() {
        assertEquals("hidden",DB.table.selectWrapper(TABLE).eq("id",1).queryOne().getStr("secret"));
    }
    @Test void noSelectableFieldsRequiresExplicitSelection() {
        assertThrows(DbParameterException.class,()->DB.pojo.selectWrapper(EmptyRow.class).jdbcSql());
        assertEquals(1,DB.pojo.selectWrapper(EmptyRow.class).select("id").eq("id",1).queryLong());
    }
}