package com.dlz.test.db.cases.util;

import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.DB;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.exception.DbException;
import org.junit.jupiter.api.BeforeEach;
import com.dlz.db.internal.bean.IdInfo;
import com.dlz.kit.exception.SystemException;
import com.dlz.test.db.config.BaseDBTest;
import com.dlz.test.db.entity.*;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DbEntityUtil 测试类
 *
 * @author test
 */
@DisplayName("数据库实体工具测试")
@Slf4j
class DbEntityUtilTest extends BaseDBTest {
    @TableName("metadata_entity_without_id")
    public static class NoIdEntity { public String name; }

    @BeforeEach void createNoIdTable() {
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS metadata_entity_without_id(name TEXT)");
    }


    @Test
    @DisplayName("测试 getIdName - 获取主键名")
    void testGetIdName() {
        // 表真实存在，但实体没有可辨识的主键。
        assertThrows(SystemException.class, () -> {
            PojoCache.getIdFieldName(NoIdEntity.class);
        });
    }

    @Test
    @DisplayName("测试 getIdInfo - 获取主键信息")
    void testGetIdInfo() {
        assertNull(PojoCache.getIdInfo(NoIdEntity.class));
    }

    @TableName("metadata_missing_table")
    public static class MissingEntity { public Long id; }

    @Test void missingTableKeepsTheDatabaseFailure() {
        DB.jdbc.execute("DROP TABLE IF EXISTS metadata_missing_table");
        DB.ds.clearMetadata("metadata_missing_table");
        DbException failure=assertThrows(DbException.class, () -> PojoCache.getIdInfo(MissingEntity.class));
        assertNotNull(failure.getCause());
        assertTrue(failure.getCause() instanceof java.sql.SQLException);
    }

    @Test
    public void getIdName_withTableId() {
        String idName = PojoCache.getIdFieldName(SysSql.class);
        assertEquals("id", idName);
    }

    @Test
    public void getIdName_noAnnotationButNamedId() {
        String idDbName = PojoCache.getIdFieldName(User.class);
        assertEquals("id", idDbName);
    }
    @Test
    public void getIdName_noAnnotationButNamedId2() {
        String idName = PojoCache.getIdFieldName(TestUser.class);
        assertEquals("id", idName);
    }

    @Test
    public void getIdInfo_returnsFieldAndName() {
        IdInfo idInfo = PojoCache.getIdInfo(Orders.class);
        assertNotNull(idInfo);
        assertNotNull(idInfo.getField());
        assertEquals("id", idInfo.getField().getName());
        assertEquals("id", idInfo.getDbName());
    }

    @Test
    public void getIdInfo_cacheConsistency() {
        IdInfo idInfo1 = PojoCache.getIdInfo(Menu.class);
        IdInfo idInfo2 = PojoCache.getIdInfo(Menu.class);
        assertSame(idInfo1.getField(), idInfo2.getField(), "Field 实例应来自缓存");
        assertEquals(idInfo1.getDbName(), idInfo2.getDbName());
    }
}
