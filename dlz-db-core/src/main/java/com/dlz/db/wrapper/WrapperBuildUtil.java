package com.dlz.db.wrapper;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.db.internal.sql.SqlText;
import com.dlz.db.internal.enums.DbBuildEnum;
import com.dlz.db.util.SqlUtil;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.option.point.UpdateFieldPoint;
import com.dlz.db.option.point.WriteValidationPoint;
import com.dlz.db.option.point.context.FieldSource;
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
    public static final String MAKER_SQL_INSERT = "INSERT INTO ${_dlz_tableName}(${_dlz_columns}) VALUES(${_dlz_values})";
    public static final String MAKER_SQL_DELETE = "DELETE FROM ${_dlz_tableName} ${_dlz_where}";
    public static final String MAKER_SQL_UPDATE = "UPDATE ${_dlz_tableName} SET ${_dlz_sets} ${_dlz_where}";
    public static final String MAKER_SQL_SEARCH = "SELECT ${_dlz_columns} FROM ${_dlz_tableName} t ${_dlz_where} ${_dlz_otherwhere}";

    private static final String MAKER_TABLE_NAME = "_dlz_tableName";
    private static final String MAKER_COLUMNS = "_dlz_columns";
    private static final String MAKER_VALUES = "_dlz_values";
    private static final String MAKER_STR_SETS = "_dlz_sets";
    private static final String MAKER_WHERE = "_dlz_where";
    private static final String MAKER_OTHER_WHERE = "_dlz_otherwhere";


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
        DBHolder.buildWithOptions(maker, operation(maker), effective -> buildSql(maker, effective));
    }

    private static void buildSql(AParaTable maker, DbOptions effective) {
        maker.getSqlItem().setSqlKey(maker.getSql());
        maker.addScopedPara(MAKER_TABLE_NAME, maker.getTableName());
        if (maker instanceof AQuery) {
            buildWhere((AQuery) maker, effective);
        }
        if (maker instanceof TableQuery) {
            buildWhereColumns((TableQuery) maker);
            SelectLockPoint lockPoint = effective.getPointBindings()
                    .single(SelectLockPoint.class);

            SelectLockMode lockMode = lockPoint == null ? SelectLockMode.NONE
                    : lockPoint.chooseSelectLock(new CrudContext(DbOperation.SELECT,
                            maker.getTableName(), maker.getEntityType(), effective));
            maker.addScopedPara(MAKER_OTHER_WHERE, selectLockSql(lockMode));
        }

        if (maker instanceof TableUpdate) {
            buildUpdateSql((TableUpdate) maker, effective);
        }
        if (maker instanceof TableInsert) {
            buildInsertSql((TableInsert) maker, effective);
        }
        if (maker instanceof TableDelete) {
            validateFields(fieldContext(maker,DbOperation.DELETE,effective,java.util.Collections.emptyMap(),
                    java.util.Collections.emptyMap(),java.util.Collections.emptyMap(),java.util.Collections.emptyMap()));
        }
    }

    /**
     * 生成查询条件sql
     *
     */
    public static void buildWhereColumns(TableQuery maker) {
        String columns = maker.columns;
        Class<?> entity = maker.getEntityType();
        // 显式投影优先；只有实体声明排除字段时才展开默认星号，构建结果不写回 Wrapper。
        if ("*".equals(columns) && entity != null && FieldReflections.getFields(entity).stream()
                .anyMatch(field -> Boolean.FALSE.equals(com.dlz.db.internal.anno.proxy.TableFieldMeta.select(field)))) {
            columns = PojoCache.getBeanFields(entity).stream()
                    .filter(field -> !Boolean.FALSE.equals(com.dlz.db.internal.anno.proxy.TableFieldMeta.select(field)))
                    .map(field -> PojoCache.getDbName(maker.getTableName(), field))
                    .collect(java.util.stream.Collectors.joining(","));
            if (columns.isEmpty()) throw new DbParameterException("实体没有默认可查询字段，请显式指定 select 列");
        }
        maker.addScopedPara(MAKER_COLUMNS, columns);
    }

    private static DbOperation operation(AParaTable<?> maker) {
        return maker instanceof TableInsert ? DbOperation.INSERT
                : maker instanceof TableUpdate ? DbOperation.UPDATE
                : maker instanceof TableDelete ? DbOperation.DELETE : DbOperation.SELECT;
    }

    /**
     * 生成查询条件sql
     * <p>先应用注册的默认 Option 中实现的 {@link WherePoint} 桩点，
     * 再生成最终 WHERE 子句。
     */
    public static void buildWhere(AQuery maker) {
        DBHolder.buildWithOptions(maker, operation(maker), effective -> buildWhere(maker, effective));
    }

    private static void buildWhere(AQuery maker, DbOptions effective) {
        // 应用桩点：逻辑删除/租户/权限 等自动注入 WHERE 条件
        Condition condition = maker.where().clone();
        applyWherePoints(maker, condition, effective);
        String where = condition.getRunsql(maker);
        if (!maker.isAllowFullQuery() && StringUtils.isEmpty(where)) {
            where = "WHERE false";
        }
        maker.addScopedPara(MAKER_WHERE, where);
    }

    /**
     * 应用 WherePoint 桩点：合并注册的默认 Option 与调用点 Option，
     * 将各桩点返回的 SQL 片段并入 WHERE 条件树。
     */
    private static void applyWherePoints(AQuery maker, Condition condition, DbOptions effective) {
        final DbOperation operation = effective.getOperation();
        final List<WherePoint> points = effective.getPointBindings().merge(WherePoint.class);
        if (points.isEmpty()) {
            return;
        }
        final CrudContext context = new CrudContext(operation, maker.getTableName(), maker.getEntityType(), effective,
                condition.getColumns(), maker instanceof TableUpdate ? ((TableUpdate)maker).updateSets : null,
                condition.getEqualityColumns());
        for (WherePoint point : points) {
            SqlFragment fragment = point.contributeWhere(context);
            if (fragment != null) {
                appendWhereFragment(condition, fragment);
            }
        }
    }

    /** 固定列批量更新仍按主键匹配，额外条件与本次插件过滤共同限制目标行。 */
    static JdbcItem buildBatchWhere(TableUpdate maker) {
        if (!maker.updateSets.isEmpty()) {
            throw new DbParameterException("批量更新使用每条数据的完整字段，不支持同时设置 SET 值");
        }
        DbOptions effective = DBHolder.effectiveOptions(maker, DbOperation.UPDATE);
        Condition condition = maker.where().clone();
        applyWherePoints(maker, condition, effective);
        ParaMap<?> params = new ParaMap<>();
        maker.copyUserParasTo(params);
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
     * <p>先应用注册的默认 Option 中实现的 {@link InsertFieldPoint} 桩点，
     * 再生成最终 INSERT 语句。
     */
    public static void buildInsertSql(TableInsert maker) {
        DBHolder.buildWithOptions(maker, DbOperation.INSERT, effective -> buildInsertSql(maker, effective));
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
        validateFields(completeFields(maker, DbOperation.INSERT, maker.insertValues, insertValues, effective));
        for (Map.Entry<String, Object> entry : insertValues.entrySet()) {
            String paraName = entry.getKey();
            Object value = entry.getValue();
            String columnName = ColumnNames.normalize(paraName);

            if (sbColumns.length() > 0) {
                sbColumns.append(',');
                sbValues.append(',');
            }
            sbColumns.append(paraName);
            if (appendSql(sbValues, value, "_dlz_write_" + columnName)) continue;
            maker.addScopedPara("_dlz_write_" + columnName, value == null
                    ? null
                    : DbConvertUtil.getVal4Db(tableName, columnName, value));
        }
        maker.addScopedPara(MAKER_COLUMNS, sbColumns.toString());
        maker.addScopedPara(MAKER_VALUES, sbValues.toString());
        maker.addScopedPara(MAKER_TABLE_NAME, tableName);
    }

    /**
     * 应用 InsertFieldPoint 桩点：合并注册的默认 Option 与调用点 Option，
     * 将各桩点贡献的字段值并入插入字段（调用点已设置的同名字段优先）。
     */
    /** 原始输入不会被补值覆盖；只向本次局部待写入集合合并贡献。 */
    static FieldContext completeFields(AParaTable<?> maker, DbOperation sqlOperation,
                                        Map<String,Object> input, Map<String,Object> values, DbOptions options) {
        Map<String,Object> original = ColumnNames.copy(input);
        Map<String,FieldSource> inputSources = new java.util.LinkedHashMap<>();
        original.forEach((name,value) -> inputSources.put(name,
                options.getOperation() == DbOperation.DELETE ? FieldSource.INTERNAL
                : ColumnNames.contains(maker.getBeanInputColumns(),name) ? FieldSource.BEAN : FieldSource.EXPLICIT));
        Map<String,FieldSource> sources = new java.util.LinkedHashMap<>();
        values.keySet().forEach(name -> sources.put(name,inputSources.get(name)));
        Map<String,Object> replacements = options.getOperation() == DbOperation.DELETE
                ? new HashMap<>(original) : new HashMap<>();
        List<?> points = sqlOperation == DbOperation.INSERT
                ? options.getPointBindings().merge(InsertFieldPoint.class)
                : options.getPointBindings().merge(UpdateFieldPoint.class);
        for (Object point : points) {
            FieldContext context = fieldContext(maker,sqlOperation,options,original,values,inputSources,sources);
            FieldContribution contribution = point instanceof InsertFieldPoint && sqlOperation == DbOperation.INSERT
                    ? ((InsertFieldPoint) point).contributeInsertFields(context)
                    : ((UpdateFieldPoint) point).contributeUpdateFields(context);
            if (contribution == null) continue;
            for (FieldValue field : contribution.getWriteValues()) {
                if (field == null) throw new DbParameterException("字段贡献不能为空");
                String name = PojoCache.resolveColumn(maker.getTableName(),field.getFieldName());

                String valueName = ColumnNames.key(values,name);
                String inputName = ColumnNames.key(original,name);
                String replacementName = ColumnNames.key(replacements,name);
                DbConvertUtil.validateDbName(name,"字段名");
                if (!PojoCache.isColumnExists(maker.getTableName(),name))
                    throw new DbParameterException("插件贡献字段不存在：" + maker.getTableName() + "." + name);
                if (!field.isReplace() && (values.containsKey(valueName)
                        || original.containsKey(inputName) && inputSources.get(inputName) != FieldSource.BEAN)) continue;
                if (field.isReplace()) {
                    if (replacements.containsKey(replacementName) && !java.util.Objects.deepEquals(replacements.get(replacementName),field.getValue()))
                        throw new DbParameterException("插件覆盖字段存在冲突：" + name);
                    replacements.put(replacementName,field.getValue());
                }
                boolean ignored = maker instanceof TableInsert
                        ? ((TableInsert) maker).ignoreContribution(name,field.getValue())
                        : ((TableUpdate) maker).ignoreContribution(name,field.getValue());
                if (!ignored) {
                    ColumnNames.put(values,name,field.getValue());
                    ColumnNames.put(sources,name,FieldSource.OPTION);
                }
            }
        }
        return fieldContext(maker,sqlOperation,options,original,values,inputSources,sources);
    }

    /** 校验全部贡献后的实际待写入值，拒绝规则在生成 SQL 参数前生效。 */
    static void validateFields(FieldContext context) {
        for (WriteValidationPoint point : context.getOptions().getPointBindings().chain(WriteValidationPoint.class))
            point.validateWrite(context);
        DBHolder.recordWrite(context);
    }

    private static FieldContext fieldContext(AParaTable<?> maker, DbOperation sqlOperation, DbOptions options,
                                             Map<String,Object> input, Map<String,Object> values,
                                             Map<String,FieldSource> inputSources, Map<String,FieldSource> sources) {
        java.util.Set<String> columns = maker instanceof AQuery ? ((AQuery<?>)maker).where().getColumns()
                : java.util.Collections.emptySet();
        return new FieldContext(options.getOperation(),sqlOperation,maker.getTableName(),maker.getEntityType(),
                options,columns,input,values,inputSources,sources,
                maker instanceof AQuery ? ((AQuery<?>)maker).where().getEqualityColumns() : java.util.Collections.emptySet());
    }

    /**
     * 生成更新信息
     *
     */
    public static void buildUpdateSql(TableUpdate maker) {
        DBHolder.buildWithOptions(maker, DbOperation.UPDATE, effective -> buildUpdateSql(maker, effective));
    }

    private static void buildUpdateSql(TableUpdate maker, DbOptions options) {
        Map<String, Object> values = maker.valuesForBuild(options);
        StringBuilder sbSets = new StringBuilder();
        if (values.isEmpty()) {
            throw new SystemException("更新字段信息未设置");
        }
        validateFields(completeFields(maker, DbOperation.UPDATE, maker.updateSets, values, options));
        for (Map.Entry<String, Object> entry : values.entrySet()) {
            String paraName = entry.getKey();
            Object value = entry.getValue();
            String columnName = ColumnNames.normalize(paraName);

            if (sbSets.length() > 0) {
                sbSets.append(",");
            }
            sbSets.append(paraName);
            sbSets.append('=');
            if (appendSql(sbSets, value, "_dlz_write_" + columnName)) continue;
            maker.addScopedPara("_dlz_write_" + columnName, DbConvertUtil.getVal4Db(maker.getTableName(), columnName, value));
        }
        maker.addScopedPara(MAKER_STR_SETS, sbSets.toString());
    }

    private static boolean appendSql(StringBuilder sbSets, Object value, String columnName) {
        if (value instanceof String) {
            String v = (String) value;
            if (v.startsWith("sql:")) {
                sbSets.append(DbConvertUtil.requireSqlExpression(
                        v.substring(4)));
                return true;
            }
        }
        sbSets.append("#{").append(columnName).append("}");
        return false;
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
