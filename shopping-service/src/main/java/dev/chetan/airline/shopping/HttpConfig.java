package dev.chetan.airline.shopping;

import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;

@Configuration
class HttpConfig {

    /** Plain HTTP/1.1: without this the JDK client tries to upgrade every connection to HTTP/2. */
    @Bean
    ClientHttpRequestFactoryBuilder<?> httpClient() {
        return ClientHttpRequestFactoryBuilder.jdk()
                .withHttpClientCustomizer(c -> c.version(HttpClient.Version.HTTP_1_1));
    }
}
