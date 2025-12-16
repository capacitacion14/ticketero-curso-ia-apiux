package com.example.ticketero.service;

import com.example.ticketero.exception.TicketNotFoundException;
import com.example.ticketero.model.dto.TicketCreateRequest;
import com.example.ticketero.model.dto.TicketResponse;
import com.example.ticketero.model.entity.OutboxMessage;
import com.example.ticketero.model.entity.Ticket;
import com.example.ticketero.model.enums.QueueType;
import com.example.ticketero.model.enums.TicketStatus;
import com.example.ticketero.repository.OutboxMessageRepository;
import com.example.ticketero.repository.TicketRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static com.example.ticketero.testutil.TestDataBuilder.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TicketService - Unit Tests")
class TicketServiceTest {

    @Mock
    private TicketRepository ticketRepository;
    
    @Mock
    private OutboxMessageRepository outboxMessageRepository;
    
    @Mock
    private QueueManagementService queueManagementService;
    
    @Mock
    private NotificationService notificationService;
    
    @Mock
    private MetricsService metricsService;
    
    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();
    
    @InjectMocks
    private TicketService ticketService;

    @Nested
    @DisplayName("Crear Ticket")
    class CrearTicketTests {

        @Test
        @DisplayName("crearTicket_conDatosValidos_debeRetornarResponse")
        void crearTicket_conDatosValidos_debeRetornarResponse() {
            // Given
            TicketCreateRequest request = validTicketRequest();
            Ticket ticketGuardado = ticketWaiting().build();
            
            when(queueManagementService.calcularPosicionEnCola(QueueType.CAJA)).thenReturn(1);
            when(queueManagementService.calcularTiempoEstimado(QueueType.CAJA, 1)).thenReturn(5);
            when(ticketRepository.saveAndFlush(any(Ticket.class))).thenReturn(ticketGuardado);
            
            // When
            TicketResponse response = ticketService.crearTicket(request);
            
            // Then
            assertThat(response).isNotNull();
            assertThat(response.numero()).isNotBlank();
            assertThat(response.queueType()).isEqualTo(QueueType.CAJA);
            assertThat(response.status()).isEqualTo(TicketStatus.WAITING);
            assertThat(response.positionInQueue()).isEqualTo(1);
            assertThat(response.estimatedWaitMinutes()).isEqualTo(5);
            
            verify(ticketRepository).saveAndFlush(any(Ticket.class));
            verify(outboxMessageRepository).save(any(OutboxMessage.class));
            verify(metricsService).incrementTicketsCreated(QueueType.CAJA);
            verify(notificationService).notificarTicketCreado(any(Ticket.class));
        }

        @Test
        @DisplayName("crearTicket_sinTelefono_debeCrearTicketCorrectamente")
        void crearTicket_sinTelefono_debeCrearTicketCorrectamente() {
            // Given
            TicketCreateRequest request = ticketRequestSinTelefono();
            Ticket ticketGuardado = ticketWaiting().telefono(null).build();
            
            when(queueManagementService.calcularPosicionEnCola(QueueType.CAJA)).thenReturn(1);
            when(queueManagementService.calcularTiempoEstimado(QueueType.CAJA, 1)).thenReturn(5);
            when(ticketRepository.saveAndFlush(any(Ticket.class))).thenReturn(ticketGuardado);
            
            // When
            TicketResponse response = ticketService.crearTicket(request);
            
            // Then
            assertThat(response).isNotNull();
            assertThat(response.numero()).isNotBlank();
            
            ArgumentCaptor<Ticket> ticketCaptor = ArgumentCaptor.forClass(Ticket.class);
            verify(ticketRepository).saveAndFlush(ticketCaptor.capture());
            
            Ticket ticketCreado = ticketCaptor.getValue();
            assertThat(ticketCreado.getTelefono()).isNull();
        }

        @Test
        @DisplayName("crearTicket_debeGuardarEnOutboxCorrectamente")
        void crearTicket_debeGuardarEnOutboxCorrectamente() {
            // Given
            TicketCreateRequest request = validTicketRequest();
            Ticket ticketGuardado = ticketWaiting().build();
            
            when(queueManagementService.calcularPosicionEnCola(QueueType.CAJA)).thenReturn(1);
            when(queueManagementService.calcularTiempoEstimado(QueueType.CAJA, 1)).thenReturn(5);
            when(ticketRepository.saveAndFlush(any(Ticket.class))).thenReturn(ticketGuardado);
            
            // When
            ticketService.crearTicket(request);
            
            // Then
            ArgumentCaptor<OutboxMessage> outboxCaptor = ArgumentCaptor.forClass(OutboxMessage.class);
            verify(outboxMessageRepository).save(outboxCaptor.capture());
            
            OutboxMessage outboxMessage = outboxCaptor.getValue();
            assertThat(outboxMessage.getAggregateType()).isEqualTo("TICKET");
            assertThat(outboxMessage.getEventType()).isEqualTo("TICKET_CREATED");
            assertThat(outboxMessage.getRoutingKey()).isEqualTo("caja-queue");
            assertThat(outboxMessage.getStatus()).isEqualTo("PENDING");
            assertThat(outboxMessage.getPayload()).contains("\"ticketId\":");
        }
    }

    @Nested
    @DisplayName("Obtener Ticket")
    class ObtenerTicketTests {

        @Test
        @DisplayName("obtenerTicketPorCodigo_conCodigoExistente_debeRetornarTicket")
        void obtenerTicketPorCodigo_conCodigoExistente_debeRetornarTicket() {
            // Given
            UUID codigo = UUID.randomUUID();
            Ticket ticket = ticketWaiting().codigoReferencia(codigo).build();
            
            when(ticketRepository.findByCodigoReferencia(codigo)).thenReturn(Optional.of(ticket));
            
            // When
            TicketResponse response = ticketService.obtenerTicketPorCodigo(codigo);
            
            // Then
            assertThat(response).isNotNull();
            assertThat(response.codigoReferencia()).isEqualTo(codigo);
            assertThat(response.numero()).isEqualTo("C001");
            
            verify(ticketRepository).findByCodigoReferencia(codigo);
        }

        @Test
        @DisplayName("obtenerTicketPorCodigo_conCodigoInexistente_debeLanzarExcepcion")
        void obtenerTicketPorCodigo_conCodigoInexistente_debeLanzarExcepcion() {
            // Given
            UUID codigo = UUID.randomUUID();
            
            when(ticketRepository.findByCodigoReferencia(codigo)).thenReturn(Optional.empty());
            
            // When & Then
            assertThatThrownBy(() -> ticketService.obtenerTicketPorCodigo(codigo))
                .isInstanceOf(TicketNotFoundException.class);
            
            verify(ticketRepository).findByCodigoReferencia(codigo);
        }

        @Test
        @DisplayName("obtenerTicketsPorCola_conColaValida_debeRetornarLista")
        void obtenerTicketsPorCola_conColaValida_debeRetornarLista() {
            // Given
            QueueType queueType = QueueType.CAJA;
            
            // When
            ticketService.obtenerTicketsPorCola(queueType);
            
            // Then
            verify(ticketRepository).findActiveByQueue(queueType);
        }
    }
}