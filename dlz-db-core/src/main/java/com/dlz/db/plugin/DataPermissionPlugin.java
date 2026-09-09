package com.dlz.db.plugin;

import com.dlz.db.option.*;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.sql.SqlFragment;
import java.util.*;
import java.util.function.Function;

/** 行级权限：必须明确返回权限决定，加载失败不能解释成全部权限。 */
@FunctionalInterface
public interface DataPermissionPlugin extends DbOptionPlugin {
    Rule rule(CrudContext context);
    @Override default List<DbOption> defaultOptions() { return Collections.singletonList(new DataPermissionOption(this)); }
    static DataPermissionPlugin of(Function<CrudContext,Rule> rules) {
        Objects.requireNonNull(rules,"规则函数不能为空");
        return rules::apply;
    }
    enum Decision { NOT_APPLICABLE, ALL, DENY, FILTER }
    final class Rule {
        private final Decision decision;
        private final SqlFragment filter;
        private Rule(Decision decision,SqlFragment filter) {this.decision=decision;this.filter=filter;}
        public static Rule notApplicable() {return new Rule(Decision.NOT_APPLICABLE,null);}
        public static Rule all() {return new Rule(Decision.ALL,null);}
        public static Rule deny() {return new Rule(Decision.DENY,null);}
        public static Rule filter(SqlFragment filter) {return new Rule(Decision.FILTER,Objects.requireNonNull(filter,"权限条件不能为空"));}
        public Decision getDecision() {return decision;}
        public SqlFragment getFilter() {return filter;}
    }
}
