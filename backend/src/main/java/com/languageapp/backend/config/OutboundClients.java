package com.languageapp.backend.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.web.client.RestOperations;
import org.springframework.web.client.RestTemplate;

/** Named outbound policies: translation owns its bounded request workers; OAuth keeps provider error semantics. */
@Configuration(proxyBeanMethods = false)
public class OutboundClients {
    @Bean(destroyMethod = "close")
    public HttpClient translationHttpClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).build();
    }

    @Bean
    public RestOperations oauthUserInfoClient() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(5));
        factory.setReadTimeout(Duration.ofSeconds(10));
        var client = new RestTemplate(factory);
        client.setErrorHandler(new OAuth2ErrorResponseErrorHandler());
        return client;
    }
}
