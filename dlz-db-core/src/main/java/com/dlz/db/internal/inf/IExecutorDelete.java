package com.dlz.db.internal.inf;

import com.dlz.db.interceptor.DbPlugin;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.para.*;
import com.dlz.db.option.*;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.wrapper.*;
import java.util.*;

/** 删除决策由 Option 桩点提供，核心只负责物理删除或改写为 UPDATE。 */
public interface IExecutorDelete<ME extends IExecutorDelete> extends IExecutorUDI, ISqlQuery<ME> {
    String getTableName();

    default int execute() {
        return DBHolder.withOptions(this,DbOperation.DELETE,false,this::executeDelete);
    }

    default int executeDelete() {
        Object para=this instanceof AParaPojo ? ((AParaPojo<?,?>)this).getPm() : this;
        DbOptions effective=para instanceof AParaTable
                ? DBHolder.effectiveOptions((AParaTable<?>)para,DbOperation.DELETE)
                : DbPlugin.effectiveOptions(DbOperation.DELETE,getTableName(),userOptions(this));
        CrudContext context=new CrudContext(DbOperation.DELETE,getTableName(),entityType(this),effective);
        DeleteModePoint modePoint=effective.getPointBindings().single(DeleteModePoint.class);
        DeleteMode mode=modePoint == null ? null : modePoint.chooseDeleteMode(context);
        LogicDeleteValuePoint valuePoint=effective.getPointBindings().single(LogicDeleteValuePoint.class);
        if (mode != DeleteMode.PHYSICAL && valuePoint != null) {
            FieldValue marker=valuePoint.logicDelete(context);
            if (marker != null) return rewriteAsLogicDelete(this,effective,marker);
        }
        if (mode==DeleteMode.LOGICAL)
            throw new DbParameterException("表["+getTableName()+"]无法执行指定的逻辑删除");
        return DBHolder.rewriteDb(this,effective,service->service.execute(this));
    }

    static DbOptions userOptions(IExecutorDelete<?> executor) {
        return executor instanceof DbOptionAware ? ((DbOptionAware)executor).getDbOptions() : DbOptions.EMPTY;
    }
    static Class<?> entityType(IExecutorDelete<?> executor) {
        return executor instanceof AParaPojo ? ((AParaPojo<?,?>)executor).getBeanClass()
                : executor instanceof AParaTable ? ((AParaTable<?>)executor).getEntityType() : null;
    }

    static int rewriteAsLogicDelete(IExecutorDelete<?> executor,DbOptions options,FieldValue marker) {
        if (!com.dlz.db.internal.holder.PojoCache.isColumnExists(executor.getTableName(),marker.getFieldName()))
            throw new DbParameterException("逻辑删除标记列不存在："+marker.getFieldName());
        TableUpdate update=new TableUpdate(executor.getTableName()).options(options)
                // 删除桩点明确给出的标记必须完整写入，包括 NULL。
                .ignore((name,value)->false).set(marker.getFieldName(),marker.getValue())
                .where(executor.where()).setAllowFullQuery(executor.isAllowFullQuery());
        update.setEntityType(entityType(executor));
        if (executor instanceof TableDelete) update.getPara().putAll(((TableDelete)executor).getPara());
        else if (executor instanceof AParaPojo) update.getPara().putAll(((AParaPojo<?,?>)executor).getPm().getPara());
        return DBHolder.rewriteDb(update,options,service->service.execute(update));
    }

    /** 设置当前 Wrapper 的删除模式；false 移除显式物理模式，恢复默认 Option 决策。 */
    default ME ignoreLogicDelete(boolean ignore) {
        List<DbOption> selected=new ArrayList<>();
        for (DbOption option:userOptions(this).asList())
            if (!option.key().equals(DeleteOption.PHYSICAL.key())) selected.add(option);
        if (ignore) selected.add(DeleteOption.PHYSICAL);
        DbOptions options=DbOptions.resolve(DbOperation.DELETE,selected.toArray(new DbOption[0]));
        if (this instanceof AParaPojo) ((AParaPojo<?,?>)this).options(options);
        else if (this instanceof ParaMap) ((ParaMap<?>)this).options(options);
        else throw new DbParameterException("当前删除器不支持携带 Option");
        return me();
    }
}
