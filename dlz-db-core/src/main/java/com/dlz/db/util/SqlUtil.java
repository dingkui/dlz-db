package com.dlz.db.util;

import com.dlz.db.exception.DbException;
import com.dlz.db.internal.sql.SqlText;
import com.dlz.db.model.Page;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.items.SqlItem;
import com.dlz.db.internal.para.AParaTable;
import com.dlz.db.internal.para.ParaJdbc;
import com.dlz.db.internal.para.ParaMap;
import com.dlz.db.wrapper.WrapperBuildUtil;
import com.dlz.db.internal.holder.SqlHolder;
import com.dlz.kit.exception.SystemException;
import com.dlz.kit.json.JSONMap;
import com.dlz.kit.util.*;
import lombok.extern.slf4j.Slf4j;

import java.time.temporal.TemporalAccessor;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


/**
 * sql操作Util
 *
 * @author ding_kui 2010-12-14
 */
@Slf4j
public class SqlUtil {
    private SqlUtil(){}
    /**
     * 参数匹配符：如  ?
     */
    private static final Pattern PATTERN_PARA = Pattern.compile("\\?");
    /**
     * 替换内容匹配符：如  ${bb}
     */
    private static final Pattern PATTERN_REPLACE = Pattern.compile("\\$\\{(\\w[\\.\\w]*)\\}");
    /**
     * 预处理匹配符：如   #{aa}
     */
    private static final Pattern PATTERN_PREPARE = Pattern.compile("#\\{(\\w+[\\.\\w]*)\\}");
    /**
     * 条件判断符号（只用作条件判断，不做输出）：如   ^#{cc}
     */
    private static final Pattern PATTERN_NONE = Pattern.compile("\\^#\\{(\\w[\\.\\w]*)\\}");
    /**
     * 条件语句匹配 ：如   [xxx #{aa} ${bb} ^#{cc}]
     */
    private static final Pattern PATTERN_CONDITION = Pattern.compile("\\[([^\\^][^\\[\\]]*)\\]");
    /**
     * 是否数字
     */
    private static final Pattern PATTERN_IS_NUM = Pattern.compile("^-?(?:0|[1-9]\\d*)(\\.\\d+)?$");

    /**
     * 转换mybatisSQl为jdbcSql
     *
     * @throws Exception
     * @author dk 2015-04-09
     */
    public static JdbcItem dealParmToJdbc(ParaMap paraMap) {
        return dealToJdbcSql(paraMap.getSqlItem().getSqlRun(), paraMap.getPara());
    }

    /**
     * 转换mybatisSQl为jdbcSql
     *
     * @throws Exception
     * @author dk 2015-04-09
     */
    private static JdbcItem dealToJdbcSql(String sqlRun, JSONMap para) {
        List<Object> paraList = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int beginIndex = 0;
        Matcher mat = PATTERN_PREPARE.matcher(SqlText.code(sqlRun, true));
        while (mat.find()) {
            String _startStr = sqlRun.substring(beginIndex, mat.start());
            String group = mat.group(1);
            Object jdbcParaItem = JsonUtil.at(para, group);
            beginIndex = mat.end();

            sb.append(_startStr);
            sb.append("?");
            paraList.add(jdbcParaItem);
        }
        sb.append(sqlRun.substring(beginIndex));
        return JdbcItem.of(sb.toString(), paraList.toArray());
    }

    /**
     * 取得可以直接运行的sql
     *
     * @param jdbcSql
     * @param paraList
     * @throws Exception
     * @author dk 2015-04-09
     */
    public static String getRunSqlByJdbc(String jdbcSql, Object... paraList) {
        if (jdbcSql == null) {
            throw new DbException("jdbcSql不应该为空", 1002);
        }
        StringBuilder sbRunSql = new StringBuilder();
        int beginIndex = 0;
        Matcher mat = PATTERN_PARA.matcher(SqlText.code(jdbcSql, true));
        int index = 0;
        while (mat.find()) {
            if (index >= paraList.length) {
                throw new DbException("SQL 参数数量不足", 1002);
            }
            String _startStr = jdbcSql.substring(beginIndex, mat.start());
            Object jdbcParaItem = paraList[index++];
            beginIndex = mat.end();
            sbRunSql.append(_startStr);
            if (jdbcParaItem instanceof Number) {
                sbRunSql.append(jdbcParaItem);
            } else if (jdbcParaItem instanceof Date) {
                sbRunSql.append("'").append(DateUtil.DATETIME.format((Date) jdbcParaItem)).append("'");
            } else if (jdbcParaItem instanceof TemporalAccessor) {
                sbRunSql.append("'").append(DateUtil.DATETIME.format((TemporalAccessor) jdbcParaItem)).append("'");
            } else if (jdbcParaItem == null) {
                sbRunSql.append("NULL");
            } else {
                sbRunSql.append("'")
                        .append(ValUtil.toStr(jdbcParaItem).replace("'", "''"))
                        .append("'");
            }
        }
        if (index != paraList.length) {
            throw new DbException("SQL 参数数量过多", 1002);
        }
        sbRunSql.append(jdbcSql.substring(beginIndex));
        return sbRunSql.toString();
    }

    /**
     * 转换参数
     *
     * @param paraMap
     * @param dealType 1:普通sql 2:查询条数 3：翻页
     * @throws Exception
     * @author dk 2015-04-09
     */
    public static SqlItem dealParm(ParaMap paraMap, int dealType) {
        paraMap.validateUserParas();
        SqlItem sqlItem = paraMap.getSqlItem();
        if (paraMap instanceof AParaTable) {
            paraMap.clearScopedParas();
            WrapperBuildUtil.buildSql((AParaTable) paraMap);
        } else {
            paraMap.clearScopedParas("_dlz_page_");
        }
        String sql = sqlItem.getSqlDeal();
        String sqlInput = sqlItem.getSqlKey();
        if (sqlInput != null) {
            sql = createSqlDeal(paraMap.getPara(), sqlInput);
            sqlItem.setSqlDeal(sql);
        }
        if (sql!=null) {
            switch (dealType) {
                case 1:
                    sqlItem.setSqlRun(sql);
                    break;
                case 2:
                    sqlItem.setSqlRun(SqlUtil.getCntSql(sql));
                    break;
                case 3:
                    sqlItem.setSqlRun(SqlUtil.getPageSql(paraMap));
                    break;
                default:
                    throw new DbException("dealType错误: " + dealType, 1002);
            }
        }
        return sqlItem;
    }

    /**
     * 转换参数
     *
     * @param paraMap
     * @param dealType 1:普通sql 2:查询条数 3：翻页
     * @throws Exception
     * @author dk 2015-04-09
     */
    public static JdbcItem dealJdbc(ParaJdbc paraMap, int dealType) {
        String sql = paraMap.getSqlItem().getSqlDeal();
        Object[] paras = paraMap.getParas();
        switch (dealType) {
            case 1:
                return JdbcItem.of(sql, paras);
            case 2:
                return JdbcItem.of(SqlUtil.getCntSql(sql), paras);
            case 3:
                return SqlUtil.getPageSql(paraMap);
        }
        throw new DbException("dealType错误", 1002);
    }

    /**
     * 创建执行sql(带替换符)
     *
     * @param para
     * @param sql
     * @throws Exception
     * @author dk 2015-04-09
     */
    private static String createSqlDeal(Map<String, Object> para, String sql) {
        return expandSql(para, SqlHolder.getSql(sql));
    }

    /** 已解析的模板只做展开，不再次当作 SQL key 校验。 */
    private static String expandSql(Map<String, Object> para, String sql) {
        sql = getConditionStr(sql, para);
        sql = replaceSql(sql, para, 0);
        sql = SqlText.compact(sql).trim();
        return sql;
    }

    /**
     * 转换成翻页sql
     *
     * @throws Exception
     */
    public static String getPageSql(ParaMap paraMap) {
        paraMap.validateUserParas();
        SqlItem sqlItem = paraMap.getSqlItem();
        String sqlDeal = sqlItem.getSqlDeal();
        if (sqlDeal == null) {
            throw new DbException("sqlDeal不应该为空", 1002);
        }
        Page page = paraMap.getPage();
        if (page == null) {
            sqlItem.setSqlRun(sqlDeal);
            return sqlDeal;
        }
        final VAL<String, JSONMap> pageSql = pageSql(sqlDeal, page, paraMap instanceof AParaTable ? ((AParaTable<?>)paraMap).getTableName() : null);
        paraMap.addScopedParas(pageSql.v2);
        return pageSql.v1;
    }

    /**
     * 转换成翻页sql
     *
     * @throws Exception
     */
    private static VAL<String, JSONMap> pageSql(String sql, Page page, String tableName) {
        String _orderBy = page.getSortSql(tableName);
        Long _begin;
        Long _end;
        Long _pageSize = page.getSize();

        if (page.getSize() == 0) {
            _pageSize = null;
            _begin = null;
            _end = null;
        } else {
            //current=0表示不分页
            if (page.getCurrent() == 0) {
                _begin = null;
                _pageSize = null;
                _end = null;
            } else {
                _begin = page.getCurrent() * page.getSize() - page.getSize();
                _end = _begin + page.getSize();
            }
        }
        JSONMap p = new JSONMap();
        p.put("_sql", sql);
        p.put("_begin", _begin);
        p.put("_end", _end);
        p.put("_pageSize", _pageSize);
        p.put("_orderBy", _orderBy);
        p.put("_dlz_page_begin", _begin);
        p.put("_dlz_page_end", _end);
        p.put("_dlz_page_pageSize", _pageSize);
        String sqlPage = expandSql(p, pageTemplate(SqlHolder.getSql("key.comm.pageSql")));
        // 旧模板变量只在展开时使用，不进入业务参数表。
        p.keySet().removeIf(key -> !key.startsWith("_dlz_page_"));
        return VAL.of(sqlPage, p);
    }

    /**
     * 转换成翻页sql
     *
     * @throws Exception
     */
    private static String pageTemplate(String template) {
        // 只改写分页模板自身的绑定，注入原查询后不再重命名业务参数。
        Matcher matcher = PATTERN_PREPARE.matcher(SqlText.code(template, false));
        StringBuilder sql = new StringBuilder();
        int start = 0;
        while (matcher.find()) {
            String key = matcher.group(1);
            if ("_begin".equals(key) || "_end".equals(key) || "_pageSize".equals(key)) {
                sql.append(template, start, matcher.start()).append("#{_dlz_page").append(key).append('}');
                start = matcher.end();
            }
        }
        return sql.append(template.substring(start)).toString();
    }

    public static JdbcItem getPageSql(ParaJdbc paraMap) {
        String sqlDeal = paraMap.getSqlItem().getSqlDeal();
        if (sqlDeal == null) {
            throw new DbException("sqlDeal不应该为空", 1002);
        }
        Page page = paraMap.getPage();
        final Object[] paras = paraMap.getParas();
        if (page == null) {
            return JdbcItem.of(sqlDeal, paras);
        }
        final VAL<String, JSONMap> pageSql = pageSql(sqlDeal, page, null);
        JdbcItem jdbcItem = dealToJdbcSql(pageSql.v1, pageSql.v2);
        Object[] jdbcPara = new Object[jdbcItem.paras.length + paras.length];
        for (int i = 0; i < paras.length; i++) {
            jdbcPara[i] = paras[i];
        }
        for (int i = 0; i < jdbcItem.paras.length; i++) {
            jdbcPara[i + paras.length] = jdbcItem.paras[i];
        }
        return JdbcItem.of(jdbcItem.sql, jdbcPara);
    }

    /**
     * 转换成查询条数sql
     *
     * @throws Exception
     */
    public static String getCntSql(String sql) {
        return com.dlz.db.internal.sql.CountSql.wrap(sql);
    }

    /**
     * sql 语句中 ${aa} 的内容进行文本替换
     *
     * @param sql
     * @param m
     * @param replaceTimes
     */
    public static String replaceSql(String sql, Map<String, Object> m, int replaceTimes) {
        int length = sql.length();
        if ((length > 500000 || replaceTimes++ > 3000) && PATTERN_REPLACE.matcher(SqlText.withoutComments(sql)).find()) {
            throw new DbException("sql过长或出现引用死循环！", 1002);
        }
        Matcher mat = PATTERN_REPLACE.matcher(SqlText.withoutComments(sql));
        int start = 0;
        StringBuilder sb = new StringBuilder();
        while (mat.find()) {
            String key = sql.substring(mat.start(1), mat.end(1));
            Object o = JsonUtil.at(m, key);
            if (o == null && key.startsWith("key.")) {
                o = getConditionStr(SqlHolder.getSql(key), m);
            }
            String matStr = "";
            if (o != null) {
                if (o instanceof Object[] || o instanceof Collection) {
                    matStr = getSqlInStr(o);
                } else {
                    matStr = String.valueOf(o);
                }
            }
            sb.append(sql, start, mat.start());
            sb.append(replaceSql(matStr, m, replaceTimes));
            start = mat.end();
        }
        if (start == 0) {
            return sql;
        }
        sb.append(sql, start, length);
        return replaceSql(sb.toString(), m, replaceTimes);
    }

    /**
     * sql 语句中 [] 提交内容进行处理
     *
     * @param sql
     * @param m
     */
    public static String getConditionStr(String sql, Map<String, Object> m) {
        StringBuilder result = new StringBuilder(sql.length());
        for (int i = 0; i < sql.length();) {
            int protectedEnd = SqlText.protectedEnd(sql, i, false);
            if (protectedEnd > i) {
                result.append(sql, i, protectedEnd); i = protectedEnd; continue;
            }
            if (sql.charAt(i) != '[') { result.append(sql.charAt(i++)); continue; }
            int depth = 1, end = i + 1;
            for (; end < sql.length(); end++) {
                int skip = SqlText.protectedEnd(sql, end, false);
                if (skip > end) { end = skip - 1; continue; }
                if (sql.charAt(end) == '[') depth++;
                else if (sql.charAt(end) == ']' && --depth == 0) break;
            }
            if (end == sql.length()) { result.append(sql.substring(i)); break; }
            String condition = sql.substring(i + 1, end);
            Matcher prepared = PATTERN_PREPARE.matcher(SqlText.code(condition, false));
            Matcher replacement = PATTERN_REPLACE.matcher(SqlText.withoutComments(condition));
            boolean dynamic = false, append = false;
            while (prepared.find()) {
                dynamic = true;
                append |= isNotEmpty(m, condition.substring(prepared.start(1), prepared.end(1)));
            }
            while (replacement.find()) {
                dynamic = true;
                append |= isNotEmpty(m, condition.substring(replacement.start(1), replacement.end(1)));
            }
            if (!dynamic) {
                // 无模板参数的中括号保留为引用标识符，不再误删 [column]。
                result.append(sql, i, end + 1);
            } else if (append) {
                String expanded = getConditionStr(condition, m);
                Matcher control = PATTERN_NONE.matcher(SqlText.code(expanded, false));
                int start = 0;
                while (control.find()) {
                    result.append(expanded, start, control.start()); start = control.end();
                }
                result.append(expanded.substring(start));
            }
            i = end + 1;
        }
        return result.toString();
    }
    private static boolean isNotEmpty(Map<String, Object> m, String key) {
        Object o = JsonUtil.at(m, key);
        return o != null && !"".equals(o);
    }

    public static String getSqlInStr(Object o) {
        if (StringUtils.isEmpty(o)) {
            throw new SystemException("转换成in的参数不能为空！");
        }
        boolean isNum = true;
        if (o instanceof CharSequence) {
            String valueOf = String.valueOf(o);
            o = valueOf.replaceAll("\\s*,\\s*", ",").trim().split(",");
        } else if (o instanceof Number) {
            return o.toString();
        } else if (o instanceof Collection) {
            o = StringUtils.listToArray((Collection<?>) o);
        } else if (!(o instanceof Object[])) {
            throw new SystemException("转换成in的参数只能是字符串或者列表，数组");
        }

        // 转义只处理副本，调用方可以重复使用同一参数数组。
        Object[] o2 = ((Object[]) o).clone();
        for (int i = 0; i < o2.length; i++) {
            if (o2[i] instanceof Number) {
                continue;
            }
            String valueOf = String.valueOf(o2[i]);
            if (!PATTERN_IS_NUM.matcher(valueOf).find()) {
                isNum = false;
                if (valueOf.startsWith("'") && valueOf.endsWith("'")) {
                    valueOf = valueOf.substring(1, valueOf.length() - 1);
                }
                o2[i] = valueOf.replaceAll("'", "''");
            }
        }
        if (isNum) {
            return StringUtils.join(o2, ",");
        }
        return "'" + StringUtils.join(o2, "','") + "'";
    }
}
