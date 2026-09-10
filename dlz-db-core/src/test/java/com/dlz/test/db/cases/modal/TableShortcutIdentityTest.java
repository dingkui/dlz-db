package com.dlz.test.db.cases.modal;

import com.dlz.db.DB;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.plugin.DbOptionPlugin;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** 快捷方法与 SET 统一识别字段，主键的最终值不得由原始 key 的写法决定。 */
class TableShortcutIdentityTest extends BaseDBTest {
    static final String TABLE="shortcut_identity";
    List<DbOptionPlugin> saved;
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot(); DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(record_id INTEGER PRIMARY KEY,label TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'one'),(2,'two')");
    }
    @AfterEach void restore() {DefaultPlugins.clear(); saved.forEach(DefaultPlugins::register);}
    String label(int id) {return DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE record_id=?",id).queryStr();}
    @Test void updateAcceptsDatabaseCamelUppercaseAndQuotedKeys() {
        for(String key:new String[]{"record_id","recordId","RECORD_ID","`RECORD_ID`","\"record_id\""}) {
            JSONMap row=new JSONMap().set(key,1).set("label",key);
            assertEquals(1,DB.table.updateById(TABLE,row));
            assertEquals(key,label(1)); assertTrue(row.containsKey(key)); assertEquals(2,row.size());
        }
    }
    @Test void insertOrUpdateChoosesUpdateForEquivalentPrimaryKeys() {
        assertEquals(1,DB.table.insertOrUpdate(TABLE,new JSONMap().set("`RECORD_ID`",1).set("label","updated")));
        assertEquals("updated",label(1));
        assertEquals(2,DB.jdbc.selectWrapper("SELECT COUNT(*) FROM "+TABLE).queryLong());
    }
    @Test void duplicatePrimaryAndSetFieldsBothUseLastAssignment() {
        JSONMap row=new JSONMap().set("record_id",1).set("`RECORD_ID`",2)
                .set("label","first").set("\"LABEL\"","last");
        assertEquals(1,DB.table.updateById(TABLE,row));
        assertEquals("one",label(1)); assertEquals("last",label(2));
        assertEquals(4,row.size());
    }
    @Test void finalNullPrimaryIsNotReplacedByEarlierValue() {
        JSONMap row=new JSONMap().set("record_id",1).set("RECORD_ID",null).set("label","new");
        assertThrows(DbParameterException.class,()->DB.table.updateById(TABLE,row));
        assertEquals("one",label(1));
        assertEquals(1,DB.table.insertOrUpdate(TABLE,row));
        assertEquals("new",label(3)); assertEquals("one",label(1));
    }
}