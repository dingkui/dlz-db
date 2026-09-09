package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.core.anno.*;
import com.dlz.db.interceptor.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.sql.SqlFragment;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 实体类型贯穿门面、Wrapper、删除改写和批量字段补充。 */
class OptionEntityContextTest extends BaseDBTest {
    static final String TABLE="option_entity_context";
    private List<DbOptionPlugin> plugins;
    @TableName(TABLE) public static class Row {
        @TableId(type=IdType.INPUT) public Long id;
        public String label="label";
        public Integer deleted;
        public Row(long id) {this.id=id;}
    }
    @BeforeEach void prepare() {
        plugins=new ArrayList<>(DefaultPlugins.snapshot());DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,deleted INTEGER)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
    }
    @AfterEach void restore() {DefaultPlugins.clear();plugins.forEach(DefaultPlugins::register);}
    static class Capture extends LogicDeleteOption implements InsertNullFieldPoint, UpdateNullFieldPoint, SelectLockPoint, DeleteModePoint {
        final Class<?> type;
        final Set<String> visited=new HashSet<>();
        Capture(Class<?> type) {super("deleted");this.type=type;}
        void check(String point,Class<?> actual) {assertSame(type,actual,point);visited.add(point);}
        public NullFieldMode chooseInsertNullFields(CrudContext context) {check("insertNull",context.getEntityType());return NullFieldMode.IGNORE;}
        public NullFieldMode chooseUpdateNullFields(CrudContext context) {check("updateNull",context.getEntityType());return NullFieldMode.IGNORE;}
        public SelectLockMode chooseSelectLock(CrudContext context) {check("lock",context.getEntityType());return SelectLockMode.NONE;}
        public DeleteMode chooseDeleteMode(CrudContext context) {check("delete",context.getEntityType());return DeleteMode.LOGICAL;}
        public SqlFragment contributeWhere(CrudContext context) {check("where",context.getEntityType());return super.contributeWhere(context);}
        public FieldContribution contributeInsertFields(FieldContext context) {check("insert",context.getEntityType());return super.contributeInsertFields(context);}
    }
    @Test void pojoCrudAndLogicalRewriteRetainEntityType() {
        Capture capture=new Capture(Row.class);
        DefaultPlugins.register(() ->Collections.singletonList(capture));
        DB.pojo.insert(new Row(1));
        DB.pojo.selectWrapper(Row.class).eq("id",1).queryOne();
        DB.pojo.updateById(new Row(1));
        DB.pojo.deleteById(Row.class,1);
        assertTrue(capture.visited.containsAll(Arrays.asList("insertNull","updateNull","lock","delete","where","insert")));
        assertEquals(1,DB.jdbc.selectWrapper("SELECT deleted FROM "+TABLE).queryLong());
    }
    @Test void tableOnlyOperationHasNoEntityType() {
        Capture capture=new Capture(null);
        DefaultPlugins.register(() ->Collections.singletonList(capture));
        DB.table.selectWrapper(TABLE).jdbcSql();
        assertTrue(capture.visited.contains("where"));
    }
    @Test void batchInsertCarriesEntityType() {
        DefaultPlugins.register(() ->Collections.singletonList(new BatchCapture()));
        DB.batch.insert(Collections.singletonList(new Row(1))).throwIfFailed();
    }
    static class BatchCapture implements DbOption, InsertFieldPoint {
        public FieldContribution contributeInsertFields(FieldContext context) {
            assertSame(Row.class,context.getEntityType());return FieldContribution.EMPTY;
        }
    }
}
