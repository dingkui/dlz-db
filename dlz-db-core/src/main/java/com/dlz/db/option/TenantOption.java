package com.dlz.db.option;

import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.TenantPlugin;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.kit.json.JSONMap;
import java.util.*;

/** 租户条件、补值和输入约束共用一次规则与身份快照。 */
public final class TenantOption implements DbOption, WherePoint, InsertFieldPoint, UpdateFieldPoint, WriteValidationPoint {
    private final TenantPlugin plugin;
    private final Object valueKey=new Object();
    public TenantOption(TenantPlugin plugin) { this.plugin=Objects.requireNonNull(plugin,"租户插件不能为空"); }
    public String key() { return "tenant"; }

    private TenantPlugin.Rule rule(CrudContext context) {
        return context.once(this,()->{
            TenantPlugin.Rule rule=plugin.rule(context);
            if (rule != null) {
                if (!context.hasColumn(rule.getColumn())) throw new DbParameterException("租户列不存在："+rule.getColumn());
                if (rule.getTenantId()==null) throw new DbParameterException("当前租户身份不能为空");
                literal(rule.getTenantId());
            }
            return rule==null ? null : new TenantPlugin.Rule(PojoCache.resolveColumn(context.getTableName(),rule.getColumn()),rule.getTenantId());
        });
    }
    private Object trusted(CrudContext context,TenantPlugin.Rule rule) {
        return context.once(valueKey,()->DbConvertUtil.getVal4Db(context.getTableName(),rule.getColumn(),rule.getTenantId()));
    }
    private static void literal(Object value) {
        if (value instanceof String && ((String)value).startsWith("sql:"))
            throw new DbParameterException("租户值必须是普通值，不能使用 SQL 表达式");
    }
    private boolean same(FieldContext context,TenantPlugin.Rule rule,Object value) {
        if (value==null) return false;
        literal(value);
        return Objects.deepEquals(trusted(context,rule),DbConvertUtil.getVal4Db(context.getTableName(),rule.getColumn(),value));
    }
    @Override public SqlFragment contributeWhere(CrudContext context) {
        TenantPlugin.Rule rule=rule(context);
        return rule==null ? null : SqlFragment.of(rule.getColumn()+" = #{dlzTenant}",
                new JSONMap().set("dlzTenant",trusted(context,rule)));
    }
    @Override public FieldContribution contributeInsertFields(FieldContext context) {
        TenantPlugin.Rule rule=rule(context);
        return rule==null ? FieldContribution.EMPTY : new FieldContribution(Collections.singletonList(
                new FieldValue(rule.getColumn(),trusted(context,rule))));
    }
    @Override public FieldContribution contributeUpdateFields(FieldContext context) {
        return context.isBatch() ? contributeInsertFields(context) : FieldContribution.EMPTY;
    }
    @Override public void validateWrite(FieldContext context) {
        TenantPlugin.Rule rule=rule(context);
        if (rule==null) return;
        String column=rule.getColumn();
        String inputColumn=ColumnNames.key(context.getInputValues(),column);
        if (context.getInputValues().containsKey(inputColumn)) {
            Object input=context.getInputValues().get(inputColumn);
            boolean beanUnset=input==null && context.getInputSources().get(inputColumn)==FieldSource.BEAN;
            if (!beanUnset && !same(context,rule,input)) throw new DbParameterException("写入租户与当前身份不一致："+column);
        }
        String writeColumn=ColumnNames.key(context.getWriteValues(),column);
        if (context.getSqlOperation()==DbOperation.INSERT && !context.getWriteValues().containsKey(writeColumn))
            throw new DbParameterException("最终插入值缺少租户字段："+column);
        if (context.getWriteValues().containsKey(writeColumn) && !same(context,rule,context.getWriteValues().get(writeColumn)))
            throw new DbParameterException("最终写入租户与当前身份不一致："+column);
    }
}
