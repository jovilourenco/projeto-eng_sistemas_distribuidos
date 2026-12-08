package br.engsistemasdistribuidos.reserva.service.unit;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import br.engsistemasdistribuidos.reserva.scheduler.ExpiracaoReservaScheduler;
import br.engsistemasdistribuidos.reserva.service.ReservaService;

@ExtendWith(MockitoExtension.class)
class ExpiracaoReservaSchedulerTests {

    @Mock
    private ReservaService reservaService;

    @InjectMocks
    private ExpiracaoReservaScheduler scheduler;

    @Test
    void expirarVencidas_pedeAoServicoQueExpireAsComprasVencidas() {
        when(reservaService.expirarReservasVencidas()).thenReturn(3);

        scheduler.expirarVencidas();

        verify(reservaService).expirarReservasVencidas();
    }

    @Test
    void expirarVencidas_semNadaParaExpirar_naoFalha() {
        when(reservaService.expirarReservasVencidas()).thenReturn(0);

        scheduler.expirarVencidas();

        verify(reservaService).expirarReservasVencidas();
    }
}
