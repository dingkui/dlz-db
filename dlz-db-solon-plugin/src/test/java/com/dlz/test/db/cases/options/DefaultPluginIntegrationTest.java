package com.dlz.test.db.cases.options;

import com.dlz.db.DB;
import com.dlz.db.plugin.TenantPlugin;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class DefaultPluginIntegrationTest extends BaseDBTest {
    static final String TABLE="framework_option_case";
    @BeforeEach void prepare() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,tenant_id INTEGER,updated_by INTEGER)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'one',7,0),(2,'two',8,0)");
    }
    @Test void interfaceBeansAreInstalledInOrderBeforeFreeze() {
        DB.table.insertWrapper(TABLE).value("id",3).value("label","new").execute();
        assertEquals(7,DB.jdbc.selectWrapper("SELECT tenant_id FROM "+TABLE+" WHERE id=3").queryLong());
        assertEquals(11,DB.jdbc.selectWrapper("SELECT updated_by FROM "+TABLE+" WHERE id=3").queryLong());
    }
    @Test void registeredPoliciesApplyToQueriesAndUpdates() {
        assertEquals(1,DB.table.selectWrapper(TABLE).count());
        assertEquals(1,DB.table.updateWrapper(TABLE).set("label","changed").eq("id",1).execute());
        assertEquals(0,DB.table.updateWrapper(TABLE).set("label","changed").eq("id",2).execute());
        assertEquals(11,DB.jdbc.selectWrapper("SELECT updated_by FROM "+TABLE+" WHERE id=1").queryLong());
    }
    @Test void lateRegistrationCannotChangeRunningPolicies() {
        assertThrows(RuntimeException.class,()->DB.config.plugin(TenantPlugin.of(context->null)));
        assertEquals(1,DB.table.selectWrapper(TABLE).count());
    }
}
