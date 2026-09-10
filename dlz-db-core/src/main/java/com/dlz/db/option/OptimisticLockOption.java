package com.dlz.db.option;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.exception.OptimisticLockException;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.option.point.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.plugin.OptimisticLockPlugin;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.kit.json.JSONMap;
import java.sql.Types;
import java.util.*;

/** 旧版本 WHERE、新版本 SET 与结果检查共用一次计划，构建过程不回写调用方。 */
public final class OptimisticLockOption implements DbOption, InsertFieldPoint, UpdateFieldPoint,
        WherePoint, WriteValidationPoint, AfterExecutionPoint {
    private final OptimisticLockPlugin plugin;
    private final Object planKey=new Object();
    public OptimisticLockOption(OptimisticLockPlugin plugin) {
        this.plugin=Objects.requireNonNull(plugin,"乐观锁插件不能为空");
    }
    public String key() {return "optimisticLock";}
    public boolean supports(DbOperation operation) {return operation!=DbOperation.SELECT;}

    private Plan plan(CrudContext context) {
        return context.once(planKey,()->{
            OptimisticLockPlugin.Rule rule=context.once(this,()->plugin.rule(context));
            if (rule==null) return null;
            if (context.isBatch() || context.getOperation()==DbOperation.DELETE)
                throw new DbParameterException("乐观锁首版不支持批量写入及删除，请在规则中明确操作范围");
            String column=PojoCache.resolveColumn(context.getTableName(),rule.getColumn());
            if (!context.hasColumn(column)) throw new DbParameterException("版本列不存在："+column);
            String inputColumn=ColumnNames.key(context.getInputValues(),column);
            Object input=context.getInputValues().get(inputColumn);
            if (context.getOperation()==DbOperation.INSERT) {
                boolean explicitNull=input==null && context.getInputValues().containsKey(inputColumn)
                        && (!(context instanceof FieldContext)
                        || ((FieldContext)context).getInputSources().get(inputColumn)!=FieldSource.BEAN);
                if (explicitNull) throw new DbParameterException("初始版本不能显式设置为 NULL");
                Object initial=input==null ? rule.getInitialVersion() : input;
                // initialVersion=null 表示不为 INSERT 提供版本管理。
                if (initial==null) return null;
                long value=version(context,column,initial,false);
                return new Plan(column,value,value);
            }
            List<String> keys=PojoCache.getTableInfo(context.getTableName()).getPrimaryKeys();
            if (keys==null || keys.size()!=1
                    || !context.getEqualityColumns().contains(ColumnNames.normalize(keys.get(0))))
                throw new DbParameterException("乐观锁更新必须使用单主键等值定位");
            Object expected=rule.getExpectedVersion()==null ? input : rule.getExpectedVersion();
            long old=version(context,column,expected,true);
            if (rule.getExpectedVersion()!=null && context.getInputValues().containsKey(inputColumn)
                    && (input==null || version(context,column,input,true)!=old))
                throw new DbParameterException("输入版本与规则预期版本不一致");
            return new Plan(column,old,old+1);
        });
    }

    private static long version(CrudContext context,String column,Object input,boolean increment) {
        if (!(input instanceof Byte || input instanceof Short || input instanceof Integer || input instanceof Long))
            throw new DbParameterException("版本必须是 Byte、Short、Integer 或 Long 类型的整数");
        long value=((Number)input).longValue();
        Integer type=PojoCache.getTableColumnType(context.getTableName(),column);
        long maximum;
        if (type!=null && type==Types.TINYINT) maximum=Byte.MAX_VALUE;
        else if (type!=null && type==Types.SMALLINT) maximum=Short.MAX_VALUE;
        else if (type!=null && type==Types.INTEGER) maximum=Integer.MAX_VALUE;
        else if (type!=null && type==Types.BIGINT) maximum=Long.MAX_VALUE;
        else throw new DbParameterException("版本列必须使用整数数据库类型");
        if (input instanceof Byte) maximum=Math.min(maximum,Byte.MAX_VALUE);
        if (input instanceof Short) maximum=Math.min(maximum,Short.MAX_VALUE);
        if (input instanceof Integer) maximum=Math.min(maximum,Integer.MAX_VALUE);
        if (value<0 || value>maximum || increment && value==maximum)
            throw new DbParameterException("版本值为负数或递增溢出："+column);
        return value;
    }

    @Override public SqlFragment contributeWhere(CrudContext context) {
        Plan plan=plan(context);
        return plan==null ? null : SqlFragment.of(plan.column+" = #{oldVersion}",
                new JSONMap("oldVersion",plan.oldVersion));
    }
    @Override public FieldContribution contributeInsertFields(FieldContext context) {return fields(context);}
    @Override public FieldContribution contributeUpdateFields(FieldContext context) {return fields(context);}
    private FieldContribution fields(FieldContext context) {
        Plan plan=plan(context);
        return new FieldContribution(plan==null ? Collections.emptyList()
                : Collections.singletonList(new FieldValue(plan.column,plan.newVersion,true)));
    }
    @Override public void validateWrite(FieldContext context) {
        Plan plan=plan(context);
        if (plan==null) return;
        String column=ColumnNames.key(context.getWriteValues(),plan.column);
        if (!context.getWriteValues().containsKey(column)
                || !Objects.equals(DbConvertUtil.getVal4Db(context.getTableName(),plan.column,plan.newVersion),
                    DbConvertUtil.getVal4Db(context.getTableName(),plan.column,context.getWriteValues().get(column))))
            throw new DbParameterException("版本字段未按乐观锁计划写入："+plan.column);
    }
    @Override public void afterExecution(ExecutionContext context) {
        if (context.getOperation()!=DbOperation.UPDATE || plan(context)==null) return;
        if (Long.valueOf(0).equals(context.getAffectedRows())) throw new OptimisticLockException(context.getTableName());
        if (!Long.valueOf(1).equals(context.getAffectedRows())) throw new DbParameterException("乐观更新未返回单行影响计数");
    }
    private static final class Plan {
        final String column;
        final long oldVersion,newVersion;
        Plan(String column,long oldVersion,long newVersion) {
            this.column=column;this.oldVersion=oldVersion;this.newVersion=newVersion;
        }
    }
}
