package com.dlz.db.plugin;

import com.dlz.db.option.DbOption;
import com.dlz.db.option.LogicDeleteOption;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.util.DbConvertUtil;
import java.util.*;
import java.util.function.Function;

/** 返回本次表和操作适用的逻辑删除规则；null 表示不适用。 */
@FunctionalInterface
public interface LogicDeletePlugin extends DbOptionPlugin {
    Rule rule(CrudContext context);
    @Override default List<DbOption> defaultOptions() { return Collections.singletonList(new LogicDeleteOption(this)); }
    static LogicDeletePlugin of(Function<CrudContext,Rule> rules) {
        Objects.requireNonNull(rules,"规则函数不能为空");
        return rules::apply;
    }

    final class Rule {
        private final String column;
        private final Object normalValue, deletedValue;
        public Rule(String column,Object normalValue,Object deletedValue) {
            this.column=DbConvertUtil.validateDbName(DbConvertUtil.toDbName(column),"逻辑删除列");
            if (Objects.deepEquals(normalValue,deletedValue)) throw new IllegalArgumentException("正常与删除标记不能相同");
            this.normalValue=normalValue;this.deletedValue=deletedValue;
        }
        public String getColumn() { return column; }
        public Object getNormalValue() { return normalValue; }
        public Object getDeletedValue() { return deletedValue; }
    }
}
