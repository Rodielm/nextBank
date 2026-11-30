package com.nextbank.account.adapter.in.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    @Bean
    OpenAPI accountServiceApi() {
        return new OpenAPI().info(new Info().title("nextBank Account Service")
                .version("v1")
                .description("Accounts and the authoritative double-entry ledger. Educational project: all money "
                        + "is simulated. Authentication is not implemented yet."));
    }
}
