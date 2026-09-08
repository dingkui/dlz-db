package com.dlz.db.core;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 数据库配置基类。
 * <p>包含所有框架通用的数据库配置，各框架可继承此类添加特定注解。</p>
 *
 * @since 7.0.0
 */
@Getter
@Setter
public class DlzDbProperties {
    /**
     * 数据库支持类
     */
    private String dbSupport = "";
    /**
     * 数据库中blob类型编码
     */
    private String blob_charset = "GBK";
    /**
     * sql路径配置
     **/
    private List<String> sqllist = new ArrayList<>(Arrays.asList("app/*"));
    /**
     * 从数据库中取得sql配置的sql
     **/
    private String sql = "SELECT sql_key as k ,sql_value as s FROM sys_sql";
    /**
     * 从数据库中取得sql配置是否开启,默认关闭
     **/
    private boolean useDbSql = false;
    /** 元数据永久缓存；保留旧配置读取入口，使用 DB.ds.clearMetadata 主动失效。 */
    @Deprecated
    public int getTableCacheTime() { return -1; }

    /** 旧 TTL 配置从未接入缓存，仅兼容永久值，避免静默接受无效配置。 */
    @Deprecated
    public void setTableCacheTime(int seconds) {
        if (seconds != -1) {
            throw new IllegalArgumentException("元数据使用永久缓存，tableCacheTime 仅兼容 -1；请用 DB.ds.clearMetadata 主动失效");
        }
    }
    /** 号段最小预留数量；首次使用每张表时生效，批次更大时按批次数量预留。 */
    private int sequenceStep = 1000;

    public void setSequenceStep(int sequenceStep) {
        if (sequenceStep <= 0) throw new IllegalArgumentException("号段步长必须大于 0");
        this.sequenceStep = sequenceStep;
    }

    /**
     * 逻辑删除字段
     **/
    private String logicDeleteField = "deleted";
    /**
     * sqlHelper配置
     */
    private Helper helper = new Helper();
    /**
     * 日志配置
     */
    private Log log = new Log();

    /**
     * 获取 sqllist 的不可变副本，防止外部修改
     */
    public List<String> getSqllist() {
        return Collections.unmodifiableList(sqllist);
    }

    /**
     * 设置 sqllist，创建副本以防止外部修改
     */
    public void setSqllist(List<String> sqllist) {
        this.sqllist = new ArrayList<>(sqllist);
    }

    /**
     * sqlHelper配置
     */
    @Getter
    @Setter
    public static class Helper {
        /**
         * 自动更新数据库扫码数据包
         */
        String packageName = "com.dlz";
        /**
         * 是否开启自动更新数据库，生产环境不应开启，可提高启动速度
         */
        boolean autoUpdate = false;
    }

    /**
     * 日志配置
     */
    @Getter
    @Setter
    public static class Log {
        /**
         * 是否显示结果日志
         */
        private boolean showResult = false;
        /**
         * 是否显示运行sql
         */
        private boolean showRunSql = false;
        /**
         * 日志中是否显示运行sql调用处,默认关闭
         */
        private boolean showCaller = false;
        /**
         * 慢 SQL 阈值（毫秒）,默认0,0表示不启用
         */
        private long slowSqlThreshold = 0l;
    }
}
