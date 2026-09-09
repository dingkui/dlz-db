package com.dlz.test.db.cases.helper.bean;

import com.dlz.db.DB;
import com.dlz.db.internal.bean.TableInfo;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.Test;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.*;

class SqlitePrimaryKeyMetadataTest extends BaseDBTest {
    @Test void compositeKeyKeepsEveryColumnInConstraintOrder() {
        String table="composite_key_order_case";
        DB.jdbc.execute("CREATE TABLE IF NOT EXISTS "+table+"(first_id INTEGER,second_id INTEGER,label TEXT,PRIMARY KEY(second_id,first_id))");
        TableInfo info=PojoCache.getTableInfo(table);
        assertEquals(Arrays.asList("second_id","first_id"),info.getPrimaryKeys());
        assertEquals(2,info.getPrimaryKeyColumns().size());
        assertThrows(RuntimeException.class,info::requireSinglePrimaryKey);
    }
}
