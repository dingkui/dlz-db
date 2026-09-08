package com.dlz.db.wrapper;

import com.dlz.db.internal.sql.SqlText;
import com.dlz.db.internal.enums.DbBuildEnum;
import com.dlz.db.util.SqlUtil;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.option.point.UpdateNullFieldPoint;
import com.dlz.db.option.DbOption;
import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.core.anno.IdType;
import com.dlz.db.internal.condition.Condition;
import com.dlz.db.internal.mapper.dbtype.TableColumnMapper;
import com.dlz.db.option.DbOperation;
import com.dlz.db.option.DbOptions;
import com.dlz.db.option.point.InsertFieldPoint;
import com.dlz.db.option.point.SelectLockPoint;
import com.dlz.db.option.point.WherePoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.context.FieldContribution;
import com.dlz.db.option.point.context.FieldContext;
import com.dlz.db.option.point.context.FieldValue;
import com.dlz.db.option.point.context.SelectLockMode;
import com.dlz.db.sql.SqlFragment;
import com.dlz.db.internal.para.AParaTable;
import com.dlz.db.internal.para.AQuery;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.bean.IdInfo;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.kit.exception.SystemException;
import com.dlz.kit.json.JSONMap;
import com.dlz.kit.util.StringUtils;
import com.dlz.kit.util.system.FieldReflections;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


/**
 * sql操作Util
 *
 * @author ding_kui 2010-12-14
 */
@Slf4j
public class WrapperBuildUtil {
    public static final String MAKER_SQL_INSERT = "INSERT INTO ${tableName}(${columns}) VALUES(${values})";
    public static final String MAKER_SQL_DELETE = "DELETE FROM ${tableName} ${where}";
    public static final String MAKER_SQL_UPDATE = "UPDATE ${tableName} SET ${sets} ${where}";
    public static final String MAKER_SQL_SEARCH = "SELECT ${columns} FROM ${tableName} t ${where} ${otherwhere}";

    private static final String MAKER_TABLE_NAME = "tableName";
    private static final String MAKER_COLUMNS = "columns";
    private static final String MAKER_VALUES = "values";
    private static final String MAKER_STR_SETS = "sets";
    private static final String MAKER_WHERE = "where";
    private static final String MAKER_OTHER_WHERE = "otherwhere";


    private static String selectLockSql(SelectLockMode lockMode) {
        if (lockMode == SelectLockMode.FOR_UPDATE) {
            return "FOR UPDATE";
        }
        if (lockMode == SelectLockMode.FOR_SHARE) {
            return "FOR SHARE";
        }
        return "";
    }

    /**
     * 生成查询条件sql

     *
     */
    public static void buildSql(AParaTable maker) {
        DbOptions effective = DBHolder.effectiveOptions(maker, operation(maker));
        maker.getSqlItem().setSqlKey(maker.getSql());
        maker.addPara(MAKER_TABLE_NAME, maker.getTableName());
        if (maker instanceof AQuery) {
            buildWhere((AQuery) maker, effective);
        }
        if (maker instanceof TableQuery) {
            buildWhereColumns((TableQuery) maker);
            SelectLockPoint lockPoint = effective.getPointBindings()
                    .single(SelectLockPoint.class);

            SelectLockMode lockMode = lockPoint == null ? SelectLockMode.NONE
                    : lockPoint.chooseSelectLock(new CrudContext(DbOperation.SELECT,
                            maker.getTableName(), null, effective));
            maker.addPara(MAKER_OTHER_WHERE, selectLockSql(lockMode));
        }

        if (maker instanceof TableUpdate) {
            buildUpdateSql((TableUpdate) maker, effective);
        }
        if (maker instanceof TableInsert) {
            buildInsertSql((TableInsert) maker, effective);
        }
    }

    /**
     * 生成查询条件sql
     *
     */
    public static void buildWhereColumns(TableQuery maker) {
        maker.addPara(MAKER_COLUMNS, maker.columns);
    }

    private static DbOperation operation(AParaTable<?> maker) {
        return maker instanceof TableInsert ? DbOperation.INSERT
                : maker instanceof TableUpdate ? DbOperation.UPDATE
                : maker instanceof TableDelete ? DbOperation.DELETE : DbOperation.SELECT;
    }

    /**
     * 生成查询条件sql
     * <p>先应用拦截器供给的默认 Option 中实现的 {@link WherePoint} 桩点，
     * 再生成最终 WHERE 子句。
     */
    public static void buildWhere(AQuery maker) {
        buildWhere(maker, DBHolder.effectiveOptions(maker, operation(maker)));
    }

    private static void buildWhere(AQuery maker, DbOptions effective) {
        // 应用桩点：逻辑删除/租户/权限 等自动注入 WHERE 条件
        Condition condition = maker.where().clone();
        applyWherePoints(maker, condition, effective);
        String where = condition.getRunsql(maker);
        if (!maker.isAllowFullQuery() && StringUtils.isEmpty(where)) {
            where = "WHERE false";
        }
        maker.addPara(MAKER_WHERE, where);
    }

    /**
     * 应用 WherePoint 桩点：合并拦截器供给的默认 Option 与调用点 Option，
     * 将各桩点返回的 SQL 片段并入 WHERE 条件树。
     */
    private static void applyWherePoints(AQuery maker, Condition condition, DbOptions effective) {
        final DbOperation operation = effective.getOperation();
        final List<WherePoint> points = effective.getPointBindings().merge(WherePoint.class);
        if (points.isEmpty()) {
            return;
        }
        final CrudContext context = new CrudContext(operation, maker.getTableName(), null, effective,
                condition.getColumns());
        for (WherePoint point : points) {
            SqlFragment fragment = point.contributeWhere(context);
            if (fragment != null) {
                appendWhereFragment(condition, fragment);
            }
        }
    }

    /** 固定列批量更新仍按主键匹配，额外条件与本次插件过滤共同限制目标行。 */
    static JdbcItem buildBatchWhere(TableUpdate maker) {
        if (!maker.updateSets.isEmpty() || !maker.mappedValues.isEmpty()) {
            throw new DbParameterException("批量更新使用每条数据的完整字段，不支持同时设置 SET 值");
        }
        DbOptions effective = DBHolder.effectiveOptions(maker, DbOperation.UPDATE);
        for (DbOption option : effective.asList()) {
            if (!option.supports(DbOperation.UPDATE) || !(option instanceof WherePoint)
                    || option instanceof UpdateNullFieldPoint) {
                throw new DbParameterException("批量更新仅支持 WHERE 过滤选项，不支持：" + option.key());
            }
        }
        Condition condition = maker.where().clone();
        applyWherePoints(maker, condition, effective);
        ParaMap<?> params = new ParaMap<>();
        params.addParas(maker.getPara());
        String where = condition.getRunsql(params);
        where = SqlUtil.getConditionStr(where, params.getPara());
        where = SqlUtil.replaceSql(where, params.getPara(), 0);
        where = SqlText.compact(where).trim();
        params.getSqlItem().setSqlRun(where.isEmpty() ? "" : " AND (" + where.substring(5).trim() + ")");
        return SqlUtil.dealParmToJdbc(params);
    }

    static Object[] appendBatchWhere(Object[] values, JdbcItem where) {
        Object[] result = java.util.Arrays.copyOf(values, values.length + where.paras.length);
        System.arraycopy(where.paras, 0, result, values.length, where.paras.length);
        return result;
    }
    /** 将桩点片段作为独立子条件并入 WHERE（参数一并注册）。 */
    private static void appendWhereFragment(Condition where, SqlFragment fragment) {
        // 复用独立 SQL 条件的括号与可选片段处理，避免 OR 越过外层 AND。
        Condition child = DbBuildEnum.scopedSql(where.getTableName(), fragment.sql(), fragment.getParas());
        if (child != null) where.addChildren(child);
    }

    /**
     * 生成掺入sql
     * <p>先应用拦截器供给的默认 Option 中实现的 {@link InsertFieldPoint} 桩点，
     * 再生成最终 INSERT 语句。
     */
    public static void buildInsertSql(TableInsert maker) {
        buildInsertSql(maker, DBHolder.effectiveOptions(maker, DbOperation.INSERT));
    }

    private static void buildInsertSql(TableInsert maker, DbOptions effective) {
        StringBuilder sbColumns = new StringBuilder();
        StringBuilder sbValues = new StringBuilder();
        final Map<String, Object> insertValues = maker.valuesForBuild(effective);
        if (insertValues.isEmpty()) {
            throw new SystemException("插入字段信息未设置");
        }
        // 应用桩点：逻辑删除/租户 等自动注入插入字段
        final String tableName = maker.getTableName();
        applyInsertFieldPoints(tableName, insertValues, effective);
        for (Map.Entry<String, Object> entry : insertValues.entrySet()) {
            String paraName = entry.getKey();
            Object value = entry.getValue();
            String columnName = paraName.replaceAll("`", "");

            if (sbColumns.length() > 0) {
                sbColumns.append(',');
                sbValues.append(',');
            }
            sbColumns.append(paraName);
            if (appendSql(sbValues, value, columnName)) continue;
            maker.addPara(columnName, value == null
                    ? null
                    : DbConvertUtil.getVal4Db(tableName, columnName, value));
        }
        maker.addPara(MAKER_COLUMNS, sbColumns.toString());
        maker.addPara(MAKER_VALUES, sbValues.toString());
        maker.addPara(MAKER_TABLE_NAME, tableName);
    }

    /**
     * 应用 InsertFieldPoint 桩点：合并拦截器供给的默认 Option 与调用点 Option，
     * 将各桩点贡献的字段值并入插入字段（调用点已设置的同名字段优先）。
     */
    private static void applyInsertFieldPoints(String tableName, Map<String, Object> insertValues, DbOptions effective) {
        applyInsertFieldPoints(tableName, null, insertValues, effective);
    }

    static void applyInsertFieldPoints(String tableName, Class<?> entityType, Map<String, Object> insertValues, DbOptions effective) {
        final List<InsertFieldPoint> points = effective.getPointBindings().merge(InsertFieldPoint.class);
        if (points.isEmpty()) {
            return;
        }
        final FieldContext context = new FieldContext(DbOperation.INSERT, tableName, entityType,
                new ArrayList<>(insertValues.keySet()));
        for (InsertFieldPoint point : points) {
            FieldContribution contribution = point.contributeInsertFields(context);
            for (FieldValue value : contribution.getWriteValues()) {
                if (!insertValues.containsKey(value.getFieldName())) {
                    insertValues.put(value.getFieldName(), value.getValue());
                }
            }
        }
    }

    /**
     * 生成更新信息
     *
     */
    public static void buildUpdateSql(TableUpdate maker) {
        buildUpdateSql(maker, DBHolder.effectiveOptions(maker, DbOperation.UPDATE));
    }

    private static void buildUpdateSql(TableUpdate maker, DbOptions options) {
        Map<String, Object> values = maker.valuesForBuild(options);
        StringBuilder sbSets = new StringBuilder();
        if (values.isEmpty()) {
            throw new SystemException("更新字段信息未设置");
        }
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String paraName = entry.getKey();
            Object value = entry.getValue();
            String columnName = paraName.replaceAll("`", "");

            if (sbSets.length() > 0) {
                sbSets.append(",");
            }
            sbSets.append(paraName);
            sbSets.append('=');
            if (appendSql(sbSets, value, columnName)) continue;
            maker.addPara(columnName, DbConvertUtil.getVal4Db(maker.getTableName(), columnName, value));
        }
        maker.addPara(MAKER_STR_SETS, sbSets.toString());
    }

    private static boolean appendSql(StringBuilder sbSets, Object value, String columnName) {
        if (value instanceof String) {
            String v = (String) value;
            if (v.startsWith("sql:")) {
                sbSets.append(DbConvertUtil.requireSqlExpression(
                        DbConvertUtil.toDbNames(v.substring(4))));
                return true;
            }
        }
        sbSets.append("#{").append(columnName).append("}");
        return false;
    }


    /** 批量 INSERT 只接入字段补充，固定列路径不接受单条空值策略。 */
    static DbOptions batchInsertOptions(AParaTable<?> maker) {
        DbOptions effective = DBHolder.effectiveOptions(maker, DbOperation.INSERT);
        for (DbOption option : effective.asList()) {
            if (!option.supports(DbOperation.INSERT) || !(option instanceof InsertFieldPoint)
                    || option instanceof com.dlz.db.option.point.InsertNullFieldPoint) {
                throw new DbParameterException("批量插入仅支持字段补充选项，不支持：" + option.key());
            }
        }
        return effective;
    }

    /** 每个分批先补齐字段再组装同一列集合，不修改调用方对象。 */
    static int[] executeBatchInsert(String table, Class<?> entityType, List<String> baseColumns,
                                    List<Map<String, Object>> rows, DbOptions options) {
        HashMap<String, Integer> metadata = PojoCache.getTableColumnsInfo(table);
        HashMap<String, Integer> columns = new java.util.LinkedHashMap<>();
        for (String column : baseColumns) columns.put(column, metadata.get(column));
        for (Map<String, Object> row : rows) {
            applyInsertFieldPoints(table, entityType, row, options);
            for (String column : row.keySet()) {
                if (!metadata.containsKey(column)) {
                    throw new DbParameterException("批量插入字段不存在：" + table + "." + column);
                }
                columns.putIfAbsent(column, metadata.get(column));
            }
        }
        List<Object[]> params = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            Object[] values = new Object[columns.size()];
            int index = 0;
            for (Map.Entry<String, Integer> column : columns.entrySet()) {
                values[index++] = TableColumnMapper.cover(column.getValue(), row.get(column.getKey()));
            }
            params.add(values);
        }
        return DBHolder.getSqlExecutor().batch(buildInsertSql(table, columns), params);
    }

    public static String buildInsertSql(String dbName, List<Field> fields) {
        DbConvertUtil.validateDbName(dbName, "表名");
        List<String> fieldsPart = new ArrayList<>();
        List<String> placeHolder = new ArrayList<>();
        for (Field field : fields) {
            String dbColumnName = PojoCache.getDbName(field);
            if (!dbColumnName.equals("")) {
                DbConvertUtil.validateDbName(dbColumnName, "字段名");
                fieldsPart.add(dbColumnName);
                placeHolder.add("?");
            }
        }
        return "INSERT INTO " + dbName + " (" + StringUtils.join(",", fieldsPart) + ") VALUES (" + StringUtils.join(",", placeHolder) + ")";
    }
    public static String buildInsertSql(String dbName, HashMap<String, Integer> fields) {
        DbConvertUtil.validateDbName(dbName, "表名");
        List<String> fieldsPart = new ArrayList<>();
        List<String> placeHolder = new ArrayList<>();
        for (String dbColumnName : fields.keySet()) {
            if (!dbColumnName.equals("")) {
                DbConvertUtil.validateDbName(dbColumnName, "字段名");
                fieldsPart.add(dbColumnName);
                placeHolder.add("?");
            }
        }
        return "INSERT INTO " + dbName + " (" + StringUtils.join(",", fieldsPart) + ") VALUES (" + StringUtils.join(",", placeHolder) + ")";
    }

    public static Object[] buildInsertParams(Object object, List<Field> fields) {
        List<Object> params = new ArrayList<>();
        for (Field field : fields) {
            String dbColumnName = PojoCache.getDbName(field);
            if (!dbColumnName.equals("")) {
                params.add(FieldReflections.getValue(object, field));
            }
        }
        return params.toArray();
    }

    public static Object[] buildInsertParams(JSONMap object, HashMap<String, Integer> fields) {
        List<Object> params = new ArrayList<>();
        for (Map.Entry<String, Integer> field : fields.entrySet()) {
             params.add(TableColumnMapper.cover(field.getValue(),object.get(field.getKey())));
        }
        return params.toArray();
    }

    public static String buildUpdateSql(String dbName, List<Field> fields, String idName) {
        DbConvertUtil.validateDbName(dbName, "表名");
        DbConvertUtil.validateDbName(idName, "主键字段");
        List<String> fieldsPart = new ArrayList<>();
        for (Field field : fields) {
            String dbColumnName = PojoCache.getDbName(field);
            if (!dbColumnName.equals(idName) && !dbColumnName.equals("")) {
                DbConvertUtil.validateDbName(dbColumnName, "字段名");
                fieldsPart.add(dbColumnName + "=?");
            }
        }
        return "UPDATE " + dbName + " SET " + StringUtils.join(",", fieldsPart) + " WHERE " + idName + " = ?";
    }

    public static Object[] buildUpdateParams(Object object, List<Field> fields, Field idField) {
        final Object value = FieldReflections.getValue(object, idField);
        if(value == null){
            throw new SystemException("更新操作"+idField.getName()+"不能为空");
        }
        List<Object> params = new ArrayList<>(fields.size());
        for (Field field : fields) {
            if (idField != field && !PojoCache.getDbName(field).equals("")) {
                params.add(FieldReflections.getValue(object, field));
            }
        }
        params.add(value);
        return params.toArray();
    }


    public static String buildUpdateSql(String dbName, HashMap<String, Integer> fields, String idName) {
        DbConvertUtil.validateDbName(dbName, "表名");
        DbConvertUtil.validateDbName(idName, "主键字段");
        List<String> fieldsPart = new ArrayList<>();
        for (String dbColumnName : fields.keySet()) {
            if (!dbColumnName.equals(idName) && !dbColumnName.equals("")) {
                DbConvertUtil.validateDbName(dbColumnName, "字段名");
                fieldsPart.add(dbColumnName + "=?");
            }
        }
        return "UPDATE " + dbName + " SET " + StringUtils.join(",", fieldsPart) + " WHERE " + idName + " = ?";
    }

    public static Object[] buildUpdateParams(JSONMap object, HashMap<String, Integer> fields, String idName) {
        final Object value = object.get(idName);
        if(value == null){
            throw new SystemException("更新操作"+idName+"不能为空");
        }
        List<Object> params = new ArrayList<>(fields.size());
        for (Map.Entry<String, Integer> field : fields.entrySet()) {
            if (!idName.equals(field.getKey())) {
                params.add(TableColumnMapper.cover(field.getValue(),object.get(field.getKey())));
            }
        }
        params.add(value);
        return params.toArray();
    }

    public static void fillAutoId(String dbName, IdInfo idInfo, Object obj) {
        final IdType idType = idInfo.getType();
        if (idType == null){
            return;
        }
        Object idValue = idInfo.getValue(obj);
        if(idValue != null){
            return;
        }
        if (idType == IdType.INPUT) {
            throw new SystemException(obj.getClass().getSimpleName() + "." + idInfo.getField().getName() + "为手动输入,不能为空");
        }
        if (idType == IdType.AUTO) {
            return;
        }
        if (idType == IdType.SEQ) {
            idInfo.setId(obj, DBHolder.sequence(dbName, idInfo.getDbName(), 1));
        }else{
            idInfo.setId(obj, idType.mkId());
        }
    }
    public static void fillAutoIds(String dbName, IdInfo idInfo, List<?> obj) {
        final IdType idType = idInfo.getType();
        if (idType == null || idType == IdType.AUTO) {
            return;
        }
        
        // 单次遍历：收集需要生成ID的对象
        List<Object> needIdList = new ArrayList<>();
        for (Object o : obj) {
            if (idInfo.getValue(o) == null) {
                needIdList.add(o);
            }
        }
        
        if (needIdList.isEmpty()) {
            return;
        }
        
        int count = needIdList.size();
        
        if (idType == IdType.INPUT) {
            throw new SystemException(obj.getClass().getSimpleName() + "." + idInfo.getDbName() + "为手动输入,不能为空");
        }
        
        if (idType == IdType.SEQ) {
            // sequence 返回本次号段末尾值，先换算为起点再依次分配。
            long startSeq = DBHolder.sequence(dbName, idInfo.getDbName(), count) - count + 1;
            for (int i = 0; i < count; i++) {
                idInfo.setId(needIdList.get(i), startSeq + i);
            }
        } else {
            // UUID/Snowflake等，逐个生成
            for (Object o : needIdList) {
                idInfo.setId(o, idType.mkId());
            }
        }
    }

}
