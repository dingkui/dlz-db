package com.dlz.db.plugin;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.option.*;
import com.dlz.db.option.point.context.*;
import com.dlz.db.util.DbConvertUtil;
import java.util.*;
import java.util.function.Function;

/** 在本次操作中提供字段映射及用户、时间等实际值；null 规则表示不适用。 */
@FunctionalInterface
public interface AuditFieldPlugin extends DbOptionPlugin {
    Rule rule(CrudContext context);
    @Override default List<DbOption> defaultOptions() {return Collections.singletonList(new AuditFieldOption(this));}
    static AuditFieldPlugin of(Function<CrudContext,Rule> rules) {
        Objects.requireNonNull(rules,"规则函数不能为空");
        return rules::apply;
    }
    final class Rule {
        private final List<FieldValue> insertFields,updateFields;
        /** 默认插入只补缺失字段，更新覆盖指定的服务端字段。 */
        public Rule(Map<String,Object> insert,Map<String,Object> update) {this(insert,update,false,true);}
        public Rule(Map<String,Object> insert,Map<String,Object> update,boolean replaceInsert,boolean replaceUpdate) {
            insertFields=fields(insert,replaceInsert);updateFields=fields(update,replaceUpdate);
        }
        /** 常见四字段映射；不需要的列传 null，插入时也初始化修改信息。 */
        public static Rule fields(String createdBy,String createdAt,String updatedBy,String updatedAt,Object user,Object time) {
            Map<String,Object> insert=new LinkedHashMap<>(),update=new LinkedHashMap<>();
            put(insert,createdBy,user);put(insert,createdAt,time);
            put(insert,updatedBy,user);put(insert,updatedAt,time);
            put(update,updatedBy,user);put(update,updatedAt,time);
            return new Rule(insert,update);
        }
        private static void put(Map<String,Object> values,String column,Object value) {
            if (column==null || column.trim().isEmpty()) return;
            if (values.containsKey(column) && !Objects.deepEquals(values.get(column),value))
                throw new IllegalArgumentException("审计字段映射冲突："+column);
            values.put(column,value);
        }
        private static List<FieldValue> fields(Map<String,Object> values,boolean replace) {
            List<FieldValue> fields=new ArrayList<>();
            Set<String> names=new HashSet<>();
            if (values != null) values.forEach((name,value)->{
                String column=DbConvertUtil.validateDbName(name,"审计列");
                if (!names.add(ColumnNames.normalize(column))) throw new IllegalArgumentException("重复审计列："+column);
                if (value instanceof String && ((String)value).startsWith("sql:"))
                    throw new IllegalArgumentException("审计字段需要实际值，请通过函数获取用户和时间");
                fields.add(new FieldValue(column,value,replace));
            });
            return Collections.unmodifiableList(fields);
        }
        public List<FieldValue> getInsertFields() {return insertFields;}
        public List<FieldValue> getUpdateFields() {return updateFields;}
    }
}
