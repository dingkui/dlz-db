package com.dlz.db.spring;

import com.dlz.db.core.ITxExecutor;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.sql.Connection;
import java.util.function.Supplier;

/** 由 Spring 事务管理器负责 REQUIRED 参与、回滚标记和同步回调。 */
public class SpringTxExecutorAdapter implements ITxExecutor {
    private final DataSource dataSource;
    private final TransactionTemplate transaction;

    public SpringTxExecutorAdapter(DataSource dataSource) {
        this.dataSource = dataSource;
        this.transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Override public <T> T execute(Supplier<T> task) {
        // 即使已有事务也必须进入模板，内层失败才能标记外层回滚。
        return transaction.execute(status -> runInExisting(task));
    }

    @Override public <T> T runNewTransaction(DataSource source, Supplier<T> task) {
        if (source != dataSource) throw new IllegalArgumentException("事务数据源不匹配");
        return execute(task);
    }

    @Override public DataSource getDataSource() { return dataSource; }

    @Override public boolean hasBinding(DataSource source) {
        return TransactionSynchronizationManager.hasResource(unwrap(source));
    }

    @Override public Connection openIndependentConnection(DataSource source) throws java.sql.SQLException {
        return unwrap(source).getConnection();
    }

    private DataSource unwrap(DataSource source) {
        // 事务管理器也使用底层数据源作为绑定键；取号连接必须绕过事务感知代理。
        while (source instanceof org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy) {
            source = ((org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy) source).getTargetDataSource();
            if (source == null) throw new IllegalArgumentException("数据源代理缺少底层数据源");
        }
        return source;
    }

    /** 底层兼容接口只管理连接绑定，不创建或清除线程级事务同步状态。 */
    @Override public void bind(DataSource source, Connection connection) {
        TransactionSynchronizationManager.bindResource(unwrap(source), new ConnectionHolder(connection));
    }

    @Override public void unBind(DataSource source) {
        TransactionSynchronizationManager.unbindResource(unwrap(source));
    }
}