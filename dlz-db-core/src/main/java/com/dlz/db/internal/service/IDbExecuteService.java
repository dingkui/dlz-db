package com.dlz.db.internal.service;

import com.dlz.db.core.anno.IdType;
import com.dlz.db.internal.inf.IExecutorInsert;
import com.dlz.db.internal.inf.IExecutorUDI;
import com.dlz.db.wrapper.PojoInsert;
import com.dlz.db.wrapper.WrapperBuildUtil;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.internal.bean.IdInfo;

/**
 * 从数据库中取得单条map类型数据：{adEnddate=2015-04-08 13:47:12.0}
 * sql语句，可以带参数如：select AD_ENDDATE FROMJOB_AD t WHERE ad_id=#{ad_id}
 * paraMap ：Map<String,Object> m=new HashMap<String,Object>();m.put("ad_id", "47");
 *
  * @throws Exception
 */
public interface IDbExecuteService extends IDbBaseService{

    /**
     * 插入数据库
     * sql语句，可以带参数如： UPDATE JOB_AD SET AD_text=#{adText} WHERE ad_id IN (${ad_id})
     *
     * @param paraMap ：Map<String,Object> m=new HashMap<String,Object>();m.put("ad_id", "47");
          * @throws Exception
     */
    default Long insertWithAutoKey(IExecutorInsert paraMap) {
        return doDb(paraMap, jdbcSql -> {
            Long key = getSqlExecutor().updateForId(jdbcSql.sql,jdbcSql.paras);
            com.dlz.db.internal.holder.DBHolder.afterGeneratedKey(paraMap,key);
            return key;
        });
    }

    /**
     * 更新或插入数据库
     * sql语句，可以带参数如： UPDATE JOB_AD SET AD_text=#{adText} WHERE ad_id IN (${ad_id})
     *
     * @param paraMap ：Map<String,Object> m=new HashMap<String,Object>();m.put("ad_id", "47");
     * @return 影响行数
     */
    default int execute(IExecutorUDI paraMap) {
        if (paraMap instanceof PojoInsert) {
            PojoInsert p = (PojoInsert) paraMap;
            Object bean = p.getValueBean();
            final Class<?> beanClass = bean.getClass();
            final IdInfo idField = PojoCache.getIdInfo(beanClass);
            final String tableName = PojoCache.getTableName(beanClass);
            if(idField != null){
                WrapperBuildUtil.fillAutoId(tableName, idField, bean);
                if(idField.getType() == IdType.AUTO){
                    final Long newid = doDb(paraMap, jdbcSql -> {
                        Long key = getSqlExecutor().updateForId(jdbcSql.sql,jdbcSql.paras);
                        com.dlz.db.internal.holder.DBHolder.afterGeneratedKey(paraMap,key);
                        return key;
                    });
                    if(newid != null){
                        idField.setId(bean, newid);
                    }
                    return 1;
                }
            }
        }
        return doDb(paraMap, jdbcSql -> {
            int rows = getSqlExecutor().update(jdbcSql.sql,jdbcSql.paras);
            com.dlz.db.internal.holder.DBHolder.afterRows(paraMap,rows);
            return rows;
        });
    }
}
