package com.dlz.test.config;

import com.dlz.db.plugin.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;

@Configuration
public class OptionPluginConfig {
    @Bean @Order(1)
    public TenantPlugin firstTenant() {
        return TenantPlugin.of(context->"framework_option_case".equals(context.getTableName())
                ? new TenantPlugin.Rule("tenant_id",7) : null);
    }
    @Bean @Order(2)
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
