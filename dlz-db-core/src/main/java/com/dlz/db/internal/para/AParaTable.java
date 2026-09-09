package com.dlz.db.internal.para;

import com.dlz.db.internal.inf.ISqlPara;
import com.dlz.db.option.DbOptionAware;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.bean.TableInfo;
import com.dlz.db.util.DbConvertUtil;

/**
 * 构造单表的增删改查操作sql
 *
 * @author dingkui
 */
public abstract class AParaTable<T extends AParaTable> extends ParaMap<T>
        implements ISqlPara, DbOptionAware {
    private static final long serialVersionUID = 8374167270612933157L;
    private final String tableName;
    private Class<?> entityType;
    private java.util.Set<String> beanInputColumns = java.util.Collections.emptySet();

    /** 仅在 Pojo 本次构建期间标明 Bean 来源，不保存第二份 SET 值。 */
    public java.util.Set<String> getBeanInputColumns() { return beanInputColumns; }
    public void setBeanInputColumns(java.util.Set<String> columns) {
        beanInputColumns = java.util.Collections.unmodifiableSet(new java.util.HashSet<>(columns));
    }

    /** Pojo 构造器绑定的实体类型；按表名操作时为空。 */
    public Class<?> getEntityType() { return entityType; }
    public void setEntityType(Class<?> entityType) { this.entityType = entityType; }



    protected AParaTable(String tableName) {
        DbConvertUtil.validateDbName(tableName,"表名");
        this.tableName = tableName;
    }
    public String getTableName() {
        return tableName;
    }

    /**
     * 按需取得当前数据源下的完整表元数据。普通不依赖元数据的 Wrapper 不会触发数据库查询。
     */
    public final TableInfo getTableInfo() {
        return PojoCache.getTableInfo(tableName);
    }

    public abstract String getSql();
}


