package com.dlz.test.db.cases.modal.options;

import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.DataPermissionPlugin;
import org.junit.jupiter.api.Test;
import java.io.*;
import static org.junit.jupiter.api.Assertions.*;

/** 配置选项往返后保持原语义；业务函数不自动获得序列化能力。 */
class DbOptionsSerializationTest {
    private DbOptions copy(DbOperation operation, DbOption... options) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(DbOptions.resolve(operation, options));
        }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return (DbOptions) input.readObject();
        }
    }

    @Test void builtInConstantsKeepTheirIdentityAndHasSemantics() throws Exception {
        DbOption[][] groups = {
                {InsertOption.IGNORE_NULL, InsertOption.INCLUDE_NULL},
                {UpdateOption.IGNORE_NULL, UpdateOption.INCLUDE_NULL},
                {DeleteOption.LOGIC, DeleteOption.PHYSICAL},
                {SelectOption.INCLUDE_DELETED, SelectOption.FOR_UPDATE}
        };
        DbOperation[] operations = {DbOperation.INSERT, DbOperation.UPDATE, DbOperation.DELETE, DbOperation.SELECT};
        for (int i=0; i<groups.length; i++) {
            for (DbOption option : groups[i]) {
                DbOptions restored = copy(operations[i], option);
                assertSame(option, restored.asList().get(0));
                assertTrue(restored.has(option));
                for (DbOption other : groups[i]) {
                    if (other != option) assertFalse(restored.has(other));
                }
            }
        }
    }

    @Test void restoredBindingsStillSelectTheSameBehavior() throws Exception {
        assertEquals(NullFieldMode.INCLUDE, copy(DbOperation.INSERT, InsertOption.INCLUDE_NULL)
                .getPointBindings().single(InsertNullFieldPoint.class).chooseInsertNullFields(null));
        assertEquals(NullFieldMode.IGNORE, copy(DbOperation.UPDATE, UpdateOption.IGNORE_NULL)
                .getPointBindings().single(UpdateNullFieldPoint.class).chooseUpdateNullFields(null));
        assertEquals(DeleteMode.PHYSICAL, copy(DbOperation.DELETE, DeleteOption.PHYSICAL)
                .getPointBindings().single(DeleteModePoint.class).chooseDeleteMode(null));
        DbOptions query = copy(DbOperation.SELECT, SelectOption.INCLUDE_DELETED, SelectOption.FOR_UPDATE);
        assertEquals(DeletedDataMode.INCLUDE, query.getPointBindings().single(DeletedDataPoint.class).chooseDeletedData(null));
        assertEquals(SelectLockMode.FOR_UPDATE, query.getPointBindings().single(SelectLockPoint.class).chooseSelectLock(null));
        LogicDeleteOption fixed = copy(DbOperation.DELETE, new LogicDeleteOption("deleted")).get(LogicDeleteOption.class);
        assertEquals("deleted", fixed.getDbColumnName());
        assertEquals(1, fixed.provideLogicDeleteValue(new ValueContext(DbOperation.DELETE,"unused","deleted","deleted",null,null)));
    }

    @Test void arbitraryBusinessFunctionsAreNotSilentlyDropped() {
        Object service = new Object();
        DataPermissionOption option = new DataPermissionOption(DataPermissionPlugin.of(context -> {
            service.toString();
            return DataPermissionPlugin.Rule.deny();
        }));
        assertThrows(NotSerializableException.class, () -> copy(DbOperation.SELECT, option));
    }
}