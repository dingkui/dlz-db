package com.dlz.db.plugin;

import com.dlz.db.option.*;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.util.DbConvertUtil;
import java.util.*;
import java.util.function.Function;

/** 单主键更新的整数版本规则；null 表示本表或本次操作不适用。 */
@FunctionalInterface
public interface OptimisticLockPlugin extends DbOptionPlugin {
    Rule rule(CrudContext context);
    @Override default List<DbOption> defaultOptions() {return Collections.singletonList(new OptimisticLockOption(this));}
    static OptimisticLockPlugin of(Function<CrudContext,Rule> rules) {
        Objects.requireNonNull(rules,"规则函数不能为空");
        return rules::apply;
    }
    final class Rule {
        private final String column;
        private final Number initialVersion, expectedVersion;
        public Rule(String column) {this(column,0,null);}
        public Rule(String column,Number initialVersion) {this(column,initialVersion,null);}
        /** expectedVersion 为 null 时从输入版本字段读取；不能从数据库读取最新版本替代旧版本。 */
        public Rule(String column,Number initialVersion,Number expectedVersion) {
            this.column=DbConvertUtil.validateDbName(DbConvertUtil.toDbName(column),"版本列");
            this.initialVersion=initialVersion;this.expectedVersion=expectedVersion;
        }
        public String getColumn() {return column;}
        public Number getInitialVersion() {return initialVersion;}
        public Number getExpectedVersion() {return expectedVersion;}
    }
}
