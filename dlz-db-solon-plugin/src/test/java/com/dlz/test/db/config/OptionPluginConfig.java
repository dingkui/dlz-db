package com.dlz.test.db.config;

import com.dlz.db.plugin.*;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;

@Configuration
public class OptionPluginConfig {
    @Bean(name="firstTenant",index=1)
    public TenantPlugin firstTenant() {
        return TenantPlugin.of(context->"framework_option_case".equals(context.getTableName())
                ? new TenantPlugin.Rule("tenant_id",7) : null);
    }
    @Bean(name="laterTenant",index=2)
    public TenantPlugin laterTenant() {
        return TenantPlugin.of(context->"framework_option_case".equals(context.getTableName())
                ? new TenantPlugin.Rule("tenant_id",8) : null);
    }
    @Bean
    public AuditFieldPlugin auditFields() {
        return AuditFieldPlugin.of(context->"framework_option_case".equals(context.getTableName())
                ? AuditFieldPlugin.Rule.fields(null,null,"updated_by",null,11,null) : null);
    }
}
