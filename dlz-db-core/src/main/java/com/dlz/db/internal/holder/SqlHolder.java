package com.dlz.db.internal.holder;

import com.dlz.db.dialect.DialectRegistry;
import com.dlz.db.exception.DbException;
import com.dlz.db.DB;
import com.dlz.db.model.ResultMap;
import com.dlz.db.util.DlzResourceLoader;
import com.dlz.kit.util.ExceptionUtils;
import lombok.extern.slf4j.Slf4j;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;


/**
 * 数据库配置信息
 *
 * @author dingkui 2011-08-12 v1.0
 * history dingkui 2012-05-07 v1.1
 * 修改sql文件路径取得方式，以便执行init时可以刷新内存
 */
@Slf4j
public class SqlHolder {
    // 通用的sql
    static final Map<String, String> m_comm_sql = new ConcurrentHashMap<>();
    // 方言sql
    static final Map<String, Map<String, String>> m_dialect_sql = new ConcurrentHashMap<>();
    private static boolean initIng = false;
    public static void init() {
        load();
    }

    private static void readSqlXml(InputStream is) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            // 禁用外部实体，防 XXE
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            Document doc = builder.parse(is);
            Element root = doc.getDocumentElement();
            NodeList children = root.getChildNodes();
            for (int i = 0; i < children.getLength(); i++) {
                Node node = children.item(i);
                if (node.getNodeType() != Node.ELEMENT_NODE) {
                    continue;
                }
                Element sql = (Element) node;
                addSqlSetting(sql.getAttribute("sqlId"), node.getTextContent(), false);
            }
        } catch (ParserConfigurationException | SAXException e) {
            log.error(ExceptionUtils.getStackTrace(" 文件读取异常！", e));
        } catch (IOException e) {
            log.error(ExceptionUtils.getStackTrace(" 文件读取异常！", e));
        } finally {
            if (is != null) {
                try {
                    is.close();
                } catch (IOException e) {
                    log.error(ExceptionUtils.getStackTrace(" 文件关闭异常！",e));
                }
            }
        }
    }
    public static void addSqlSetting(String sqlId,String sqlStr,boolean force){
        String sqlDB = sqlId.substring(sqlId.lastIndexOf(".")+1);
        String dialectId = normalizeDialectId(sqlDB);
        Map<String, String> m_sqlList = dialectId == null ? null
                : m_dialect_sql.computeIfAbsent(dialectId, key -> new ConcurrentHashMap<>());
        if(m_sqlList!=null){
            //表示带数据库，key中删除数据库标记
            sqlId = sqlId.substring(0, sqlId.length() - sqlDB.length() -1);
        }else{
            m_sqlList = m_comm_sql;
        }

        if(sqlId==null||sqlStr==null){
            return;
        }
        if(!force && m_sqlList.containsKey(sqlId)){
            return;
        }
        sqlStr = clearSql(sqlStr);
        m_sqlList.put(sqlId, sqlStr);
        if (log.isDebugEnabled()){
            log.debug(sqlId + ":" + sqlStr);
        }
    }

    private static void loadResources(String path) throws Exception {
        InputStream[] inputStreams =  DlzResourceLoader.getResourceStreams("classpath*:sql/" + path + ".sql");
        for (InputStream is : inputStreams) {
            if (log.isDebugEnabled()){
                log.debug("Loading SQL resource: " + path);
            }
            readSqlXml(is);
        }
    }

    private static String sql(String key) {
        Map<String, String> m_sqlList = m_dialect_sql.computeIfAbsent(
                DB.ds.getDialect().id(), dialectKey -> new ConcurrentHashMap<>());
        final String sql = m_sqlList.get(key);
        if(sql!=null){
            return sql;
        }

        return m_comm_sql.get(key);
    }

    private static void load() {
        if (initIng) {
            return;
        }
        initIng = true;

        try {
            loadResources("framework/*");
            loadResources("sys/*");
        }catch (Exception e){
            log.error(ExceptionUtils.getStackTrace(e));
        }
        DBHolder.getSqlConfig().getSqllist().forEach(name->{
            try {
                loadResources(name);
            } catch (Exception e) {
                log.error(ExceptionUtils.getStackTrace(e));
            }
        });
        initIng = false;
    }

    public static void loadDbSql(){
        if (DBHolder.getSqlConfig().isUseDbSql()) {
            loadDbSql(DBHolder.getSqlExecutor(), DBHolder.getSqlConfig());
        }
    }

    /** 初始化阶段直接使用已创建的执行器，避免重新进入全局初始化。 */
    public static void loadDbSql(com.dlz.db.core.ISqlExecutor executor, com.dlz.db.core.DlzDbProperties properties){
        if(properties.isUseDbSql()){
            String sql = clearSql(properties.getSql());
            try {
                List<ResultMap> mapList = executor.getList(sql);
                mapList.forEach(item->addSqlSetting("key."+item.getStr("k"),item.getStr("s"),true));
            }catch (Exception e){
                log.error(ExceptionUtils.getStackTrace(e));
                log.warn("取得数据库配置无效：sql="+sql);
                throw e;
            }
        }
    }

    public static void reLoad() {
        m_comm_sql.clear();
        m_dialect_sql.values().forEach(Map::clear);
        load();
        loadDbSql();
    }
    private static String normalizeDialectId(String suffix) {
        if (suffix == null || suffix.trim().isEmpty()) {
            return null;
        }
        String normalized = suffix.startsWith("_") ? suffix.substring(1) : suffix;
        return DialectRegistry.contains(normalized) ? normalized.toLowerCase(Locale.ROOT) : null;
    }

    private static String clearSql(String sqlStr){
        return com.dlz.db.internal.sql.SqlText.compact(sqlStr);
    }

    public static String getSql(String key) {
        if (key == null) {
            throw new DbException("输入的sql为空！", 1002);
        }
        String keyword = com.dlz.db.internal.sql.SqlText.firstKeyword(key);
        if (java.util.Arrays.asList("SELECT", "UPDATE", "DELETE", "INSERT", "WITH").contains(keyword)) {
            return key;
        }
        if (!key.startsWith("key.")) {
            throw new DbException("sqlKey格式无效:" + key, 1002);
        }
        String sql = sql(key);
        if (sql == null) {
            throw new DbException("sqlKey未配置：" + key, 1002);
        }
        return sql;
    }
}
