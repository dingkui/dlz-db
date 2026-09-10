package com.dlz.db.option;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.LogicDeletePlugin;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.kit.json.JSONMap;
import java.lang.reflect.Field;
import java.util.*;

/** 逻辑删除算法统一在 Option 中执行，规则与标记由插件提供。 */
public class LogicDeleteOption implements DbOption, WherePoint, InsertFieldPoint, UpdateFieldPoint, LogicDeleteValuePoint {
    private static final long serialVersionUID=1L;
    private final LogicDeletePlugin plugin;
    private final String dbColumnName, fieldName;

    /** 兼容原来的约定：含指定列的表适用，正常值 0，删除值 1。 */
    public LogicDeleteOption(String fieldName) {
        dbColumnName=DbConvertUtil.validateDbName(DbConvertUtil.toDbName(fieldName.toLowerCase(Locale.ROOT)),"逻辑删除列");
        this.fieldName=DbConvertUtil.toFieldName(dbColumnName);
        plugin=null;
    }
    public LogicDeleteOption(LogicDeletePlugin plugin) {
        this.plugin=Objects.requireNonNull(plugin,"逻辑删除插件不能为空");
        dbColumnName=null;fieldName=null;
    }
    public String key() { return "logicDelete"; }

    private LogicDeletePlugin.Rule rule(CrudContext context) {
        return context.once(this,()->{
            LogicDeletePlugin.Rule rule=plugin == null
                    ? context.hasColumn(dbColumnName) ? new LogicDeletePlugin.Rule(PojoCache.metadataColumn(context.getTableName(),dbColumnName),0,1) : null
                    : plugin.rule(context);
            if (rule != null && !context.hasColumn(rule.getColumn()))
                throw new DbParameterException("逻辑删除列不存在："+context.getTableName()+"."+rule.getColumn());
            return rule==null ? null : new LogicDeletePlugin.Rule(PojoCache.resolveColumn(context.getTableName(),rule.getColumn()),rule.getNormalValue(),rule.getDeletedValue());
        });
    }

    @Override public SqlFragment contributeWhere(CrudContext context) {
        LogicDeletePlugin.Rule rule=rule(context);
        if (rule == null) return null;
        DeletedDataPoint deleted=context.getOptions().getPointBindings().single(DeletedDataPoint.class);
        if (deleted != null && deleted.chooseDeletedData(context)==DeletedDataMode.INCLUDE) return null;
        DeleteModePoint mode=context.getOptions().getPointBindings().single(DeleteModePoint.class);
        if (mode != null && mode.chooseDeleteMode(context)==DeleteMode.PHYSICAL) return null;
        if (context.getWhereColumns().contains(ColumnNames.normalize(rule.getColumn()))) return null;
        if (rule.getNormalValue()==null) return SqlFragment.trusted(rule.getColumn()+" IS NULL");
        return SqlFragment.of(rule.getColumn()+" = #{logicDeleteValue}",new JSONMap().set("logicDeleteValue",
                DbConvertUtil.getVal4Db(context.getTableName(),rule.getColumn(),rule.getNormalValue())));
    }
    @Override public FieldContribution contributeInsertFields(FieldContext context) {
        LogicDeletePlugin.Rule rule=rule(context);
        if (rule == null || ColumnNames.contains(context.getFieldNames(),rule.getColumn())) return FieldContribution.EMPTY;
        return new FieldContribution(Collections.singletonList(new FieldValue(rule.getColumn(),rule.getNormalValue())));
    }
    @Override public FieldContribution contributeUpdateFields(FieldContext context) {
        return context.isBatch() ? contributeInsertFields(context) : FieldContribution.EMPTY;
    }
    @Override public FieldValue logicDelete(CrudContext context) {
        LogicDeletePlugin.Rule rule=rule(context);
        if (rule == null) return null;
        Object value=provideLogicDeleteValue(new ValueContext(DbOperation.DELETE,context.getTableName(),
                DbConvertUtil.toFieldName(rule.getColumn()),rule.getColumn(),rule.getDeletedValue(),null));
        return new FieldValue(rule.getColumn(),value,true);
    }
    /** 旧子类覆写标记值仍生效；新插件的值来自本次规则快照。 */
    @Override public Object provideLogicDeleteValue(ValueContext context) {
        return plugin == null ? context.getOperation()==DbOperation.DELETE ? 1 : 0 : context.getValue();
    }

    /** 以下仅保留固定列构造方式的兼容读取，核心执行不依赖这些辅助方法。 */
    public boolean isEnabled() { return true; }
    public String getDbColumnName() { return dbColumnName; }
    public String getFieldName() { return fieldName; }
    public boolean appliesTo(String table) { return dbColumnName != null && PojoCache.isColumnExists(table,dbColumnName); }
    public String getLogicDeleteField(String table) { return appliesTo(table) ? fieldName : null; }
    public Field getLogicDeleteField(String table,Class<?> entity) {
        return appliesTo(table) ? PojoCache.getLogicDeleteInfo(entity,fieldName) : null;
    }
}
