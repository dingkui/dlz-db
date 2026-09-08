package com.dlz.test.db.cases.convertor;

import com.dlz.db.DB;
import com.dlz.db.wrapper.JdbcSelect;
import com.dlz.test.db.config.BaseDBTest;
import org.junit.jupiter.api.Test;
import java.io.*;
import static org.junit.jupiter.api.Assertions.*;

class QueryConvertSerializationTest extends BaseDBTest {
    private JdbcSelect copy(JdbcSelect query) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) { output.writeObject(query); }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (JdbcSelect) input.readObject();
        }
    }

    @Test void nativeConversionSurvivesSerializationAndRepeatedExecution() throws Exception {
        JdbcSelect query = DB.jdbc.selectWrapper("SELECT ? AS some_name", 7).convertNative();
        assertEquals(7, query.queryOne().getInt("some_name"));
        JdbcSelect restored = copy(query);
        assertEquals(7, restored.queryOne().getInt("some_name"));
        assertEquals(7, restored.queryOne().getInt("some_name"));
    }

    @Test void customSerializableConversionRetainsItsCapturedConfiguration() throws Exception {
        String prefix = "mapped_";
        JdbcSelect query = DB.jdbc.selectWrapper("SELECT 8 AS some_name").convert(column -> prefix + column);
        assertEquals(8, copy(query).queryOne().getInt("mapped_some_name"));
    }

    @Test void nonSerializableCapturedObjectsAreStillRejected() {
        Object state = new Object();
        JdbcSelect query = DB.jdbc.selectWrapper("SELECT 1").convert(column -> state.toString() + column);
        assertThrows(NotSerializableException.class, () -> copy(query));
    }
}