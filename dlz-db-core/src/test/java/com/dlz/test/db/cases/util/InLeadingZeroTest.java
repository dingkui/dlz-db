package com.dlz.test.db.cases.util;

import com.dlz.db.DB;
import com.dlz.db.util.SqlUtil;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.config.DefaultPlugins;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** 前导零编号必须按字符串比较，不能误更新数字相同的另一条记录。 */
class InLeadingZeroTest extends BaseDBTest {
    static final String TABLE="in_leading_zero";
    List<DbOptionPlugin> saved;
    @BeforeEach void prepare() {
        saved=DefaultPlugins.snapshot(); DefaultPlugins.clear();
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+TABLE+"(id INTEGER PRIMARY KEY,code TEXT,label TEXT)");
        DB.jdbc.execute("DELETE FROM "+TABLE);
        DB.jdbc.execute("INSERT INTO "+TABLE+" VALUES(1,'001','old'),(2,'1','other')");
    }
    @AfterEach void restore() { DefaultPlugins.clear(); saved.forEach(DefaultPlugins::register); }
    @Test void leadingZeroStringsAreQuotedAcrossInputForms() {
        assertEquals("'001','00','-001'",SqlUtil.getSqlInStr("001,00,-001"));
        assertEquals("'001'",SqlUtil.getSqlInStr(Collections.singletonList("001")));
        assertEquals("'001'",SqlUtil.getSqlInStr(new String[]{"001"}));
        assertEquals("'001','1'",SqlUtil.getSqlInStr(Arrays.asList("001",1)));
    }
    @Test void ordinaryNumbersKeepTheirPreviousBehavior() {
        assertEquals("0,0.5,-0.5,1,-12,12.50",SqlUtil.getSqlInStr("0,0.5,-0.5,1,-12,12.50"));
        assertEquals("0,1,-2",SqlUtil.getSqlInStr(Arrays.asList(0,1,-2)));
    }
    @Test void queryAndUpdateMatchTheCodeRatherThanItsNumericValue() {
        assertEquals(1,DB.table.selectWrapper(TABLE).select("id").in("code",Collections.singletonList("001")).queryLong());
        assertEquals(1,DB.table.updateWrapper(TABLE).set("label","changed").in("code",new String[]{"001"}).execute());
        assertEquals("changed",DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=1").queryStr());
        assertEquals("other",DB.jdbc.selectWrapper("SELECT label FROM "+TABLE+" WHERE id=2").queryStr());
    }
    @Test void repeatedQueriesDoNotEscapeTheCallerArrayAgain() {
        DB.jdbc.execute("UPDATE "+TABLE+" SET label=? WHERE id=1","O'Reilly");
        Object[] values={"O'Reilly"};
        assertEquals(1,DB.table.selectWrapper(TABLE).in("label",values).queryList().size());
        assertEquals(1,DB.table.selectWrapper(TABLE).in("label",values).queryList().size());
        assertArrayEquals(new Object[]{"O'Reilly"},values);
    }
    @Test void stringArrayIsUnchangedAfterRepeatedFormatting() {
        String[] values={"O'Reilly","001"};
        String first=SqlUtil.getSqlInStr(values);
        assertEquals("'O''Reilly','001'",first);
        assertEquals(first,SqlUtil.getSqlInStr(values));
        assertArrayEquals(new String[]{"O'Reilly","001"},values);
    }
}