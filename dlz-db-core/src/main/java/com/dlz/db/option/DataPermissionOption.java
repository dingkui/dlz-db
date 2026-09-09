package com.dlz.db.option;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.condition.Condition;
import com.dlz.db.internal.enums.DbBuildEnum;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.option.point.WherePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.plugin.DataPermissionPlugin;
import com.dlz.db.sql.SqlFragment;
import java.util.Objects;

/** SELECT/UPDATE/DELETE 的行级权限过滤，不承担 INSERT 或字段权限。 */
public final class DataPermissionOption implements DbOption, WherePoint {
    private final DataPermissionPlugin plugin;
    public DataPermissionOption(DataPermissionPlugin plugin) {this.plugin=Objects.requireNonNull(plugin,"权限插件不能为空");}
    public String key() {return "dataPermission";}
    public boolean supports(DbOperation operation) {return operation!=DbOperation.INSERT;}

    @Override public SqlFragment contributeWhere(CrudContext context) {
        return context.once(this,()->{
            DataPermissionPlugin.Rule rule=plugin.rule(context);
            if (rule==null) throw new DbParameterException("必须明确返回权限决定，不能返回 null");
            switch (rule.getDecision()) {
                case NOT_APPLICABLE:
                case ALL: return null;
                case DENY: return SqlFragment.trusted("1 = 0");
                case FILTER:
                    // 本次只展开一次条件与参数，分页后半段不再读取可变的业务参数 Map。
                    SqlFragment filter=rule.getFilter();
                    Condition prepared=DbBuildEnum.scopedSql(context.getTableName(),filter.sql(),filter.getParas());
                    if (prepared==null) throw new DbParameterException("权限条件展开后为空，请明确返回 ALL 或 NOT_APPLICABLE");
                    ParaMap<?> parameters=new ParaMap<>();
                    String sql=prepared.getRunsql(parameters);
                    if (sql==null || sql.trim().isEmpty()) throw new DbParameterException("权限条件展开后不能为空");
                    return SqlFragment.of(sql,parameters.getPara());
                default: throw new DbParameterException("未知权限决定");
            }
        });
    }
}
