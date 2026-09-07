package com.dlz.test.db.cases.preset_sql;

import com.dlz.db.DB;
import com.dlz.db.model.ResultMap;
import com.dlz.kit.json.JSONMap;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 预设 SQL 专题测试
 * 覆盖 SQL 参数化查询（#{param}）
 */
public class PresetSqlTest extends BaseDBTest {

    @BeforeEach
    public void setUp() {
        DB.jdbc.execute("DELETE FROM user");
        // DB.Jdbc.execute("CREATE TABLE user (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT, age INTEGER, status TEXT, deleted  INTEGER DEFAULT 0)");
        DB.jdbc.execute("INSERT INTO user(name,age,status,deleted ) VALUES(?,?,?,?)", "alice", 25, "1", 0);
        DB.jdbc.execute("INSERT INTO user(name,age,status,deleted ) VALUES(?,?,?,?)", "bob", 30, "1", 0);
    }

    @AfterEach
    public void tearDown() {
        DB.jdbc.execute("DELETE FROM user");
    }

    @Test
    public void sql_select() {
        List<ResultMap> list = DB.sql.selectWrapper("SELECT * FROM user WHERE name=#{name}").addPara("name", "alice").queryList();
        assertEquals(1, list.size());
        assertEquals("alice", list.get(0).getStr("name"));
    }

    @Test
    public void sql_update() {
        DB.sql.execute("UPDATE user SET age=#{age} WHERE name=#{name}",new JSONMap("age", 77,"name", "alice"));
        assertEquals(Integer.valueOf(77),  DB.jdbc.selectWrapper("SELECT age FROM user WHERE name=?", "alice").queryInt());
    }

    @Test
    public void sql_insert() {
        DB.sql.execute("INSERT INTO user(name,age,status,deleted ) VALUES(#{name},#{age},#{status},#{isdel})",
                new JSONMap("name", "sql_ins", "age", 11, "status", "1","isdel", 0));
        assertEquals(1, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM user WHERE name=?", "sql_ins").queryLong());
    }

    @Test
    public void sql_delete() {
        DB.sql.execute("DELETE FROM user WHERE name=#{name}",new JSONMap("name", "alice"));
        assertEquals(0, DB.jdbc.selectWrapper("SELECT COUNT(*) FROM user WHERE name=?", "alice").queryLong());
    }

    @Test
    public void sql_multiple_params() {
        List<ResultMap> list = DB.sql.selectWrapper("SELECT * FROM user WHERE name=#{name} AND age=#{age}")
                .addPara("name", "alice").addPara("age", 25).queryList();
        assertEquals(1, list.size());
        assertEquals("alice", list.get(0).getStr("name"));
    }

    @Test
    public void sql_queryOne() {
        ResultMap row = DB.sql.selectWrapper("SELECT * FROM user WHERE name=#{name}")
                .addPara("name", "alice").queryOne();
        assertNotNull(row);
        assertEquals("alice", row.getStr("name"));
    }

    @Test
    public void sql_count() {
        long cnt = DB.sql.selectWrapper("SELECT COUNT(*) FROM user WHERE status=#{status}")
                .addPara("status", "1").queryLong();
        assertEquals(2, cnt);
    }
}
