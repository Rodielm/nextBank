package com.nextbank.transfer.adapter.in.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class OpenApiConfig {

    @Bean
    OpenAPI transferServiceApi() {
        return new OpenAPI().info(new Info().title("nextBank Transfer Service").version("v1")
                .description("Transfer lifecycle. Transfers are accepted asynchronously (202) and executed against "
                        + "the Account Service ledger. Educational project: all money is simulated. "
                        + "Authentication is not implemented yet."));
    }
}
