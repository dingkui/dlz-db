package com.dlz.db.solon;

import com.dlz.db.core.DlzDbProperties;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.interceptor.DbPlugin;
import com.dlz.db.plugin.DbOptionPlugin;
import lombok.extern.slf4j.Slf4j;
import org.noear.solon.Solon;
import org.noear.solon.core.AppContext;
import org.noear.solon.core.Plugin;
import javax.sql.DataSource;

/** Solon 容器完成 Bean 装配后注册默认 Option，并初始化数据库适配器。 */
@Slf4j
public class DlzDbSolonPlugin implements Plugin {
    @Override public void start(AppContext context) {
        final DlzDbProperties properties=Solon.cfg().getProp("dlz.db").toBean(DlzDbProperties.class);
        // Solon 3 的集合注入阶段为 -95；在其后、常规业务初始化前消费插件 Bean。
        context.lifecycle(-94, () -> {
            DataSource dataSource=context.getBean(DataSource.class);
            if (dataSource==null) return;
            try {
                context.getBeansOfType(DbOptionPlugin.class).forEach(DbPlugin::register);
                context.wrapAndPut(DataSource.class,new DynamicDataSource(dataSource));
                DBHolder.init(properties,()->context.getBean(DataSource.class),
                        SolonSqlExecutorAdapter::new,SolonTxExecutorAdapter::new);
            } catch (RuntimeException failure) {
                log.error("DLZ-DB 初始化失败",failure);
                throw failure;
            }
        });
    }
}
