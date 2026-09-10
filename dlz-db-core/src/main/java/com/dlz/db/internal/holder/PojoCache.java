package com.dlz.db.internal.holder;

import com.dlz.db.internal.util.ColumnNames;
import com.dlz.caller.DlzCaller;
import com.dlz.db.core.anno.Schema;
import com.dlz.db.core.anno.SchemaField;
import com.dlz.db.core.anno.TableId;
import com.dlz.db.core.anno.TableName;
import com.dlz.db.internal.anno.proxy.AnnoProxies;
import com.dlz.db.internal.anno.proxy.TableFieldMeta;
import com.dlz.db.DB;
import com.dlz.db.core.ds.DataSourceConfig;
import com.dlz.db.internal.bean.IdInfo;
import com.dlz.db.internal.bean.TableInfo;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.kit.cache.CacheMap;
import com.dlz.kit.exception.SystemException;
import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.mdc.MdcContext;
import com.dlz.kit.util.StringUtils;
import com.dlz.kit.util.ValUtil;
import com.dlz.kit.util.system.FieldReflections;
import lombok.extern.slf4j.Slf4j;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * bean与数据库表信息保持器
 *
 * @author dk
 */
@Slf4j
public class PojoCache {
    private static final CacheMap<Class<?>, String> tableNameCache = new CacheMap<>();
    private static final CacheMap<Field, String> dbNameCache = new CacheMap<>();
    private static final CacheMap<MetadataKey, List<Field>> tableFieldCache = new CacheMap<>();
    private static final CacheMap<MetadataKey, TableInfo> tableInfoCache = new CacheMap<>();
    private static final CacheMap<MetadataKey, HashMap<String, Integer>> tableColumnsInfoCache = new CacheMap<>();
    private static final CacheMap<MetadataKey, IdInfo> idFieldCache = new CacheMap<>();
    private static final CacheMap<MetadataKey, Field> deletedFieldCache = new CacheMap<>();

    private static final Object CACHE_LOCK = new Object();
    private static volatile long metadataVersion;

    /** 清空数据库结构及派生映射；类与字段命名缓存不依赖数据库，继续保留。 */
    public static void clearAll() {
        clear(key -> true);
    }

    /** 数据源退出时释放其全部实例和 schema 的元数据引用。 */
    public static void clearDataSource(DataSourceConfig config) {
        java.util.Objects.requireNonNull(config, "config");
        clear(key -> key.config == config);
    }

    /** DDL 完成后统一失效该表的结构和派生映射。 */
    public static void clearTable(DataSourceConfig config, String schema, String table) {
        java.util.Objects.requireNonNull(config, "config");
        DbConvertUtil.validateDbName(table, "表名");
        clear(key -> key.config == config && java.util.Objects.equals(key.schema, schema)
                && java.util.Objects.equals(key.table, table));
    }

    private static void clear(Predicate<MetadataKey> matches) {
        synchronized (CACHE_LOCK) {
            metadataVersion++;
            tableInfoCache.keySet().removeIf(matches);
            tableColumnsInfoCache.keySet().removeIf(matches);
            tableFieldCache.keySet().removeIf(matches);
            idFieldCache.keySet().removeIf(matches);
            deletedFieldCache.keySet().removeIf(matches);
        }
    }

    /** 加载不持锁；清理期间开始的旧加载可以返回，但不能重新发布到共享缓存。 */
    private static <V> V cached(CacheMap<MetadataKey, V> cache, MetadataKey key, Supplier<V> loader) {
        V value = cache.get(key);
        if (value != null) return value;
        value = loader.get();
        if (value == null) return null;
        synchronized (CACHE_LOCK) {
            if (key.version != metadataVersion) return value;
            V previous = cache.putIfAbsent(key, value);
            return previous == null ? value : previous;
        }
    }

    /**
     * （带缓存）取得字段对应的数据库字段名
     *
     * @param field
     */
    public static String getDbName(Field field) {
        return dbNameCache.getAndSet(field, () -> {
            Boolean ownExist = TableFieldMeta.exist(field);
            boolean exists = ownExist != null ? ownExist
                    : ValUtil.toBoolean(AnnoProxies.MybatisPlusTableField.exist(field), true);
            if (!exists) return "";
            String columnName = explicitColumn(field);
            if (columnName == null) columnName = getDbName(field.getName());
            if (log.isDebugEnabled()) {
                log.debug("字段：{} 对应数据库字段：{}", field.getDeclaringClass().getName() + "." + field.getName(), columnName);
            }
            return columnName;
        });
    }

    /**
     * 判断字段是否存在
     *
     * @param tableName  表名
     * @param columnName 字段名：支持bean字段名，数据库字段名
     * @author dk 2018-09-28
     */
    public static boolean isColumnExists(String tableName, String columnName) {
        Map<String, Integer> map = getTableColumnsInfo(tableName);
        if (map == null) {
            return false;
        }
        return map.containsKey(ColumnNames.normalize(resolveColumn(tableName,columnName)));
    }
    /**
     * 判断字段是否存在
     *
     * @param tableName  表名
     * @param columnName 字段名：支持bean字段名，数据库字段名
     * @author dk 2018-09-28
     */
    public static Integer getTableColumnType(String tableName, String columnName) {
        Map<String, Integer> map = getTableColumnsInfo(tableName);
        if (map == null) {
            return null;
        }
        return map.get(ColumnNames.normalize(resolveColumn(tableName,columnName)));
    }


    /**
     * bean字段名转换成数据库字段名
     *
     * @param field
     */
    /** 显式数据库字段保留输入字符；只有未命中数据库名称时才尝试 Bean 命名映射。 */
    public static String resolveColumn(String tableName,String name) {
        Map<String,Integer> columns=getTableColumnsInfo(tableName);
        return columns!=null && columns.containsKey(ColumnNames.normalize(name)) ? name : DbConvertUtil.toDbName(name);
    }
    /** 无显式 SQL 名称时，使用元数据的实际列名。 */
    public static String metadataColumn(String tableName,String name) {
        String resolved=resolveColumn(tableName,name);
        com.dlz.db.internal.bean.ColumnInfo column=getTableInfo(tableName).getColumnByDbName(resolved);
        return column==null ? resolved : column.getDbName();
    }
    public static String getDbName(String tableName,Field field) {
        String name=getDbName(field);
        return explicitColumn(field)==null ? metadataColumn(tableName,name) : name;
    }
    private static String explicitColumn(Field field) {
        TableId id=field.getAnnotation(TableId.class);
        String name=id==null ? AnnoProxies.MybatisPlusIdType.value(field) : id.value();
        if (StringUtils.isEmpty(name)) {
            name=TableFieldMeta.value(field);
            if (StringUtils.isEmpty(name)) name=AnnoProxies.MybatisPlusTableField.value(field);
        }
        return StringUtils.isEmpty(name) ? null : name;
    }
    public static String getDbName(String field) {
        return DbConvertUtil.toDbName(field);
    }

    /**
     * 根据bean取得表注释
     *
     * @param clazz
     */
    public static String getTableComment(Class<?> clazz) {
        // 1) 本项目 @TableName（直接标注或自定义元注解扩展）的 comment
        final String ourComment = TableFieldMeta.comment(clazz);
        if (StringUtils.isNotEmpty(ourComment)) {
            return ourComment.replaceAll("[\\\"'`]", "");
        }
        // 2) 本项目 @Schema（类级描述）
        final Schema schema = clazz.getAnnotation(Schema.class);
        if (schema != null && StringUtils.isNotEmpty(schema.value())) {
            return schema.value().replaceAll("[\\\"'`]", "");
        }
        // 3) 兼容 io.swagger 的 @ApiModel（未引入 swagger 时返回 null）
        final String swagger = AnnoProxies.SwaggerApiModel.value(clazz);
        if (StringUtils.isNotEmpty(swagger)) {
            return swagger.replaceAll("[\\\"'`]", "");
        }
        return null;
    }

    /**
     * 根据bean字段取得字段注释
     *
     * @param field
     */
    public static String getColumnComment(Field field) {
        // 1) 本项目 @TableField（直接标注或自定义元注解扩展）的 comment
        final String ourComment = TableFieldMeta.comment(field);
        if (StringUtils.isNotEmpty(ourComment)) {
            return ourComment.replaceAll("[\\\"\n'`]", "");
        }
        // 2) 本项目 @SchemaField（字段级描述）
        final SchemaField schemaField = field.getAnnotation(SchemaField.class);
        if (schemaField != null && StringUtils.isNotEmpty(schemaField.value())) {
            return schemaField.value().replaceAll("[\\\"\n'`]", "");
        }
        // 3) 兼容 io.swagger 的 @ApiModelProperty（未引入 swagger 时返回 null）
        final String swagger = AnnoProxies.SwaggerModelProp.value(field);
        if (StringUtils.isNotEmpty(swagger)) {
            return swagger.replaceAll("[\\\"\n'`]", "");
        }
        return null;
    }

    /**
     * 根据bean字段判断是否pk
     *
     * @param field
     */
    public static boolean isColumnPk(Field field) {
        TableId name = field.getAnnotation(TableId.class);
        if (name != null) {
            return true;
        }
        return field.getName().equals("id");
    }

    /**
     * （带缓存）根据bean取得表名
     *
     * @param clazz
     */
    public static String getTableName(Class<?> clazz) {
        return tableNameCache.getAndSet(clazz, () -> {
            TableName name = clazz.getAnnotation(TableName.class);
            String tName;
            if (name != null) {
                tName = name.value();
            } else {
                tName = AnnoProxies.MybatisPlusTableName.value(clazz);
            }

            if (StringUtils.isEmpty(tName)) {
                tName = clazz.getSimpleName();
            }

            tName = getDbName(tName).replaceAll("^_", "");
            return tName;
        });
    }

    /**
     * （带缓存）取得当前数据源下的完整表元数据快照。
     */
    public static TableInfo getTableInfo(String tableName) {
        final MetadataKey cacheKey = metadataKey(tableName, null, null);
        return cached(tableInfoCache, cacheKey, () ->
                DB.ds.getSchemaDialect().getTableInfo(tableName).snapshot()
        );
    }

    /** 依赖表结构的结果必须同时区分配置、数据源实例、schema、表、实体和字段用途。 */
    private static MetadataKey metadataKey(String table, Class<?> entity, String field) {
        long version = metadataVersion;
        DataSourceConfig config = DB.ds.getCurrentConfig();
        return new MetadataKey(config, config.getDataSource(), config.getSchema(), table, entity, field, version);
    }

    private static final class MetadataKey {
        final DataSourceConfig config;
        final javax.sql.DataSource source;
        final String schema, table, field;
        final Class<?> entity;
        // 只检查回填版本，不参与 equals/hashCode，不会因其他数据源清理产生新条目。
        final long version;
        MetadataKey(DataSourceConfig config, javax.sql.DataSource source, String schema,
                    String table, Class<?> entity, String field, long version) {
            this.config = config; this.source = source; this.schema = schema;
            this.table = table; this.entity = entity; this.field = field; this.version = version;
        }
        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof MetadataKey)) return false;
            MetadataKey key = (MetadataKey) other;
            return config == key.config && source == key.source && entity == key.entity
                    && java.util.Objects.equals(schema, key.schema)
                    && java.util.Objects.equals(table, key.table)
                    && java.util.Objects.equals(field, key.field);
        }
        @Override public int hashCode() {
            return java.util.Objects.hash(System.identityHashCode(config), System.identityHashCode(source),
                    schema, table, entity, field);
        }
    }
    /**
     * （带缓存）取得数据库表字段信息。
     * key 为去引号后的小写列名，value 为 JDBC 类型；实际列名由 TableInfo 保存。
     *
     * @param tableName 表名
     */
    public static HashMap<String, Integer> getTableColumnsInfo(String tableName) {
        final MetadataKey cacheKey = metadataKey(tableName, null, null);
        return cached(tableColumnsInfoCache, cacheKey, () ->
                new HashMap<>(ColumnNames.normalized(DBHolder.getSqlExecutor().getTableColumnsInfo(tableName)))
        );
    }

    /**
     * （带缓存）根据bean取得数据库对应的字段信息，如果字段在表中不存在，则不返回
     *
     * @param beanClass
     */
    public static List<Field> getBeanFields(Class<?> beanClass) {
        String tableName = getTableName(beanClass);
        return cached(tableFieldCache, metadataKey(tableName, beanClass, null), () -> {
            HashMap<String, Integer> tableColumnsInfo = getTableColumnsInfo(tableName);
            if (tableColumnsInfo == null) {
                // 仅失败分支注入调用方，MdcContext 自动恢复 MDC，避免残留
                try (MdcContext ignore = DlzCaller.caller(1)) {
                    log.warn("get tableColumnsInfo fail：" + tableName);
                }
                return null;
            }
            if (tableColumnsInfo.isEmpty()) {
                try (MdcContext ignore = DlzCaller.caller(1)) {
                    throw new SystemException("get tableColumnsInfo fail：" + beanClass.getName());
                }
            }
            return FieldReflections.getFields(beanClass).stream()
                    .filter(field -> {
                        String column = getDbName(field);
                        return !column.isEmpty() && (tableColumnsInfo.containsKey(ColumnNames.normalize(column))
                                || tableColumnsInfo.containsKey(column.toLowerCase(java.util.Locale.ROOT)));
                    })
                    .collect(Collectors.toList());
        });
    }

    /**
     * （带缓存）取得 bean 的主键字段。
     * <p>优先级：{@code @TableId} 注解 → MyBatis-Plus 的 {@code @TableId} → 名为 {@code "id"} 的字段 → null。
     * <p>仅在 {@link #getBeanFields(Class)} 返回的表内字段中查找，避免命中 transient 字段。
     *
     * @param beanClass bean 类
     * @return 主键 Field；若不存在返回 null
     */
    public static Field getIdField(Class<?> beanClass) {
        final IdInfo idInfo = getIdInfo(beanClass);
        return idInfo == null ? null : idInfo.getField();
    }


    /**
     * 获取实体的主键信息
     *
     * @param clazz 实体类
     * @return 主键信息
     * @throws SystemException 如果未设置可辨识的主键
     */
    public static String getIdFieldName(Class<?> clazz) {
        final IdInfo idInfo = getIdInfo(clazz);
        if (idInfo == null) {
            throw new SystemException(clazz.getSimpleName() + "未设置可辨识的主键");
        }
        return idInfo.getField().getName();
    }

    /**
     * （带缓存）取得 bean 的主键字段。
     * <p>优先级：{@code @TableId} 注解 → MyBatis-Plus 的 {@code @TableId} → 名为 {@code "id"} 的字段 → null。
     * <p>仅在 {@link #getBeanFields(Class)} 返回的表内字段中查找，避免命中 transient 字段。
     *
     * @param beanClass bean 类
     * @return 主键 Field；若不存在返回 null
     */
    public static IdInfo getIdInfo(Class<?> beanClass) {
        return cached(idFieldCache, metadataKey(getTableName(beanClass), beanClass, null), () -> {
            List<Field> fields = getBeanFields(beanClass);
            if (fields == null) {
                return null;
            }
            // 1) @TableId（本项目注解）
            for (Field f : fields) {
                final TableId annotation = f.getAnnotation(TableId.class);
                if (annotation != null) {
                    final IdInfo idInfo = new IdInfo(f, getDbName(f));
                    idInfo.setType(annotation.type());
                    return idInfo;
                }
            }
            // 2) MyBatis-Plus @TableId（代理调用，未引入 MP 时返回空）
            for (Field f : fields) {
                if (StringUtils.isNotEmpty(AnnoProxies.MybatisPlusIdType.value(f))) {
                    final IdInfo idInfo = new IdInfo(f, getDbName(f));
                    idInfo.setType(AnnoProxies.MybatisPlusIdType.type(f));
                    return idInfo;
                }
            }
            // 3) 名为 id 的字段
            for (Field f : fields) {
                if ("id".equals(f.getName())) {
                    return new IdInfo(f, getDbName(f));
                }
            }
            return null;
        });
    }


    /**
     * （带缓存）取得 bean 的主键字段。
     * <p>优先级：{@code @TableId} 注解 → MyBatis-Plus 的 {@code @TableId} → 名为 {@code "id"} 的字段 → null。
     * <p>仅在 {@link #getBeanFields(Class)} 返回的表内字段中查找，避免命中 transient 字段。
     *
     * @param tableName bean 类
     * @return 主键 Field；若不存在返回 null
     */
    public static String getIdFieldName(String tableName) {
        return getTableInfo(tableName).requireSinglePrimaryKey().getFieldName();
    }

    public static Field getLogicDeleteInfo(Class<?> beanClass,String logicDeleteFileName) {
        final Field field = cached(deletedFieldCache, metadataKey(getTableName(beanClass), beanClass, logicDeleteFileName), () -> {
            List<Field> fields = getBeanFields(beanClass);
            if (fields == null) {
                return null;
            }
            for (Field f : fields) {
                if (ColumnNames.same(logicDeleteFileName,getDbName(f))) {
                    return f;
                }
            }
            return null;
        });
        return field;
    }

    /**
     * 根据 lambda 表达式取得数据库字段名
     *
     * @param column
     * @param <T>
     */
    public static <T> String fnName(String tableName,DlzFn<T,?> column) {
        return tableName==null ? fnName(column) : getDbName(tableName,FieldReflections.getFn(column).v2);
    }
    public static <T> String fnName(DlzFn<T, ?> column) {
        return getDbName(FieldReflections.getFn(column).v2);
    }
}
