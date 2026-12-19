package com.sleepsense.analysis.ml;

import com.sleepsense.common.config.MlProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class MlClientConfig {

    @Bean
    RestClient mlRestClient(RestClient.Builder builder, MlProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeoutMs());
        factory.setReadTimeout(properties.readTimeoutMs());

        RestClient.Builder configured = builder
                .baseUrl(properties.baseUrl())
                .requestFactory(factory)
                .defaultStatusHandler(HttpStatusCode::is5xxServerError,
                        (request, response) -> {
                            throw new MlServerException(
                                    response.getStatusCode().value(), "ML service error");
                        })
                .defaultStatusHandler(HttpStatusCode::is4xxClientError,
                        (request, response) -> {
                            throw new MlRequestException(
                                    response.getStatusCode().value(), "ML request rejected");
                        });
        if (properties.internalToken() != null && !properties.internalToken().isBlank()) {
            configured.defaultHeader("X-Internal-Token", properties.internalToken());
        }
        return configured.build();
    }
}
