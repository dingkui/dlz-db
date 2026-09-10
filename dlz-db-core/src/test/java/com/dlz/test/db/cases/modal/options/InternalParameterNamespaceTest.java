package com.dlz.test.db.cases.modal.options;

import com.dlz.db.DB;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.option.*;
import com.dlz.db.plugin.*;
import com.dlz.db.wrapper.*;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.*;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 内部保留名称不能改变业务参数或扩大写入范围。 */
class InternalParameterNamespaceTest extends BaseDBTest {
    static final String TABLE="internal_parameter_namespace";
    List<DbOptionPlugin> saved;
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot();DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,label TEXT,sets TEXT,\"where\" TEXT,columns TEXT,\"values\" TEXT,_dlz_note TEXT,deleted INTEGER DEFAULT 0)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+"(id,label,sets,\"where\") VALUES(1,'old','a','w'),(2,'other','b','w')");
    }
    @AfterEach void restore() {DefaultPlugins.clear();saved.forEach(DefaultPlugins::register);}
    String value(String column,long id) {return DB.jdbc.selectWrapper("SELECT "+column+" FROM "+TABLE+" WHERE id=?",id).queryStr();}

    @Test void templateNamedColumnsDoNotOverwriteWhereOrTheirOwnValues() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("\"where\"","").set("sets","business")
                .set("_dlz_note","allowed-column").eq("id",1);
        assertEquals(1,update.execute());
        assertEquals("",value("\"where\"",1));assertEquals("business",value("sets",1));
        assertEquals("w",value("\"where\"",2));assertEquals("b",value("sets",2));
        assertEquals("allowed-column",value("_dlz_note",1));
    }
    @Test void insertTemplateNamedColumnsRemainOrdinaryValues() {
        TableInsert insert=DB.table.insertWrapper(TABLE).value("id",3).value("columns","column-value")
                .value("\"values\"","value-value").value("sets","set-value").value("\"where\"","where-value");
        insert.jdbcSql();insert.execute();
        assertEquals("column-value",value("columns",3));assertEquals("value-value",value("\"values\"",3));
        assertEquals("set-value",value("sets",3));assertEquals("where-value",value("\"where\"",3));
    }
    @Test void setAndCustomWhereCanUseTheSameBusinessName() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","new")
                .sql("label=#{label}",new JSONMap().set("label","old"));
        JdbcItem sql=update.jdbcSql();assertArrayEquals(new Object[]{"new","old"},sql.paras);
        assertEquals(1,update.execute());assertEquals("new",value("label",1));assertEquals("other",value("label",2));
    }
    @Test void rebuildsClearOldWriteBindingsWithoutRemovingBusinessParameters() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","new").set("sets","next")
                .sql("label=#{label}",new JSONMap().set("label","old"));
        update.addPara("caller","keep");update.jdbcSql();int size=update.getPara().size();
        for(int i=0;i<20;i++) {update.jdbcSql();assertEquals(size,update.getPara().size());}
        update.set("label",null);
        assertArrayEquals(new Object[]{"next","old"},update.jdbcSql().paras);
        assertFalse(update.getPara().containsKey("_dlz_write_label"));
        assertEquals("keep",update.getPara().get("caller"));
        assertEquals(1,update.execute());assertEquals("old",value("label",1));assertEquals("next",value("sets",1));
    }
    @Test void reservedUserParametersAreRejectedAtEveryInputPath() {
        for(String key:Arrays.asList("_dlz_where","_DLZ_write_label","_DlZ_eq_1")) {
            ParaMap<?> params=new ParaMap<>();
            assertThrows(RuntimeException.class,()->params.addPara(key,"bad"));
            assertThrows(RuntimeException.class,()->params.addParas(new JSONMap().set("normal","keep").set(key,"bad")));
            assertFalse(params.getPara().containsKey("normal"));
            assertThrows(RuntimeException.class,()->DB.table.selectWrapper(TABLE).sql("id=#{id}",new JSONMap().set("id",1).set(key,"bad")));
            TableUpdate update=DB.table.updateWrapper(TABLE).set("label","bad").eq("id",1);
            update.getPara().put(key,"bad");
            assertThrows(RuntimeException.class,update::execute);
        }
        assertEquals("old",value("label",1));
    }
    @Test void differentValuesWithTheSameConditionNameFailBeforeWriting() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","bad")
                .sql("id=#{value}",new JSONMap().set("value",1))
                .sql("id<>#{value}",new JSONMap().set("value",2));
        assertThrows(RuntimeException.class,update::execute);
        assertEquals("old",value("label",1));assertEquals("other",value("label",2));
    }
    @Test void identicalConditionValuesCanBeSharedAndReplacedOnTheNextBuild() {
        TableQuery query=DB.table.selectWrapper(TABLE)
                .sql("id=#{value}",new JSONMap().set("value",1))
                .sql("id>=#{value}",new JSONMap().set("value",1));
        for(int i=0;i<3;i++) assertEquals(1,query.queryOne().getInt("id"));
        query.where(com.dlz.db.internal.condition.Condition.where(TABLE)
                .sql("id=#{value}",new JSONMap().set("value",2)));
        assertEquals(2,query.queryOne().getInt("id"));
        query.where(com.dlz.db.internal.condition.Condition.where(TABLE)).setAllowFullQuery(true);
        assertEquals(2,query.count());assertFalse(query.getPara().containsKey("value"));
    }
    @Test void explicitGlobalParametersRemainEditableAndConflictingConditionsAreRejected() {
        TableQuery query=DB.table.selectWrapper(TABLE).sql("id=#{idValue}",null);
        query.addPara("idValue",1);assertEquals(1,query.queryOne().getInt("id"));
        query.addPara("idValue",2);assertEquals(2,query.queryOne().getInt("id"));
        query.sql("id=#{idValue}",new JSONMap().set("idValue",1));
        assertThrows(RuntimeException.class,query::queryList);
    }
    @Test void identicalNullConditionParametersRemainValid() {
        TableQuery query=DB.table.selectWrapper(TABLE)
                .sql("#{empty} IS NULL",new JSONMap().set("empty",null))
                .sql("#{empty} IS NULL",new JSONMap().set("empty",null));
        assertEquals(2,query.count());assertEquals(2,query.count());
    }
    @Test void queryAndDeleteKeepFormerTemplateNamesAsBusinessParameters() {
        TableQuery query=DB.table.selectWrapper(TABLE).sql("label=#{columns}",new JSONMap().set("columns","old"));
        assertEquals(1,query.count());assertEquals(1,query.queryOne().getInt("id"));
        assertEquals(1,DB.table.deleteWrapper(TABLE).sql("label=#{where}",new JSONMap().set("where","old")).execute());
        assertEquals("other",value("label",2));
    }
    @Test void expressionBindingsRemainBusinessParameters() {
        TableUpdate update=DB.table.updateWrapper(TABLE).set("label","sql:UPPER(#{label})").eq("id",1);
        update.addPara("label","hello");assertEquals(1,update.execute());assertEquals("HELLO",value("label",1));
    }
    @Test void logicalDeleteCopiesOnlyUserParametersAfterPreview() {
        DefaultPlugins.register(LogicDeletePlugin.of(c->new LogicDeletePlugin.Rule("deleted",0,1)));
        TableDelete delete=DB.table.deleteWrapper(TABLE).sql("label=#{label}",new JSONMap().set("label","old"));
        delete.jdbcSql();delete.jdbcSql();assertEquals(1,delete.execute());assertEquals(0,delete.execute());
        assertEquals(1,DB.jdbc.selectWrapper("SELECT deleted FROM "+TABLE+" WHERE id=1").queryLong());
        assertEquals(0,DB.jdbc.selectWrapper("SELECT deleted FROM "+TABLE+" WHERE id=2").queryLong());
    }
    @Test void batchWhereRebuildDoesNotCopyOldInternalParameters() {
        TableUpdate update=DB.table.updateWrapper(TABLE).sql("label=#{label}",new JSONMap().set("label","old"));
        WrapperBuildUtil.buildWhere(update);
        update.batch(Collections.singletonList(new JSONMap().set("id",1).set("label","batch").set("\"where\"","w").set("\"values\"","v"))).throwIfFailed();
        assertEquals("batch",value("label",1));assertEquals("other",value("label",2));
    }
}