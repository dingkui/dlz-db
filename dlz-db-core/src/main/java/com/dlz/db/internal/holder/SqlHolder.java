package com.dlz.db.internal.holder;

import com.dlz.db.DB;
import com.dlz.db.core.DlzDbProperties;
import com.dlz.db.core.ISqlExecutor;
import com.dlz.db.dialect.DialectRegistry;
import com.dlz.db.exception.DbException;
import com.dlz.db.model.ResultMap;
import com.dlz.db.util.DlzResourceLoader;
import org.w3c.dom.*;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.net.URL;
import java.util.*;

/** 预设 SQL 注册与加载；完整构建后发布，读取始终使用一个快照。 */
public class SqlHolder {
    private static volatile SqlCache cache = new SqlCache();

    /** 快照发布后不再修改内部集合，写入在类锁下复制后替换。 */
    private static final class SqlCache {
        final Map<String, String> common = new HashMap<>();
        final Map<String, Map<String, String>> dialects = new HashMap<>();
        SqlCache() { }
        SqlCache(SqlCache source) {
            common.putAll(source.common);
            source.dialects.forEach((key, value) -> dialects.put(key, new HashMap<>(value)));
        }
    }

    public static synchronized void init() {
        SqlCache next = new SqlCache(cache);
        load(next, DBHolder.getSqlConfig());
        cache = next;
    }

    /** 初始化时使用正在创建的执行器，文件和数据库配置一起发布。 */
    public static synchronized void init(ISqlExecutor executor, DlzDbProperties properties) {
        SqlCache next = new SqlCache(cache);
        load(next, properties);
        loadDbSql(next, executor, properties);
        cache = next;
    }

    private static void readSqlXml(SqlCache target, InputStream stream) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        Document document = factory.newDocumentBuilder().parse(stream);
        NodeList children = document.getDocumentElement().getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                Element sql = (Element) node;
                addSqlSetting(target, sql.getAttribute("sqlId"), sql.getTextContent(), false);
            }
        }
    }

    public static synchronized void addSqlSetting(String sqlId, String sql, boolean force) {
        if (sqlId == null || sql == null) return;
        SqlCache next = new SqlCache(cache);
        addSqlSetting(next, sqlId, sql, force);
        cache = next;
    }

    private static void addSqlSetting(SqlCache target, String sqlId, String sql, boolean force) {
        if (sqlId == null || sqlId.trim().isEmpty() || sql == null) {
            throw new DbException("预设 SQL 的标识和内容不能为空", 1002);
        }
        String suffix = sqlId.substring(sqlId.lastIndexOf('.') + 1);
        String dialect = normalizeDialectId(suffix);
        Map<String, String> values = target.common;
        if (dialect != null) {
            values = target.dialects.computeIfAbsent(dialect, key -> new HashMap<>());
            sqlId = sqlId.substring(0, sqlId.length() - suffix.length() - 1);
        }
        String compact = clearSql(sql);
        if (force) values.put(sqlId, compact);
        else values.putIfAbsent(sqlId, compact);
    }

    private static void loadResources(SqlCache target, String path) throws Exception {
        for (URL url : DlzResourceLoader.getResources("classpath*:sql/" + path + ".sql")) {
            // 逐个打开并关闭；任何资源打开或解析失败都不发布半份配置。
            try (InputStream stream = DlzResourceLoader.openResourceStream(url)) {
                readSqlXml(target, stream);
            } catch (Exception e) {
                throw new DbException("加载预设 SQL 失败：" + url, 1002, e);
            }
        }
    }

    private static String sql(String key) {
        SqlCache snapshot = cache;
        Map<String, String> values = snapshot.dialects.get(DB.ds.getDialect().id());
        String sql = values == null ? null : values.get(key);
        return sql == null ? snapshot.common.get(key) : sql;
    }

    private static void load(SqlCache target, DlzDbProperties properties) {
        try {
            loadResources(target, "framework/*");
            loadResources(target, "sys/*");
            for (String path : properties.getSqllist()) loadResources(target, path);
        } catch (DbException e) {
            throw e;
        } catch (Exception e) {
            throw new DbException("加载预设 SQL 失败", 1002, e);
        }
    }

    public static void loadDbSql() {
        DlzDbProperties properties = DBHolder.getSqlConfig();
        if (properties.isUseDbSql()) loadDbSql(DBHolder.getSqlExecutor(), properties);
    }

    public static synchronized void loadDbSql(ISqlExecutor executor, DlzDbProperties properties) {
        if (!properties.isUseDbSql()) return;
        SqlCache next = new SqlCache(cache);
        loadDbSql(next, executor, properties);
        cache = next;
    }

    private static void loadDbSql(SqlCache target, ISqlExecutor executor, DlzDbProperties properties) {
        if (!properties.isUseDbSql()) return;
        for (ResultMap item : executor.getList(clearSql(properties.getSql()))) {
            String key = item.getStr("k");
            String sql = item.getStr("s");
            if (key == null || key.trim().isEmpty() || sql == null) {
                throw new DbException("数据库预设 SQL 缺少 k 或 s", 1002);
            }
            addSqlSetting(target, "key." + key, sql, true);
        }
    }

    public static void reLoad() {
        DlzDbProperties properties = DBHolder.getSqlConfig();
        // 先取得执行器，避免与初始化的类锁形成反向等待。
        ISqlExecutor executor = properties.isUseDbSql() ? DBHolder.getSqlExecutor() : null;
        synchronized (SqlHolder.class) {
            SqlCache next = new SqlCache();
            load(next, properties);
            loadDbSql(next, executor, properties);
            cache = next;
        }
    }

    private static String normalizeDialectId(String suffix) {
        if (suffix == null || suffix.trim().isEmpty()) return null;
        String normalized = suffix.startsWith("_") ? suffix.substring(1) : suffix;
        return DialectRegistry.contains(normalized) ? normalized.toLowerCase(Locale.ROOT) : null;
    }

    private static String clearSql(String sql) {
        return com.dlz.db.internal.sql.SqlText.compact(sql);
    }

    public static String getSql(String key) {
        if (key == null) throw new DbException("输入的sql为空！", 1002);
        String keyword = com.dlz.db.internal.sql.SqlText.firstKeyword(key);
        if (Arrays.asList("SELECT", "UPDATE", "DELETE", "INSERT", "WITH").contains(keyword)) return key;
        if (!key.startsWith("key.")) throw new DbException("sqlKey格式无效:" + key, 1002);
        String sql = sql(key);
        if (sql == null) throw new DbException("sqlKey未配置：" + key, 1002);
        return sql;
    }
}