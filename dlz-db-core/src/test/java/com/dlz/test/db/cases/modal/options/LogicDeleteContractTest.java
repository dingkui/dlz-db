package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.option.*;
import com.dlz.db.option.point.LogicDeleteValuePoint;
import com.dlz.db.option.point.context.ValueContext;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 显式删除模式必须兑现，扩展点缺少配置时不得退为物理删除。 */
class LogicDeleteContractTest extends BaseDBTest {
    private List<DbOptionPlugin> plugins;
    @BeforeEach void prepare() {
        plugins = new ArrayList<>(DefaultPlugins.snapshot());
        DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS option_delete_audit(id INTEGER PRIMARY KEY, deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM option_delete_audit");
        DB.jdbc.execute("INSERT INTO option_delete_audit VALUES(1,0)");
    }
    @AfterEach void restore() {
        DefaultPlugins.clear();
        plugins.forEach(DefaultPlugins::register);
    }
    @Test void explicitLogicWithoutPluginFailsBeforeDeleting() {
        assertThrows(DbParameterException.class, () -> DB.table.deleteById("option_delete_audit", 1, DeleteOption.LOGIC));
        assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM option_delete_audit").queryLong());
    }
    @Test void missingColumnDoesNotTurnLogicalIntoPhysicalDelete() {
        DefaultPlugins.register(DbOptionPlugin.of(new LogicDeleteOption("missing_column")));
        assertThrows(DbParameterException.class, () -> DB.table.deleteById("option_delete_audit", 1, DeleteOption.LOGIC));
        assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM option_delete_audit").queryLong());
    }
    @Test void customValuePointSuppliesColumnAndMarker() {
        DefaultPlugins.register(DbOptionPlugin.of(new LogicDeleteOption("deleted")));
        DB.table.deleteById("option_delete_audit", 1, DeleteOption.LOGIC, new MarkerOption());
        assertEquals(9, DB.jdbc.selectWrapper("SELECT deleted FROM option_delete_audit WHERE id=1").queryLong());
    }
    @Test void nullMarkerFromDeletePointIsWrittenAsProvided() {
        DefaultPlugins.register(DbOptionPlugin.of(new LogicDeleteOption("deleted")));
        assertEquals(1, DB.table.deleteById("option_delete_audit", 1, DeleteOption.LOGIC,
                new MarkerOption() {
                    @Override public Object provideLogicDeleteValue(ValueContext context) { return null; }
                }));
        assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM option_delete_audit WHERE id=1 AND deleted IS NULL").queryLong());
    }
    @Test void incompletePointFailsInsteadOfDeleting() {
        assertThrows(DbParameterException.class, () -> DB.table.deleteById("option_delete_audit", 1,
                new MarkerOption() { @Override public String getDbColumnName() { return null; } }));
        assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM option_delete_audit").queryLong());
    }
    @Test void physicalAndUnspecifiedModesKeepTheirMeaning() {
        assertEquals(1, DB.table.deleteById("option_delete_audit", 1));
        DB.jdbc.execute("INSERT INTO option_delete_audit VALUES(1,0)");
        DefaultPlugins.register(DbOptionPlugin.of(new LogicDeleteOption("deleted")));
        assertEquals(1, DB.table.deleteById("option_delete_audit", 1, DeleteOption.PHYSICAL));
        assertEquals(0, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM option_delete_audit").queryLong());
    }
    static class MarkerOption implements DbOption, LogicDeleteValuePoint {
        public String key() { return "logicDelete"; }
        public String getDbColumnName() { return "deleted"; }
        public boolean supports(DbOperation operation) { return operation == DbOperation.DELETE; }
        public Object provideLogicDeleteValue(ValueContext context) { return 9; }
    }
}
