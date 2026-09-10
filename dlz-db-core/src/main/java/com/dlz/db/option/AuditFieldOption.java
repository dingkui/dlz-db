package com.dlz.db.option;

import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.AuditFieldPlugin;
import com.dlz.db.util.DbConvertUtil;
import java.util.*;

/** 审计值只贡献给本次写入，服务端覆盖项在最终校验中必须兑现。 */
public final class AuditFieldOption implements DbOption, InsertFieldPoint, UpdateFieldPoint, WriteValidationPoint {
    private final AuditFieldPlugin plugin;
    public AuditFieldOption(AuditFieldPlugin plugin) {this.plugin=Objects.requireNonNull(plugin,"审计字段插件不能为空");}
    public String key() {return "auditFields";}
    public boolean supports(DbOperation operation) {return operation!=DbOperation.SELECT;}

    private List<FieldValue> fields(FieldContext context) {
        if (context.getSqlOperation()==DbOperation.DELETE) return Collections.emptyList();
        AuditFieldPlugin.Rule rule=context.once(this,()->plugin.rule(context));
        if (rule==null) return Collections.emptyList();
        List<FieldValue> fields=context.getSqlOperation()==DbOperation.INSERT ? rule.getInsertFields() : rule.getUpdateFields();
        for (FieldValue field:fields)
            if (!context.hasColumn(field.getFieldName())) throw new DbParameterException("审计列不存在："+field.getFieldName());
        return fields;
    }
    @Override public FieldContribution contributeInsertFields(FieldContext context) {
        return new FieldContribution(fields(context));
    }
    @Override public FieldContribution contributeUpdateFields(FieldContext context) {
        return new FieldContribution(fields(context));
    }
    @Override public void validateWrite(FieldContext context) {
        for (FieldValue field:fields(context)) {
            if (!field.isReplace()) continue;
            String column=ColumnNames.key(context.getWriteValues(),PojoCache.resolveColumn(context.getTableName(),field.getFieldName()));
            if (!context.getWriteValues().containsKey(column)
                    || !Objects.deepEquals(DbConvertUtil.getVal4Db(context.getTableName(),column,field.getValue()),
                            DbConvertUtil.getVal4Db(context.getTableName(),column,context.getWriteValues().get(column))))
                throw new DbParameterException("服务端审计字段未按规则写入："+column);
        }
    }
}
