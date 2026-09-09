package com.dlz.test.db.cases.modal.options;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.holder.DefaultOptionRegistry;
import com.dlz.db.option.*;
import com.dlz.db.option.point.SelectLockPoint;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.DbOptionPlugin;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** 默认注册只执行一次，并在发布前校验操作与桩点冲突。 */
class DefaultOptionRegistryTest {
    @Test void legacyDynamicSupplyFailsAtRegistrationWithoutBeingInvoked() {
        DefaultOptionRegistry registry = new DefaultOptionRegistry();
        AtomicInteger calls = new AtomicInteger();
        com.dlz.db.interceptor.SqlBuildInterceptor old = (operation, table) -> {
            calls.incrementAndGet();
            return Collections.emptyList();
        };
        DbParameterException error = assertThrows(DbParameterException.class, () -> registry.register(old));
        assertTrue(error.getMessage().contains("DbOptionPlugin"));
        assertEquals(0,calls.get());
        assertTrue(registry.getOptions().isEmpty());
    }

    @Test void builtInLegacyNameStillContributesAStaticDefault() {
        DefaultOptionRegistry registry = new DefaultOptionRegistry();
        registry.register(new com.dlz.db.interceptor.LogicDeleteInterceptor("deleted"));
        assertNotNull(registry.effectiveOptions(DbOperation.DELETE,null).get(LogicDeleteOption.class));
    }

    static class Named implements DbOption {
        final String name;
        final DbOperation operation;
        Named(String name, DbOperation operation) { this.name=name; this.operation=operation; }
        public String key() { return name; }
        public boolean supports(DbOperation actual) { return actual==operation; }
    }
    static class Lock extends Named implements SelectLockPoint {
        Lock(String name) { super(name,DbOperation.SELECT); }
        public SelectLockMode chooseSelectLock(CrudContext context) { return SelectLockMode.NONE; }
    }

    @Test void registrationRunsOnceAndCopiesTheSuppliedCollection() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        AtomicInteger calls=new AtomicInteger();
        Named option=new Named("scope",DbOperation.SELECT);
        List<DbOption> supplied=new ArrayList<>(Collections.singletonList(option));
        registry.register(()->{calls.incrementAndGet();return supplied;});
        supplied.clear();
        DbOptions first=registry.effectiveOptions(DbOperation.SELECT,null);
        assertSame(first,registry.effectiveOptions(DbOperation.SELECT,null));
        assertSame(option,first.asList().get(0));
        assertEquals(1,calls.get());
        assertThrows(UnsupportedOperationException.class,()->registry.getOptions().clear());
    }

    @Test void filterOperationBeforeChoosingTheFirstDefaultWithTheSameKey() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        Named select=new Named("scope",DbOperation.SELECT);
        Named update=new Named("scope",DbOperation.UPDATE);
        registry.register(DbOptionPlugin.of(select,update));
        assertSame(select,registry.effectiveOptions(DbOperation.SELECT,null).asList().get(0));
        assertSame(update,registry.effectiveOptions(DbOperation.UPDATE,null).asList().get(0));
    }

    @Test void callerOverridesDefaultWithoutMutatingTheRegistry() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        Named first=new Named("scope",DbOperation.SELECT);
        Named ignored=new Named("scope",DbOperation.SELECT);
        Named caller=new Named("scope",DbOperation.SELECT);
        registry.register(DbOptionPlugin.of(first));
        registry.register(DbOptionPlugin.of(ignored));
        assertSame(caller,registry.effectiveOptions(DbOperation.SELECT,
                DbOptions.resolve(DbOperation.SELECT,caller)).asList().get(0));
        assertSame(first,registry.effectiveOptions(DbOperation.SELECT,null).asList().get(0));
    }

    @Test void allEmptySnapshotsHaveTheRequestedOperation() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        for(DbOperation operation:DbOperation.values()) {
            assertEquals(operation,registry.effectiveOptions(operation,DbOptions.EMPTY).getOperation());
        }
    }

    @Test void aConflictingRegistrationPublishesNothing() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        Lock first=new Lock("first");
        registry.register(DbOptionPlugin.of(first));
        assertThrows(DbParameterException.class,()->registry.register(DbOptionPlugin.of(
                new Named("new",DbOperation.UPDATE),new Lock("second"))));
        assertEquals(Collections.singletonList(first),registry.getOptions());
        assertTrue(registry.effectiveOptions(DbOperation.UPDATE,null).isEmpty());
    }

    @Test void failedSupplierAndInvalidOptionsLeavePreviousDefaultsIntact() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        registry.register(DbOptionPlugin.of(new Named("first",DbOperation.SELECT)));
        assertThrows(IllegalStateException.class,()->registry.register(()->{throw new IllegalStateException("模拟注册失败");}));
        assertThrows(DbParameterException.class,()->registry.register(()->null));
        assertThrows(DbParameterException.class,()->registry.register(DbOptionPlugin.of((DbOption)null)));
        assertThrows(DbParameterException.class,()->registry.register(DbOptionPlugin.of(new Named("",DbOperation.SELECT))));
        assertEquals(1,registry.getOptions().size());
    }

    @Test void frozenRegistryRejectsBeforeCallingThePlugin() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        registry.freeze();
        AtomicInteger calls=new AtomicInteger();
        assertThrows(DbParameterException.class,()->registry.register(()->{calls.incrementAndGet();return Collections.emptyList();}));
        assertEquals(0,calls.get());
    }

    @Test void explicitOptionsForAnotherOperationAreRejected() {
        DefaultOptionRegistry registry=new DefaultOptionRegistry();
        assertThrows(DbParameterException.class,()->registry.effectiveOptions(DbOperation.UPDATE,
                DbOptions.resolve(DbOperation.SELECT,SelectOption.FOR_UPDATE)));
    }
}
