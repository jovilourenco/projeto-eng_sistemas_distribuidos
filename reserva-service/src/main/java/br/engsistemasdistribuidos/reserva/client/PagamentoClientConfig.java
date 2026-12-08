package br.engsistemasdistribuidos.reserva.client;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class PagamentoClientConfig {

    @Bean
    RestClient pagamentoRestClient(
            RestClient.Builder builder,
            @Value("${pagamento.client.base-url}") String baseUrl,
            @Value("${pagamento.client.connect-timeout:500ms}") Duration connectTimeout,
            @Value("${pagamento.client.read-timeout:5s}") Duration readTimeout) {

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);

        return builder
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }
}