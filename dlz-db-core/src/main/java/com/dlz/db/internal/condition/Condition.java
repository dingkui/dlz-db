package com.dlz.db.internal.condition;

import com.dlz.db.internal.enums.DbBuildEnum;
import com.dlz.db.internal.inf.ICondAddByFn;
import com.dlz.db.internal.inf.ICondAddByKey;
import com.dlz.db.internal.inf.ICondAndOr;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.kit.json.JSONMap;

import java.util.ArrayList;
import java.util.List;

public class Condition implements ICondAndOr<Condition>, ICondAddByKey<Condition>, ICondAddByFn<Condition>, Cloneable {
    String runSql;
    JSONMap paras = new JSONMap();
    private JSONMap scopedParas;
    List<Condition> children = new ArrayList<>();
    private DbBuildEnum builder;
    private final String tableName;
    private String equalityColumn;

    /** 仅由结构化等值条件记录；不根据 SQL 文本推断唯一定位。 */
    public Condition equalityColumn(String column) { this.equalityColumn=column; return this; }

    public java.util.Set<String> getEqualityColumns() {
        java.util.Set<String> columns=new java.util.HashSet<>();
        if (equalityColumn!=null) columns.add(comparisonColumn(equalityColumn));
        if (builder==DbBuildEnum.where || builder==DbBuildEnum.muAnd || builder==DbBuildEnum.ands) {
            // 旧内部 OR 前缀会改变同层连接关系，保守地不认定这一层的等值约束。
            if (children.stream().anyMatch(child->child.builder==DbBuildEnum.ors)) return java.util.Collections.emptySet();
            for (Condition child:children) columns.addAll(child.getEqualityColumns());
        }
        return columns;
    }

    public Condition(DbBuildEnum builder, String tableName) {
        this(tableName);
        this.builder = builder;
    }

    public Condition(String tableName) {
        this.tableName = tableName;
    }

    private void make(ParaMap pm) {
        if (builder != null) {
//            if (builder == DbBuildEnum.sql || builder == DbBuildEnum.apply) {
            if (builder == DbBuildEnum.sql) {
                bindParas(pm);
                return;
            }
            if (children.isEmpty()) {
                runSql = "";
//                runsql = runsql.replace("sql", "false");
                return;
            }
            String join = builder == DbBuildEnum.muOr ? "OR" : "AND";
            StringBuilder sub = new StringBuilder();
            for (Condition child : children) {
                String sql = child.getRunsql(pm);
                if (sql == null || sql.isEmpty()) continue;
                String connector = join;
                // 旧前缀节点只决定本节点的连接词，不替换 SQL 内部文本。
                if (child.builder == DbBuildEnum.ands || child.builder == DbBuildEnum.ors) {
                    connector = child.builder == DbBuildEnum.ands ? "AND" : "OR";
                    sql = sql.substring(connector.length() + 1);
                }
                if (sub.length() > 0) sub.append(' ').append(connector).append(' ');
                sub.append(sql);
            }
            String text = sub.toString();
            if (!text.isEmpty() && children.size() > 1 && builder != DbBuildEnum.where) {
                text = "(" + text + ")";
            }
            runSql = builder.buildSql(text);
            return;
        }
        bindParas(pm);
    }

    public static Condition where(String tableName) {
        return DbBuildEnum.where.build(tableName);
    }
    public static Condition where() {
        return DbBuildEnum.where.build(null);
    }

    public Condition clone() {
        Condition condition = new Condition(tableName);
        condition.builder = builder;
        condition.equalityColumn = equalityColumn;
        condition.paras.putAll(paras);
        if (scopedParas != null) {
            condition.scopedParas = new JSONMap();
            condition.scopedParas.putAll(scopedParas);
        }
        for (Condition child : children) condition.children.add(child.clone());
        condition.runSql = runSql;
        return condition;
    }

    public String getRunsql(ParaMap pm) {
        make(pm);
        return runSql;
    }

    public Condition setRunSql(String runSql) {
        this.runSql = runSql;
        return this;
    }

    private void bindParas(ParaMap pm) {
        pm.addParas(paras);
        if (scopedParas != null) pm.addScopedParas(scopedParas);
    }

    /** 记录插件内部绑定值，与调用方提供的命名参数区分。 */
    public Condition addScopedPara(String key, Object value) {
        if (scopedParas == null) scopedParas = new JSONMap();
        scopedParas.put(key, value);
        return this;
    }
    public Condition addPara(String key, Object value) {
        paras.put(key, value);
        return this;
    }

    public Condition addParas(JSONMap paras) {
        this.paras.putAll(paras);
        return this;
    }

    @Override
    public Condition me() {
        return this;
    }

    public void addChildren(Condition child) {
        if (!child.children.isEmpty()) {
            children.addAll(child.children);
        } else {
            children.add(child);
        }
    }

    @Override
    public String getTableName() {
        return tableName;
    }

    public boolean isContainCondition(String column) {
        return children.stream().anyMatch(item -> item.runSql.startsWith(column + " "));
    }

    private static final java.util.regex.Pattern ORDINARY_COLUMN =
            java.util.regex.Pattern.compile("[a-zA-Z0-9_.]+");

    /** 只归一化普通列名的比较形式；带引号的标识符和实际 SQL 保持原样。 */
    private static String comparisonColumn(String column) {
        return ORDINARY_COLUMN.matcher(column).matches() ? column.toLowerCase(java.util.Locale.ROOT) : column;
    }

    /** 顶层条件列的比较名；普通列名使用小写，供桩点避免重复注入。 */
    public java.util.Set<String> getColumns() {
        java.util.Set<String> columns = new java.util.HashSet<>();
        for (Condition child : children) {
            if (child.runSql != null) {
                int spaceIndex = child.runSql.indexOf(' ');
                if (spaceIndex > 0) {
                    columns.add(comparisonColumn(child.runSql.substring(0, spaceIndex)));
                }
            }
        }
        return columns;
    }
}
