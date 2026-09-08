package com.dlz.db.internal.condition;

import com.dlz.db.internal.enums.DbBuildEnum;
import com.dlz.db.internal.inf.ICondAddByFn;
import com.dlz.db.internal.inf.ICondAddByKey;
import com.dlz.db.internal.inf.ICondAndOr;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.kit.json.JSONMap;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

public class Condition implements ICondAndOr<Condition>, ICondAddByKey<Condition>, ICondAddByFn<Condition>, Cloneable {
    String runSql;
    JSONMap paras = new JSONMap();
    private JSONMap scopedParas;
    List<Condition> children = new ArrayList<>();
    private DbBuildEnum builder;
    private final String tableName;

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
            String sub = children.stream()
                    .map(item -> item.getRunsql(pm))
                    .filter(item -> item != null && !item.isEmpty())
                    .collect(Collectors.joining(" " + join + " "));
            sub = sub.replaceAll(join + " AND", "AND").replaceAll(join + " OR", "OR");
            if (children.size() > 1 && builder != DbBuildEnum.where) {
                sub = "(" + sub + ")";
            }
            runSql = builder.buildSql(sub);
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

    /** 顶层条件中已声明的列名集合（供桩点避免重复注入）。 */
    public java.util.Set<String> getColumns() {
        java.util.Set<String> columns = new java.util.HashSet<>();
        for (Condition child : children) {
            if (child.runSql != null) {
                int spaceIndex = child.runSql.indexOf(' ');
                if (spaceIndex > 0) {
                    columns.add(child.runSql.substring(0, spaceIndex));
                }
            }
        }
        return columns;
    }
}
