package com.dlz.db.plugin;

import com.dlz.db.option.*;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.util.DbConvertUtil;
import java.util.*;
import java.util.function.Function;

/** 客户端决定表和列是否适用，并提供当前可信租户；null 规则表示不适用。 */
@FunctionalInterface
public interface TenantPlugin extends DbOptionPlugin {
    Rule rule(CrudContext context);
    @Override default List<DbOption> defaultOptions() { return Collections.singletonList(new TenantOption(this)); }
    static TenantPlugin of(Function<CrudContext,Rule> rules) {
        Objects.requireNonNull(rules,"规则函数不能为空");
        return rules::apply;
    }
    final class Rule {
        private final String column;
        private final Object tenantId;
        public Rule(String column,Object tenantId) {
            this.column=DbConvertUtil.validateDbName(DbConvertUtil.toDbName(column),"租户列");
            this.tenantId=tenantId;
        }
        public String getColumn() { return column; }
        public Object getTenantId() { return tenantId; }
    }
}
