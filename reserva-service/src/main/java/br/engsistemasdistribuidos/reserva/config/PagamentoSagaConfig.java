package br.engsistemasdistribuidos.reserva.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;

import br.engsistemasdistribuidos.reserva.repository.OutboxEventRepository;
import br.engsistemasdistribuidos.reserva.repository.ReservaRepository;
import br.engsistemasdistribuidos.reserva.repository.ChavePagamentoRepository;
import br.engsistemasdistribuidos.reserva.service.PagamentoGateway;
import br.engsistemasdistribuidos.reserva.service.impl.PagamentoSagaService;

@Configuration
public class PagamentoSagaConfig {

    @Bean
    @ConditionalOnBean(PagamentoGateway.class)
    public PagamentoSagaService pagamentoSagaService(ReservaRepository reservaRepository,
                                                     OutboxEventRepository outboxRepository,
                                                     TransactionTemplate transactionTemplate,
                                                     ObjectMapper objectMapper,
                                                     PagamentoGateway pagamentoGateway,
                                                     ChavePagamentoRepository chavePagamentoRepository) {
        return new PagamentoSagaService(
            reservaRepository,
            outboxRepository,
            transactionTemplate,
            objectMapper,
            pagamentoGateway,
            chavePagamentoRepository);
    }
}
