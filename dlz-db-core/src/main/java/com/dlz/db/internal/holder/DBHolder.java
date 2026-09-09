package com.dlz.db.internal.holder;

import com.dlz.db.core.*;
import com.dlz.db.core.ds.DataSourceConfig;
import com.dlz.db.interceptor.DbPlugin;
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
                DbPlugin.register(com.dlz.db.plugin.DbOptionPlugin.of(new LogicDeleteOption(logicDeleteField)));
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
                if (maker == null) {
                    for (DbOption option : options.asList()) {
                        if (!(option instanceof ConvertOption))
                            throw new com.dlz.db.exception.DbParameterException("原生及预设 SQL 查询只支持结果列名转换 Option");
                    }
                }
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

    /** 没有执行作用域时，手动创建的上下文拥有独立快照。 */
    public static OptionValues currentOptionValues() {
        OptionExecution execution = OPTION_EXECUTION.get();
        return execution == null ? new OptionValues(false) : execution.values;
    }

    private static AParaTable<?> tableMaker(Object executor) {
        Object para = executor instanceof AParaPojo ? ((AParaPojo<?, ?>) executor).getPm() : executor;
        return para instanceof AParaTable ? (AParaTable<?>) para : null;
    }

    /** 每次真正调用建立新快照，嵌套调用即使复用同一构造器也相互隔离。 */
    public static <R> R withOptions(Object executor, DbOperation operation, boolean batch, Supplier<R> action) {
        AParaTable<?> maker = tableMaker(executor);
        if (maker == null) return action.get();
        DbOptions options = DbPlugin.effectiveOptions(operation, maker.getTableName(), maker.getDbOptions());
        OptionExecution previous = OPTION_EXECUTION.get();
        OPTION_EXECUTION.set(new OptionExecution(maker, options, new OptionValues(batch)));
        try { return action.get(); }
        finally { restoreOptions(previous); }
    }

    /** 同一次构建内所有桩点共用快照；预览 SQL 不把本次值留给下次执行。 */
    public static void buildWithOptions(AParaTable<?> maker, DbOperation operation,
                                        java.util.function.Consumer<DbOptions> action) {
        OptionExecution current = OPTION_EXECUTION.get();
        if (current != null && current.maker == maker) {
            action.accept(current.options);
        } else {
            withOptions(maker, operation, false, () -> {
                action.accept(OPTION_EXECUTION.get().options);
                return null;
            });
        }
    }

    /** 写入入口的操作类型由结构化构造器确定，原生 SQL 不增加默认策略。 */
    public static <R> R writeDb(com.dlz.db.internal.inf.ISqlPara executor, Function<ICommService, R> action) {
        AParaTable<?> maker = tableMaker(executor);
        if (maker == null && executor instanceof DbOptionAware && !((DbOptionAware)executor).getDbOptions().isEmpty())
            throw new com.dlz.db.exception.DbParameterException("原生及预设 SQL 写入不支持结构化 Option 策略");
        DbOperation operation = maker instanceof com.dlz.db.wrapper.TableInsert ? DbOperation.INSERT : DbOperation.UPDATE;
        return doDb(service -> withOptions(executor, operation, false, () -> action.apply(service)));
    }

    /** DELETE 改写仅更换物理构造器，沿用删除判断阶段的业务快照。 */
    public static <R> R rewriteDb(com.dlz.db.internal.inf.ISqlPara executor, DbOptions options,
                                  Function<ICommService, R> action) {
        OptionExecution previous = OPTION_EXECUTION.get();
        OPTION_EXECUTION.set(new OptionExecution(tableMaker(executor), options,
                previous == null ? new OptionValues(false) : previous.values));
        try { return doDb(action); }
        finally { restoreOptions(previous); }
    }

    /** 构建阶段保存最终写入快照，结果桩点读取同一快照。 */
    public static void recordWrite(com.dlz.db.option.point.context.FieldContext context) {
        OptionExecution execution = OPTION_EXECUTION.get();
        if (execution != null) execution.values.setWrite(context);
    }

    public static void afterRows(Object executor, int rows) { afterExecution(executor,(long)rows,null,null); }
    public static void afterGeneratedKey(Object executor, Long key) { afterExecution(executor,null,key,null); }
    public static void afterBatch(Object executor, com.dlz.db.model.BatchResult result) { afterExecution(executor,null,null,result); }

    private static void afterExecution(Object executor, Long rows, Long key, com.dlz.db.model.BatchResult batch) {
        OptionExecution execution = OPTION_EXECUTION.get();
        if (execution == null || execution.maker == null || execution.maker != tableMaker(executor)) return;
        com.dlz.db.option.point.context.FieldContext write = batch == null ? execution.values.getWrite() : null;
        DbOperation sqlOperation = write == null ? execution.options.getOperation() : write.getSqlOperation();
        com.dlz.db.option.point.context.ExecutionContext context = new com.dlz.db.option.point.context.ExecutionContext(
                execution.options.getOperation(),sqlOperation,execution.maker.getTableName(),execution.maker.getEntityType(),
                execution.options,write,rows,key,batch);
        for (com.dlz.db.option.point.AfterExecutionPoint point : execution.options.getPointBindings()
                .chain(com.dlz.db.option.point.AfterExecutionPoint.class)) point.afterExecution(context);
    }

    private static void restoreOptions(OptionExecution previous) {
        if (previous == null) OPTION_EXECUTION.remove(); else OPTION_EXECUTION.set(previous);
    }

    private static final class OptionExecution {
        final AParaTable<?> maker;
        final DbOptions options;
        final OptionValues values;
        OptionExecution(AParaTable<?> maker, DbOptions options) {
            this(maker, options, new OptionValues(false));
        }
        OptionExecution(AParaTable<?> maker, DbOptions options, OptionValues values) {
            this.maker = maker;
            this.options = options;
            this.values = values;
        }
    }
    public static <R> R doDao(Function<ISqlExecutor, R> s) {
        return s.apply(getSqlExecutor());
    }
}
