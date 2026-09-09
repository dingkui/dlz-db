package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.interceptor.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.InsertFieldPoint;
import com.dlz.db.option.point.context.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 字段存在且为 NULL 与字段缺失具有不同含义。 */
class InsertDefaultPrecedenceTest extends BaseDBTest {
    private List<DbOptionPlugin> plugins;
    @BeforeEach void prepare() {
        plugins=new ArrayList<>(DefaultPlugins.snapshot()); DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS insert_default_precedence(id INTEGER PRIMARY KEY,label TEXT)");
        DB.jdbc.execute("DELETE FROM insert_default_precedence");
    }
    @AfterEach void restore() {DefaultPlugins.clear();plugins.forEach(DefaultPlugins::register);}
    static class DefaultLabel implements DbOption, InsertFieldPoint {
        final String key; final String value;
        DefaultLabel(String key,String value) {this.key=key;this.value=value;}
        public String key() {return key;}
        public FieldContribution contributeInsertFields(FieldContext context) {
            return new FieldContribution(Collections.emptyList(),Collections.singletonList(new FieldValue("label",value)));
        }
    }
    void defaults(DbOption... options) {DefaultPlugins.register(() ->Arrays.asList(options));}
    Object label() {return DB.jdbc.one("SELECT label FROM insert_default_precedence").get("label");}
    @Test void explicitNullWinsOverPluginDefault() {
        defaults(new DefaultLabel("label","default"));
        DB.table.insert("insert_default_precedence",new JSONMap().set("id",1).set("label",null),InsertOption.INCLUDE_NULL);
        assertNull(label());
    }
    @Test void firstPluginNullIsNotOverwrittenByLaterPlugin() {
        defaults(new DefaultLabel("first",null),new DefaultLabel("second","default"));
        DB.table.insert("insert_default_precedence",new JSONMap().set("id",1));
        assertNull(label());
    }
    @Test void batchMapAlsoPreservesExplicitNull() {
        defaults(new DefaultLabel("label","default"));
        DB.batch.insert("insert_default_precedence",Collections.singletonList(new JSONMap().set("id",1).set("label",null))).throwIfFailed();
        assertNull(label());
    }
    @Test void missingFieldStillGetsDefault() {
        defaults(new DefaultLabel("label","default"));
        DB.table.insert("insert_default_precedence",new JSONMap().set("id",1));
        assertEquals("default",label());
    }
}
