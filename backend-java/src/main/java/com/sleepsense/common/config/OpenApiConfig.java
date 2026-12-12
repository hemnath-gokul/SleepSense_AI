package com.sleepsense.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    public static final String BEARER_AUTH = "bearerAuth";

    @Bean
    OpenAPI sleepSenseOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("SleepSense API")
                        .version("0.1.0")
                        .description("""
                                Clinical EEG sleep staging backend.

                                Legacy routes (`/user`, `/files`, `/upload`, `/health`) are preserved
                                for frontend parity and remain unauthenticated. The `/api/v1` routes
                                require a bearer token obtained from `POST /api/v1/auth/token`.
                                """)
                        .license(new License().name("Proprietary")))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("HS256 token issued by POST /api/v1/auth/token")));
    }
}
