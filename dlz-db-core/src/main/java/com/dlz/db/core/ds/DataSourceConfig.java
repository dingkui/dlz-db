package com.dlz.db.core.ds;

import com.dlz.db.dialect.DbDialect;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.dialect.DialectRegistry;
import com.dlz.db.dialect.SchemaDialect;
import com.dlz.db.dialect.rowMapper.ResultMapRowMapper;
import com.dlz.kit.exception.SystemException;
import com.dlz.kit.util.ValUtil;
import lombok.AccessLevel;
import lombok.Setter;

import javax.sql.DataSource;

public class DataSourceConfig {
    public final DataSourceProperty property;

    public DataSourceConfig(DataSourceProperty property) {
        this.property = property;
    }

    @Setter(AccessLevel.NONE)
    private ResultMapRowMapper rowMapper;

    private DbDialect dialect;
    private SchemaDialect schemaDialect;

    public synchronized ResultMapRowMapper getRowMapper() {
        if (rowMapper != null) {
            return rowMapper;
        }
        rowMapper = getDialect().mapping().createRowMapper();
        return rowMapper;
    }

    private DataSource dataSource;
    private DataSource sequenceDataSource;

    /**
     * 设置可选的独立取号连接池，必须与业务源指向相同数据库和 schema。
     * 由调用方管理其生命周期；替换前须停止旧配置上的取号任务。
     */
    public synchronized void setSequenceDataSource(DataSource sequenceDataSource) {
        com.dlz.db.internal.holder.DBHolder.clearSequenceCache(this);
        this.sequenceDataSource = sequenceDataSource;
    }

    public synchronized DataSource getSequenceDataSource() {
        return sequenceDataSource == null ? getDataSource() : sequenceDataSource;
    }

    /** 初始化与替换使用同一把锁；替换前由调用方结束旧数据源的使用并关闭。 */
    public synchronized void setDataSource(DataSource dataSource) {
        PojoCache.clearDataSource(this);
        com.dlz.db.internal.holder.DBHolder.clearSequenceCache(this);
        this.dataSource = dataSource;
        this.sequenceDataSource = null;
        rowMapper = null;
        dialect = null;
        schemaDialect = null;
    }
    public synchronized DataSource getDataSource() {
        if (dataSource != null) {
            return dataSource;
        }
        try {
            IDataSourceCreator dataSourceCreator;
            if (ValUtil.isEmpty(property.getCreatorClassName())) {
                dataSourceCreator = new DataSourceCreatorHikari();
            } else {
                dataSourceCreator = (IDataSourceCreator) Class.forName(property.getCreatorClassName()).newInstance();
            }
            dataSource = dataSourceCreator.createDataSource(property);
            // 创建新的数据源
            return dataSource;
        } catch (Exception e) {
            throw new RuntimeException("取得数据源失败: " + e.getMessage(), e);
        }
    }

    /** 当前数据源使用的方言。 */
    public synchronized DbDialect getDialect() {
        if (dialect != null) {
            return dialect;
        }
        dialect = DialectRegistry.resolve(null, property.getUrl());
        if (dialect == null && dataSource != null) {
            try (java.sql.Connection connection = dataSource.getConnection()) {
                dialect = DialectRegistry.resolve(connection.getMetaData(), property.getUrl());
            } catch (Exception ignored) {
                // 保持统一的未识别异常，避免暴露探测连接异常。
            }
        }
        if (dialect == null) {
            throw new SystemException("未识别的数据库方言: " + property.getUrl());
        }
        return dialect;
    }

    public synchronized SchemaDialect getSchemaDialect() {
        if (schemaDialect == null) {
            schemaDialect = getDialect().schema();
        }
        return schemaDialect;
    }

    /** 关闭当前实例；后续访问仍按原约定重新创建。调用方须先停止使用旧连接。 */
    public synchronized void close() throws Exception {
        PojoCache.clearDataSource(this);
        sequenceDataSource = null;
        com.dlz.db.internal.holder.DBHolder.clearSequenceCache(this);
        if (dataSource != null) {
            if (dataSource instanceof AutoCloseable) {
                ((AutoCloseable) dataSource).close();
            }
            dataSource = null;
        }
        if (rowMapper != null) {
            rowMapper = null;
        }
        schemaDialect = null;
    }

    public String getName() {
        return property.getName();
    }
    public String getSchema() {
        return property.getSchema();
    }
}
