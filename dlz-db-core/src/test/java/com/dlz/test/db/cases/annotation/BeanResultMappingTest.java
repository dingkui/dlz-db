package com.dlz.test.db.cases.annotation;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.model.ResultMap;
import com.dlz.db.internal.util.BeanResults;
import com.dlz.db.plugin.DbOptionPlugin;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.lang.annotation.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 注解读写闭环，结果映射不得覆盖显式别名或修改普通 Map 查询。 */
class BeanResultMappingTest extends BaseDBTest {
    static final String TABLE="bean_result_mapping";
    List<DbOptionPlugin> saved;
    @TableField @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.FIELD)
    public @interface Mapped { String value(); }
    @TableName(TABLE) public static class Row {
        @TableId(value="record_id",type=IdType.INPUT) public Long id;
        @TableField("\"label\"") public String displayName;
        @Mapped("note") public String memo;
        public String userName;
    }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot(); DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(record_id INTEGER PRIMARY KEY,label TEXT,note TEXT,user_name TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        Row row=new Row(); row.id=1L; row.displayName="mapped"; row.memo="meta"; row.userName="user";
        DB.pojo.insert(row);
    }
    @AfterEach void restore() {DefaultPlugins.clear(); saved.forEach(DefaultPlugins::register);}
    void check(Row row) {
        assertEquals(1L,row.id); assertEquals("mapped",row.displayName);
        assertEquals("meta",row.memo); assertEquals("user",row.userName);
    }
    @Test void singleListAndPageReadTheSameMapping() {
        check(DB.pojo.selectById(Row.class,1L));
        check(DB.pojo.selectWrapper(Row.class).queryBeanList().get(0));
        check(DB.pojo.selectWrapper(Row.class).page(1,2).queryBeanPage().getRecords().get(0));
        check(DB.table.selectWrapper(TABLE).eq("record_id",1).queryOne(Row.class));
        check(DB.table.selectWrapper(TABLE).eq("record_id",1).queryList(Row.class).get(0));
    }
    @Test void partialProjectionAndNoRowsKeepExpectedValues() {
        Row row=DB.pojo.selectWrapper(Row.class).select("label").queryBean();
        assertEquals("mapped",row.displayName); assertNull(row.id);
        assertNull(DB.pojo.selectById(Row.class,999L));
        assertTrue(DB.pojo.selectWrapper(Row.class).eq("record_id",999).queryBeanList().isEmpty());
    }
    @Test void explicitAliasIncludingNullWinsOverColumnMapping() {
        Row row=DB.jdbc.selectWrapper("SELECT label, 'alias' AS displayName FROM "+TABLE).queryOne(Row.class);
        assertEquals("alias",row.displayName);
        assertNull(DB.jdbc.selectWrapper("SELECT label, NULL AS displayName FROM "+TABLE).queryOne(Row.class).displayName);
    }
    @Test void nativeAndCustomConversionApplyToBeanAndListPaths() {
        check(DB.pojo.selectWrapper(Row.class).convertNative().queryBean());
        check(DB.pojo.selectWrapper(Row.class).convert(column -> "prefix_"+column).queryBean());
        check(DB.jdbc.selectWrapper("SELECT * FROM "+TABLE).convert(column -> "prefix_"+column).queryList(Row.class).get(0));
    }
    @Test void resultMapsAreNotRenamedOrMutated() {
        ResultMap row=DB.pojo.selectWrapper(Row.class).queryOne();
        assertTrue(row.containsKey("label")); assertFalse(row.containsKey("displayName"));
        check(BeanResults.bean(row,Row.class));
        assertFalse(row.containsKey("displayName"));
        assertEquals(4,row.size());
    }
}