package com.dlz.db;

import com.dlz.db.util.NativeSqlUtil;
import com.dlz.db.dialect.DbDialect;
import com.dlz.db.dialect.SchemaDialect;
import com.dlz.db.exception.DbException;
import com.dlz.db.core.ds.DataSourceConfig;
import com.dlz.db.core.ds.DataSourceProperty;
import com.dlz.db.dialect.rowMapper.ResultMapRowMapper;
import com.dlz.kit.exception.SystemException;
import com.dlz.kit.util.StringUtils;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 动态数据源上下文持有者
 * 使用 ThreadLocal 管理当前线程的数据源选择。
 * <p>本类只负责数据源的注册、切换、删除，不处理事务。事务由 {@link DBTx} 提供。</p>
 */
@Slf4j
public class DBDynamic {
    static final String DEFAULT_NAME = "default";
    final ThreadLocal<DataSourceConfig> HOLDER_config = new ThreadLocal<>();

    private final Map<String, DataSourceConfig> configPool = new ConcurrentHashMap<>();

    /**
     * 切换到指定数据源执行（不开启事务）
     */
    /**
     * 在当前线程切换数据源后执行任务。
     * <p>该方法只切换数据源，不开启事务，也不提供跨数据源原子性。
     * 如果回调内部切换到多个数据源，各数据源上的事务彼此独立，不属于分布式事务。</p>
     */
    public <T> T use(String name, Supplier<T> c) {
        DataSourceConfig config = configPool.get(name);
        if (config == null) {
            throw new SystemException("数据源不存在: " + name);
        }
        DataSourceConfig previous = HOLDER_config.get();
        try {
            HOLDER_config.set(config);
            return c.get();
        } catch (Exception e) {
            if (e instanceof DbException) {
                throw (DbException) e;
            }
            throw new DbException("执行失败：" + e.getMessage(), 1003, e);
        } finally {
            if (previous == null) {
                HOLDER_config.remove();
            } else {
                HOLDER_config.set(previous);
            }
        }
    }

    /**
     * 切换到指定数据源执行（无返回值版本）
     */
    public void use(String name, Runnable r) {
        use(name, () -> {
            r.run();
            return null;
        });
    }
    /**
     * 获取当前线程的数据源配置（包级可见，供 {@link DBTx} 使用）
     */
    public DataSourceConfig getCurrentConfig() {
        DataSourceConfig config = HOLDER_config.get();
        if (config == null) {
            config = configPool.get(DEFAULT_NAME);
        }
        if (config == null) {
            throw new SystemException("数据源不存在:" + DEFAULT_NAME);
        }
        return config;
    }

    /**
     * 根据名称获取数据源配置（包级可见，供 {@link DBTx} 使用）
     */
    DataSourceConfig getConfigByName(String name) {
        DataSourceConfig config = configPool.get(name);
        if (config == null) {
            throw new SystemException("数据源不存在: " + name);
        }
        return config;
    }

    /**
     * 获取当前线程的数据源配置
     */
    private DataSourceConfig getConfig() {
        return getCurrentConfig();
    }

    /** 清理当前数据源的全部表结构和派生映射；下次使用时重新加载。 */
    public void clearMetadata() {
        com.dlz.db.internal.holder.PojoCache.clearDataSource(getCurrentConfig());
    }

    /** 清理当前数据源、当前 schema 下指定表的结构和派生映射。 */
    public void clearMetadata(String table) {
        DataSourceConfig config = getCurrentConfig();
        com.dlz.db.internal.holder.PojoCache.clearTable(config, config.getSchema(), table);
    }

    /** 获取当前线程的数据源。 */
    public DataSource getDataSource() {
        return getConfig().getDataSource();
    }

    /**
     * 为当前数据源配置独立取号连接池；须指向同一数据库和 schema，由调用方关闭。
     * 传 null 恢复使用业务连接池。仅在初始化或停止旧取号任务后修改。
     */
    public void setSequenceDataSource(DataSource source) {
        getCurrentConfig().setSequenceDataSource(source);
    }


    /**
     * 获取当前线程的数据源名称
     */
    public String getUsedDataSourceName() {
        DataSourceConfig config = HOLDER_config.get();
        if (config == null) {
            return null;
        }
        return config.property.getName();
    }

    /**
     * 获取当前线程的数据源的列映射器
     */
    public ResultMapRowMapper getRowMapper() {
        return getConfig().getRowMapper();
    }

    /** 当前线程数据源使用的方言。 */
    public DbDialect getDialect() {
        return getConfig().getDialect();
    }

    public SchemaDialect getSchemaDialect() {
        return getConfig().getSchemaDialect();
    }


    /**
     * 更新数据源
     */
    public synchronized boolean setDefaultDataSource(DataSource dataSource) {
        if (dataSource != null) {
            final DataSourceProperty defaultProperties = new DataSourceProperty();
            String name = DEFAULT_NAME;
            defaultProperties.setName(name);
            final DataSourceConfig v = new DataSourceConfig(defaultProperties);
            v.setDataSource(dataSource);
            DataSourceConfig previous = configPool.put(name, v);
            if (previous != null) {
                com.dlz.db.internal.holder.DBHolder.clearSequenceCache(previous);
                com.dlz.db.internal.holder.PojoCache.clearDataSource(previous);
            }
            Connection connection = null;
            try {
                if (dataSource instanceof HikariDataSource) {
                    HikariDataSource hds = (HikariDataSource) dataSource;
                    defaultProperties.setUrl(hds.getJdbcUrl());
                    defaultProperties.setUsername(hds.getUsername());
                } else {
                    connection = dataSource.getConnection();
                    DatabaseMetaData metaData = connection.getMetaData();
                    if (metaData == null) {
                        log.debug("数据源 [{}] 元数据不可用，跳过驱动信息探测", name);
                    } else {
                        defaultProperties.setDriverClassName(metaData.getDriverName());
                        defaultProperties.setUrl(metaData.getURL());
                        defaultProperties.setUsername(metaData.getUserName());
                        defaultProperties.setDbProductName(metaData.getDatabaseProductName());// 如 "MySQL", "Oracle", "PostgreSQL"
                    }
                }
            } catch (Exception e) {
                log.error("获取数据库类型失败: {}", name, e);
                // 忽略错误
            } finally {
                if (connection != null) {
                    try {
                        connection.close();
                    } catch (Exception e) {
                        log.warn("关闭连接失败", e);
                    }
                }
            }
            return true;
        }
        return false;
    }

    /**
     * 更新数据源
     */
    public boolean setDataSource(DataSourceProperty properties) {
        if (properties == null) {
            throw new SystemException("数据源配置不能为空");
        }
        String name = properties.getName();
        if (StringUtils.isEmpty(name)) {
            name = DEFAULT_NAME;
        }
        try {
            DataSourceConfig replacement = new DataSourceConfig(properties);
            DataSourceConfig previous = configPool.put(name, replacement);
            if (previous != null) {
                try {
                    previous.close();
                } catch (Exception e) {
                    log.warn("关闭旧数据源时发生错误", e);
                }
            }
            if (name.equals(DEFAULT_NAME)) {
                log.warn("修改系统默认数据源: {}", properties.getUrl());
            }
            // 创建新的数据源
            return true;
        } catch (Exception e) {
            throw new RuntimeException("更新数据源失败: " + e.getMessage(), e);
        }
    }

    /**
     * 删除数据源
     */
    public synchronized boolean removeDataSource(String name) {
        // 只移除本次取得的旧配置，关闭期间允许注册同名新配置。
        DataSourceConfig config = configPool.remove(name);
        if (config != null) {
            try {
                config.close();
                return true;
            } catch (Exception e) {
                log.warn("关闭数据源时发生错误", e);
                return false;
            }
        }
        return false;
    }

    /**
     * 测试数据源连接（不注册到 configPool，测完即关）。
     * <p>失败抛 {@link DbException}，成功返回 void。内部用 DriverManager 直连，不走连接池。</p>
     *
     * @param properties 数据源配置（url / username / password / driverClassName / testQuery）
     */
    public void testConnection(DataSourceProperty properties) {
        if (properties == null) {
            throw new SystemException("数据源配置不能为空");
        }
        if (StringUtils.isEmpty(properties.getUrl())) {
            throw new SystemException("数据源 url 不能为空");
        }
        Connection conn = null;
        try {
            // 如指定驱动类则显式加载（兼容老驱动）
            if (StringUtils.isNotEmpty(properties.getDriverClassName())) {
                Class.forName(properties.getDriverClassName());
            }
            conn = java.sql.DriverManager.getConnection(
                    properties.getUrl(),
                    properties.getUsername(),
                    properties.getPassword()
            );
            // 简单校验连接可用
            try (java.sql.Statement st = conn.createStatement()) {
                st.execute(NativeSqlUtil.requireSafeConnectionTestQuery(properties.getTestQuery()));
            }
        } catch (IllegalArgumentException e) {
            throw new SystemException(e.getMessage());
        } catch (Exception e) {
            throw new DbException("数据源连接测试失败: " + e.getMessage(), 1005, e);
        } finally {
            if (conn != null) {
                try {
                    conn.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * 获取所有数据源名称
     */
    public Set<String> getAllDataSourceNames() {
        return new HashSet<>(configPool.keySet());
    }

    /**
     * 获取当前线程的数据源名称
     */
    public DataSourceProperty getDataSourceProperty(String name) {
        DataSourceConfig config = configPool.get(name);
        if (config == null) {
            throw new SystemException("数据源不存在:" + name);
        }
        return config.property;
    }
}
