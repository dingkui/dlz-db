package com.dlz.db.core;

import com.dlz.db.exception.DbException;


import javax.sql.DataSource;
import java.sql.Connection;

import java.util.function.Supplier;

/**
 * 事务执行器接口。
 * <p>抽象事务执行逻辑，支持不同框架的事务实现（Spring、Solon 等）。</p>
 *
 * <p>事务传播级别：仅支持 REQUIRED（默认）</p>
 * <p>异常处理：任何异常都会触发回滚</p>
 */
//@FunctionalInterface
public interface ITxExecutor {

    /**
     * 在事务中执行任务。
     * <p>如果执行过程中抛出异常，事务将回滚；否则提交。</p>
     *
     * @param task 要执行的任务
     * @param <T>  返回值类型
     * @return 任务执行结果
     * @throws Exception 执行失败或事务异常
     */
    default <T> T execute(Supplier<T> task) throws Exception {
        DataSource dataSource = getDataSource();
        // 已在事务中：直接复用外层连接，不重复 begin/commit
        if (hasBinding(dataSource)) {
            return runInExisting(task);
        }
        return runNewTransaction(dataSource, task);
    }

    DataSource getDataSource();
    boolean hasBinding(DataSource dataSource);

    /**
     * 打开由调用方独占并关闭的连接，不能返回业务事务已绑定的连接。
     * 使用事务感知数据源代理的适配器，应覆盖此方法取得其底层数据源。
     */
    default Connection openIndependentConnection(DataSource source) throws java.sql.SQLException {
        return source.getConnection();
    }
    void bind(DataSource dataSource,Connection connection);
    void unBind(DataSource dataSource);



    default <T> T runInExisting(Supplier<T> task) {
        try {
            return task.get();
        } catch (DbException e) {
            throw e;
        } catch (Exception e) {
            throw new DbException("事务执行失败：" + e.getMessage(), 1003, e);
        }
    }

    default <T> T runNewTransaction(DataSource dataSource, Supplier<T> task) throws Exception {
        Connection connection = null;
        boolean bound = false;
        boolean completed = false;
        boolean prevAutoCommit = true;
        Throwable failure = null;
        T result = null;
        try {
            connection = dataSource.getConnection();
            prevAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            bind(dataSource, connection);
            bound = true;
            result = task.get();
            connection.commit();
            completed = true;
        } catch (Throwable e) {
            failure = e;
            if (connection != null) {
                try {
                    connection.rollback();
                    completed = true;
                } catch (Throwable rollbackFailure) {
                    if (rollbackFailure != e) e.addSuppressed(rollbackFailure);
                }
            }
        } finally {
            if (bound) {
                try { unBind(dataSource); }
                catch (Throwable e) {
                    if (failure == null) failure = e;
                    else if (failure != e) failure.addSuppressed(e);
                }
            }
            if (connection != null) {
                // 回滚失败时不可恢复自动提交，否则可能提交未完成的事务。
                if (completed) {
                    try { connection.setAutoCommit(prevAutoCommit); }
                    catch (Throwable e) {
                        if (failure == null) failure = e;
                        else if (failure != e) failure.addSuppressed(e);
                    }
                }
                try { connection.close(); }
                catch (Throwable e) {
                    if (failure == null) failure = e;
                    else if (failure != e) failure.addSuppressed(e);
                }
            }
        }
        if (failure instanceof Error) throw (Error) failure;
        if (failure != null) {
            throw new DbException("事务执行失败：" + failure.getMessage(),
                    failure instanceof DbException ? 1006 : 1003, failure);
        }
        return result;
    }
    /**
     * 在事务中执行无返回值的任务。
     *
     * @param task 要执行的任务
     * @throws Exception 执行失败或事务异常
     */
    default void execute(Runnable task) throws Exception {
        execute(() -> {
            task.run();
            return null;
        });
    }
}
