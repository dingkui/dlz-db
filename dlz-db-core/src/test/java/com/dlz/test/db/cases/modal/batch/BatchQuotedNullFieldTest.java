package com.dlz.test.db.cases.modal.batch;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.plugin.DbOptionPlugin;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 显式列名的引号不能随 Bean 空值过滤而丢失。 */
class BatchQuotedNullFieldTest extends BaseDBTest {
    static final String TABLE="batch_quoted_null_fields";
    List<DbOptionPlugin> saved;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label;
        @TableField("\"order\"") public String order;
        @TableField("`group`") public String group;
        Row(long id,String order,String group) {this.id=id;this.label="row";this.order=order;this.group=group;}
    }
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,\"order\" TEXT,\"group\" TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    Object value(String column,long id) {return DB.jdbc.one("SELECT "+column+" AS v FROM "+TABLE+" WHERE id=?",id).get("v");}
    @Test void insertKeepsQuotedNamesWhenEveryValueIsNull() {
        DB.pojo.insertWrapper(Row.class).batch(Arrays.asList(new Row(1,null,null),new Row(2,null,null))).throwIfFailed();
        assertNull(value("\"order\"",1));assertNull(value("\"group\"",2));
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void updateKeepsQuotedNamesWhenTheLastRowHasNulls() {
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'old','previous','previous'),(2,'old','previous','previous')");
        DB.pojo.updateWrapper(Row.class).batch(Arrays.asList(new Row(1,"filled","filled"),new Row(2,null,null))).throwIfFailed();
        assertEquals("filled",value("\"order\"",1));assertEquals("filled",value("\"group\"",1));
        assertNull(value("\"order\"",2));assertNull(value("\"group\"",2));
        assertEquals("row",value("label",2));
    }
    @Test void updateKeepsQuotedNamesWhenEveryRowHasNulls() {
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'old','previous','previous')");
        DB.pojo.updateWrapper(Row.class).batch(Collections.singletonList(new Row(1,null,null))).throwIfFailed();
        assertNull(value("\"order\"",1));assertNull(value("\"group\"",1));
        assertEquals("row",value("label",1));
    }
    @Test void tableBatchExplicitNullsKeepTheirInputSpelling() {
        DB.table.insertWrapper(TABLE).batch(Collections.singletonList(new JSONMap().set("id",1).set("label","table")
                .set("\"order\"",null).set("`group`",null))).throwIfFailed();
        assertNull(value("\"order\"",1));assertNull(value("\"group\"",1));
    }
}