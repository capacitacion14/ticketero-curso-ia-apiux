package com.example.ticketero.service;

import com.example.ticketero.exception.NoAdvisorAvailableException;
import com.example.ticketero.model.entity.Advisor;
import com.example.ticketero.model.entity.QueueConfig;
import com.example.ticketero.model.entity.Ticket;
import com.example.ticketero.model.entity.TicketEvent;
import com.example.ticketero.model.enums.AdvisorStatus;
import com.example.ticketero.model.enums.EventType;
import com.example.ticketero.model.enums.QueueType;
import com.example.ticketero.model.enums.TicketStatus;
import com.example.ticketero.repository.AdvisorRepository;
import com.example.ticketero.repository.QueueConfigRepository;
import com.example.ticketero.repository.TicketEventRepository;
import com.example.ticketero.repository.TicketRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static com.example.ticketero.testutil.TestDataBuilder.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("TicketProcessingService - Unit Tests")
class TicketProcessingServiceTest {

    @Mock
    private TicketRepository ticketRepository;
    
    @Mock
    private AdvisorRepository advisorRepository;
    
    @Mock
    private TicketEventRepository ticketEventRepository;
    
    @Mock
    private QueueConfigRepository queueConfigRepository;
    
    @Mock
    private NotificationService notificationService;
    
    @InjectMocks
    private TicketProcessingService ticketProcessingService;

    @Nested
    @DisplayName("Procesar Ticket Completo")
    class ProcesarTicketCompletoTests {

        @Test
        @DisplayName("procesarTicketCompleto_conTicketValidoYAdvisorDisponible_debeCompletarProceso")
        void procesarTicketCompleto_conTicketValidoYAdvisorDisponible_debeCompletarProceso() throws InterruptedException {
            // Given
            Long ticketId = 1L;
            QueueType queueType = QueueType.CAJA;
            
            Ticket ticket = ticketWaiting().id(ticketId).build();
            Advisor advisor = advisorAvailable().build();
            QueueConfig config = queueConfigCaja().build();
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
            when(advisorRepository.findAvailableForQueueWithLock("CAJA")).thenReturn(List.of(advisor));
            when(queueConfigRepository.findByQueueType(queueType)).thenReturn(Optional.of(config));
            when(ticketRepository.findByQueueAndStatus(queueType, TicketStatus.WAITING))
                .thenReturn(Collections.emptyList());
            
            // When
            boolean result = ticketProcessingService.procesarTicketCompleto(ticketId, queueType);
            
            // Then
            assertThat(result).isTrue();
            
            // Verificar que el ticket fue procesado correctamente
            assertThat(ticket.getStatus()).isEqualTo(TicketStatus.COMPLETED);
            assertThat(ticket.getAssignedAdvisor()).isEqualTo(advisor);
            assertThat(ticket.getCalledAt()).isNotNull();
            assertThat(ticket.getStartedAt()).isNotNull();
            assertThat(ticket.getCompletedAt()).isNotNull();
            
            // Verificar que el advisor fue liberado
            assertThat(advisor.getStatus()).isEqualTo(AdvisorStatus.AVAILABLE);
            assertThat(advisor.getTotalTicketsServed()).isEqualTo(11);
            
            verify(ticketRepository, times(2)).save(ticket);
            verify(advisorRepository).save(advisor);
            verify(ticketEventRepository, times(3)).save(any(TicketEvent.class));
        }

        @Test
        @DisplayName("procesarTicketCompleto_conTicketYaProcesado_debeRetornarFalse")
        void procesarTicketCompleto_conTicketYaProcesado_debeRetornarFalse() throws InterruptedException {
            // Given
            Long ticketId = 1L;
            QueueType queueType = QueueType.CAJA;
            
            Ticket ticket = ticketCompleted().id(ticketId).build();
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
            
            // When
            boolean result = ticketProcessingService.procesarTicketCompleto(ticketId, queueType);
            
            // Then
            assertThat(result).isFalse();
            
            // Verificar que no se hicieron cambios
            verify(advisorRepository, never()).findAvailableForQueueWithLock(any());
            verify(ticketRepository, never()).save(any());
            verify(advisorRepository, never()).save(any());
        }

        @Test
        @DisplayName("procesarTicketCompleto_sinAdvisorDisponible_debeLanzarExcepcion")
        void procesarTicketCompleto_sinAdvisorDisponible_debeLanzarExcepcion() {
            // Given
            Long ticketId = 1L;
            QueueType queueType = QueueType.CAJA;
            
            Ticket ticket = ticketWaiting().id(ticketId).build();
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
            when(advisorRepository.findAvailableForQueueWithLock("CAJA")).thenReturn(Collections.emptyList());
            
            // When & Then
            assertThatThrownBy(() -> ticketProcessingService.procesarTicketCompleto(ticketId, queueType))
                .isInstanceOf(NoAdvisorAvailableException.class)
                .hasMessageContaining("No hay asesores disponibles para CAJA");
            
            verify(ticketRepository, never()).save(any());
            verify(advisorRepository, never()).save(any());
        }

        @Test
        @DisplayName("procesarTicketCompleto_conTicketInexistente_debeLanzarExcepcion")
        void procesarTicketCompleto_conTicketInexistente_debeLanzarExcepcion() {
            // Given
            Long ticketId = 999L;
            QueueType queueType = QueueType.CAJA;
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.empty());
            
            // When & Then
            assertThatThrownBy(() -> ticketProcessingService.procesarTicketCompleto(ticketId, queueType))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Ticket not found: 999");
        }

        @Test
        @DisplayName("procesarTicketCompleto_debeRegistrarEventosDeAuditoria")
        void procesarTicketCompleto_debeRegistrarEventosDeAuditoria() throws InterruptedException {
            // Given
            Long ticketId = 1L;
            QueueType queueType = QueueType.CAJA;
            
            Ticket ticket = ticketWaiting().id(ticketId).build();
            Advisor advisor = advisorAvailable().build();
            QueueConfig config = queueConfigCaja().build();
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
            when(advisorRepository.findAvailableForQueueWithLock("CAJA")).thenReturn(List.of(advisor));
            when(queueConfigRepository.findByQueueType(queueType)).thenReturn(Optional.of(config));
            when(ticketRepository.findByQueueAndStatus(queueType, TicketStatus.WAITING))
                .thenReturn(Collections.emptyList());
            
            // When
            ticketProcessingService.procesarTicketCompleto(ticketId, queueType);
            
            // Then
            ArgumentCaptor<TicketEvent> eventCaptor = ArgumentCaptor.forClass(TicketEvent.class);
            verify(ticketEventRepository, times(3)).save(eventCaptor.capture());
            
            List<TicketEvent> events = eventCaptor.getAllValues();
            assertThat(events).hasSize(3);
            assertThat(events.get(0).getEventType()).isEqualTo(EventType.CALLED);
            assertThat(events.get(1).getEventType()).isEqualTo(EventType.STARTED);
            assertThat(events.get(2).getEventType()).isEqualTo(EventType.COMPLETED);
        }

        @Test
        @DisplayName("procesarTicketCompleto_debeActualizarPosicionesEnCola")
        void procesarTicketCompleto_debeActualizarPosicionesEnCola() throws InterruptedException {
            // Given
            Long ticketId = 1L;
            QueueType queueType = QueueType.CAJA;
            
            Ticket ticket = ticketWaiting().id(ticketId).build();
            Advisor advisor = advisorAvailable().build();
            QueueConfig config = queueConfigCaja().build();
            
            Ticket ticketEnEspera1 = ticketWaiting().id(2L).numero("C002").positionInQueue(2).build();
            Ticket ticketEnEspera2 = ticketWaiting().id(3L).numero("C003").positionInQueue(3).build();
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
            when(advisorRepository.findAvailableForQueueWithLock("CAJA")).thenReturn(List.of(advisor));
            when(queueConfigRepository.findByQueueType(queueType)).thenReturn(Optional.of(config));
            when(ticketRepository.findByQueueAndStatus(queueType, TicketStatus.WAITING))
                .thenReturn(List.of(ticketEnEspera1, ticketEnEspera2));
            
            // When
            ticketProcessingService.procesarTicketCompleto(ticketId, queueType);
            
            // Then
            assertThat(ticketEnEspera1.getPositionInQueue()).isEqualTo(1);
            assertThat(ticketEnEspera2.getPositionInQueue()).isEqualTo(2);
            
            verify(ticketRepository, atLeast(2)).save(any(Ticket.class));
        }

        @Test
        @DisplayName("procesarTicketCompleto_debeActualizarTiempoPromedioAsesor")
        void procesarTicketCompleto_debeActualizarTiempoPromedioAsesor() throws InterruptedException {
            // Given
            Long ticketId = 1L;
            QueueType queueType = QueueType.CAJA;
            
            Ticket ticket = ticketWaiting().id(ticketId).build();
            Advisor advisor = advisorAvailable().totalTicketsServed(10).avgServiceTimeMinutes(5).build();
            QueueConfig config = queueConfigCaja().avgServiceTimeMinutes(3).build();
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
            when(advisorRepository.findAvailableForQueueWithLock("CAJA")).thenReturn(List.of(advisor));
            when(queueConfigRepository.findByQueueType(queueType)).thenReturn(Optional.of(config));
            when(ticketRepository.findByQueueAndStatus(queueType, TicketStatus.WAITING))
                .thenReturn(Collections.emptyList());
            
            // When
            ticketProcessingService.procesarTicketCompleto(ticketId, queueType);
            
            // Then
            assertThat(advisor.getTotalTicketsServed()).isEqualTo(11);
            assertThat(advisor.getAvgServiceTimeMinutes()).isGreaterThan(0);
            
            verify(advisorRepository).save(advisor);
        }

        @Test
        @DisplayName("procesarTicketCompleto_conErrorEnNotificacion_debeCompletarProceso")
        void procesarTicketCompleto_conErrorEnNotificacion_debeCompletarProceso() throws InterruptedException {
            // Given
            Long ticketId = 1L;
            QueueType queueType = QueueType.CAJA;
            
            Ticket ticket = ticketWaiting().id(ticketId).build();
            Advisor advisor = advisorAvailable().build();
            QueueConfig config = queueConfigCaja().build();
            
            when(ticketRepository.findById(ticketId)).thenReturn(Optional.of(ticket));
            when(advisorRepository.findAvailableForQueueWithLock("CAJA")).thenReturn(List.of(advisor));
            when(queueConfigRepository.findByQueueType(queueType)).thenReturn(Optional.of(config));
            when(ticketRepository.findByQueueAndStatus(queueType, TicketStatus.WAITING))
                .thenReturn(Collections.emptyList());
            
            // Simular error en notificación
            doThrow(new RuntimeException("Error de notificación"))
                .when(notificationService).notificarTurnoActivo(any(), any());
            
            // When
            boolean result = ticketProcessingService.procesarTicketCompleto(ticketId, queueType);
            
            // Then
            assertThat(result).isTrue();
            assertThat(ticket.getStatus()).isEqualTo(TicketStatus.COMPLETED);
            
            // Verificar que el proceso continuó a pesar del error
            verify(ticketRepository, times(2)).save(ticket);
            verify(advisorRepository).save(advisor);
        }
    }
}