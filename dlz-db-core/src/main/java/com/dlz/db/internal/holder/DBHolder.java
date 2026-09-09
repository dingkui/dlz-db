package com.dlz.db.internal.holder;

import com.dlz.db.core.*;
import com.dlz.db.core.ds.DataSourceConfig;
import com.dlz.db.interceptor.DbPlugin;
import com.dlz.db.interceptor.LogicDeleteInterceptor;
import com.dlz.db.internal.SegmentIdGenerator;
import com.dlz.db.internal.service.ICommService;
import com.dlz.db.internal.service.impl.CommServiceImpl;
import lombok.extern.slf4j.Slf4j;

import com.dlz.db.internal.inf.IExecutorQuery;
import com.dlz.db.internal.para.AParaTable;
import com.dlz.db.internal.para.AParaPojo;
import com.dlz.db.option.*;
import javax.sql.DataSource;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 数据库配置信息
 */
@Slf4j
public class DBHolder {
    private static volatile ISqlExecutor sqlExecutor;
    private static volatile ICommService service;
    private static volatile DlzDbProperties properties;
    private static volatile DlzDbAdapter dbAdapter;
    private static final SegmentIdGenerator segmentIdGenerator = new SegmentIdGenerator(() -> getSqlConfig().getSequenceStep());

    /** 缓存适配器创建的 SQL 执行器，供数据库操作复用。 */
    public static ISqlExecutor getSqlExecutor() {
        if (sqlExecutor == null) {
            sqlExecutor = dbAdapter.getSqlExecutor();
        }
        return sqlExecutor;
    }


    public static ICommService getService() {
        if (service == null) {
            service = new CommServiceImpl(getSqlExecutor());
        }
        return service;
    }

    public static ITxExecutor getTxExecutor(DataSourceConfig dataSourceConfig) {
        return dbAdapter.createTxExecutor(dataSourceConfig);
    }


    public static synchronized DlzDbAdapter init(DlzDbProperties sqlConfig,
                                    Supplier<DataSource> dataSourceMaker,
                                    Supplier<ISqlExecutor> sqlExecutorMaker,
                                    Function<DataSource, ITxExecutor> txExecutorMaker) {
        if(dbAdapter==null){
            DlzDbAdapter candidate = new DlzDbAdapter(sqlConfig, dataSourceMaker, sqlExecutorMaker, txExecutorMaker);
            // 自动注册逻辑删除插件（根据配置判断是否启用）
            String logicDeleteField = sqlConfig.getLogicDeleteField();
            if (logicDeleteField != null && !logicDeleteField.isEmpty()) {
                DbPlugin.registerInterceptor(new LogicDeleteInterceptor(logicDeleteField));
            }
            DbPlugin.freezeDefaultOptions();
            dbAdapter = candidate;
        }
        return dbAdapter;
    }

    /** 获取初始化时绑定的数据库配置。 */
    public static DlzDbProperties getSqlConfig() {
        if (properties == null) {
            properties = dbAdapter.getSqlConfig();
        }
        return properties;
    }

    /** 数据源生命周期结束时丢弃其本地号段。 */
    public static void clearSequenceCache(DataSourceConfig config) {
        segmentIdGenerator.clear(config);
    }

    public static long sequence(String tableName, long initSeq) {
        return segmentIdGenerator.nextId(tableName, initSeq);
    }
    public static long sequence(String tableName, String idColumn, long count) {
        return segmentIdGenerator.nextId(tableName, idColumn, count);
    }
    public static long sequence(String tableName) {
        return sequence(tableName, 1);
    }

    public static <R> R doDb(Function<ICommService, R> s) {
        try (SqlRunThreadHolder.QueryScope scope = new SqlRunThreadHolder.QueryScope()) {
            return s.apply(getService());
        }
    }

    private static final ThreadLocal<OptionExecution> OPTION_EXECUTION = new ThreadLocal<>();

    /** 一次查询统一解析 Option，分页统计与列表共用；嵌套查询结束后恢复外层。 */
    public static <R> R doDb(IExecutorQuery<?> query, Function<ICommService, R> action) {
        return doDb(service -> {
            OptionExecution previous = OPTION_EXECUTION.get();
            try {
                Object para = query instanceof AParaPojo ? ((AParaPojo<?, ?>) query).getPm() : query;
                AParaTable<?> maker = para instanceof AParaTable ? (AParaTable<?>) para : null;
                DbOptions options = maker == null ? query.getDbOptions()
                        : DbPlugin.effectiveOptions(DbOperation.SELECT, maker.getTableName(), query.getDbOptions());
                OPTION_EXECUTION.set(new OptionExecution(maker, options));
                ConvertOption convert = options.get(ConvertOption.class);
                if (convert == null) SqlRunThreadHolder.removeConvertorToFieldName();
                else SqlRunThreadHolder.setConvertorToFieldName(convert.getConvertor());
                return action.apply(service);
            } finally {
                if (previous == null) OPTION_EXECUTION.remove(); else OPTION_EXECUTION.set(previous);
            }
        });
    }

    /** 内部 SQL 改写沿用原操作选项，避免 DELETE 权限被当成 UPDATE 选项丢弃。 */
    public static <R> R doDb(com.dlz.db.internal.inf.ISqlPara executor, DbOptions options,
                             Function<ICommService, R> action) {
        return doDb(service -> {
            OptionExecution previous = OPTION_EXECUTION.get();
            Object para = executor instanceof AParaPojo ? ((AParaPojo<?, ?>) executor).getPm() : executor;
            AParaTable<?> maker = para instanceof AParaTable ? (AParaTable<?>) para : null;
            OPTION_EXECUTION.set(new OptionExecution(maker, options));
            try {
                return action.apply(service);
            } finally {
                if (previous == null) OPTION_EXECUTION.remove(); else OPTION_EXECUTION.set(previous);
            }
        });
    }
    /** SQL 构建复用当前查询的有效选项；独立构建和其他操作现场解析。 */
    public static DbOptions effectiveOptions(AParaTable<?> maker, DbOperation operation) {
        OptionExecution execution = OPTION_EXECUTION.get();
        return execution != null && execution.maker == maker
                ? execution.options
                : DbPlugin.effectiveOptions(operation, maker.getTableName(), maker.getDbOptions());
    }

    private static final class OptionExecution {
        final AParaTable<?> maker;
        final DbOptions options;
        OptionExecution(AParaTable<?> maker, DbOptions options) {
            this.maker = maker;
            this.options = options;
        }
    }
    public static <R> R doDao(Function<ISqlExecutor, R> s) {
        return s.apply(getSqlExecutor());
    }
}
