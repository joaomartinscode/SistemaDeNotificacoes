package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationQueueRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.DeliveryStatus;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.NotificationQueueItem;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.scheduler.WeightedRoundRobinScheduler;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationQueueService;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class NotificationQueueServiceTest {

    @Mock
    private NotificationQueueRepository notificationQueueRepository;

    @Mock
    private NotificationService notificationService;

    private WeightedRoundRobinScheduler weightedRoundRobinScheduler;
    private NotificationQueueService notificationQueueService;

    @BeforeEach
    void setUp() {
        weightedRoundRobinScheduler = new WeightedRoundRobinScheduler(4, 2, 1);
        notificationQueueService = new NotificationQueueService(
                notificationQueueRepository,
                weightedRoundRobinScheduler,
                notificationService
        );
    }

    private NotificationQueueItem createQueueItem(int queueId, int notificationId, Priority priority) {
        NotificationQueueItem item = new NotificationQueueItem(notificationId, priority);
        item.setId(queueId);
        return item;
    }

    private void stubReadyAndClaimed(NotificationQueueItem item) {
        when(notificationQueueRepository.findOldestReadyCandidatesByPriority(any()))
                .thenReturn(List.of(item));
        when(notificationQueueRepository.claimItem(
                eq(item.getId()),
                eq(Arrays.asList(DeliveryStatus.CREATED, DeliveryStatus.RETRYING)),
                eq(DeliveryStatus.PROCESSING),
                any()))
                .thenReturn(1);
    }

    @Test
    void shouldClaimDeliverAndDeleteQueueItemOnSuccess() {
        NotificationQueueItem item = createQueueItem(100, 1, Priority.NORMAL);
        stubReadyAndClaimed(item);
        when(notificationService.deliverNotification(1)).thenReturn(Optional.of(DeliveryStatus.SENT));

        boolean processed = notificationQueueService.processNextQueueItem();

        assertTrue(processed);
        verify(notificationQueueRepository).delete(item);
        verify(notificationQueueRepository, never()).save(any());
        assertEquals(5, weightedRoundRobinScheduler.getCursor());
    }

    @Test
    void shouldRequeueItemWhenDeliveryReturnsRetrying() {
        NotificationQueueItem item = createQueueItem(101, 2, Priority.HIGH);
        stubReadyAndClaimed(item);
        when(notificationService.deliverNotification(2)).thenReturn(Optional.of(DeliveryStatus.RETRYING));

        boolean processed = notificationQueueService.processNextQueueItem();

        assertTrue(processed);
        assertEquals(DeliveryStatus.RETRYING, item.getStatus());
        assertNull(item.getLockedAt());
        assertEquals(1, item.getRetryCount());
        verify(notificationQueueRepository).save(item);
        verify(notificationQueueRepository, never()).delete(any());
        assertEquals(1, weightedRoundRobinScheduler.getCursor());
    }

    @Test
    void shouldApplyExponentialBackoffOnConsecutiveRetries() {
        NotificationQueueItem item = createQueueItem(105, 5, Priority.HIGH);
        stubReadyAndClaimed(item);
        when(notificationService.deliverNotification(5)).thenReturn(Optional.of(DeliveryStatus.RETRYING));

        LocalDateTime beforeFirst = LocalDateTime.now();
        notificationQueueService.processNextQueueItem();
        assertEquals(1, item.getRetryCount());
        assertFalse(item.getNextAttemptAt().isBefore(beforeFirst.plusSeconds(9)));
        assertTrue(item.getNextAttemptAt().isBefore(beforeFirst.plusSeconds(15)));

        LocalDateTime beforeSecond = LocalDateTime.now();
        notificationQueueService.processNextQueueItem();
        assertEquals(2, item.getRetryCount());
        assertFalse(item.getNextAttemptAt().isBefore(beforeSecond.plusSeconds(19)));
        assertTrue(item.getNextAttemptAt().isBefore(beforeSecond.plusSeconds(25)));
    }

    @Test
    void shouldDeleteQueueItemWhenDeliveryFailsPermanently() {
        NotificationQueueItem item = createQueueItem(102, 3, Priority.HIGH);
        stubReadyAndClaimed(item);
        when(notificationService.deliverNotification(3)).thenReturn(Optional.of(DeliveryStatus.FAILED));

        boolean processed = notificationQueueService.processNextQueueItem();

        assertTrue(processed);
        verify(notificationQueueRepository).delete(item);
    }

    @Test
    void shouldSkipQueueItemIfAlreadyClaimedByAnotherWorkerWithoutAdvancingCursor() {
        NotificationQueueItem item = createQueueItem(200, 20, Priority.NORMAL);
        when(notificationQueueRepository.findOldestReadyCandidatesByPriority(any()))
                .thenReturn(List.of(item));
        when(notificationQueueRepository.claimItem(
                eq(200),
                eq(Arrays.asList(DeliveryStatus.CREATED, DeliveryStatus.RETRYING)),
                eq(DeliveryStatus.PROCESSING),
                any()))
                .thenReturn(0);

        boolean processed = notificationQueueService.processNextQueueItem();

        assertFalse(processed);
        assertEquals(0, weightedRoundRobinScheduler.getCursor());
        verify(notificationService, never()).deliverNotification(any());
    }

    @Test
    void shouldRemoveOrphanQueueItemWithoutAdvancingCursor() {
        NotificationQueueItem item = createQueueItem(201, 21, Priority.NORMAL);
        stubReadyAndClaimed(item);
        when(notificationService.deliverNotification(21)).thenReturn(Optional.empty());

        boolean processed = notificationQueueService.processNextQueueItem();

        assertFalse(processed);
        assertEquals(0, weightedRoundRobinScheduler.getCursor());
        verify(notificationQueueRepository).delete(item);
    }

    @Test
    void shouldProcessQueueUsingWeightedRoundRobinOrderAndRequeryEachStep() {
        NotificationQueueItem highItem = createQueueItem(301, 31, Priority.HIGH);
        NotificationQueueItem normalItem = createQueueItem(302, 32, Priority.NORMAL);
        NotificationQueueItem lowItem = createQueueItem(303, 33, Priority.LOW);

        List<NotificationQueueItem> allCandidates = Arrays.asList(highItem, normalItem, lowItem);

        AtomicInteger pollCount = new AtomicInteger(0);
        when(notificationQueueRepository.findOldestReadyCandidatesByPriority(any()))
                .thenAnswer(invocation -> pollCount.getAndIncrement() < 7
                        ? allCandidates
                        : List.of());

        when(notificationQueueRepository.claimItem(any(), anyList(), eq(DeliveryStatus.PROCESSING), any())).thenReturn(1);
        when(notificationService.deliverNotification(31)).thenReturn(Optional.of(DeliveryStatus.SENT));
        when(notificationService.deliverNotification(32)).thenReturn(Optional.of(DeliveryStatus.SENT));
        when(notificationService.deliverNotification(33)).thenReturn(Optional.of(DeliveryStatus.SENT));

        notificationQueueService.processQueue();

        InOrder inOrder = inOrder(notificationService);
        inOrder.verify(notificationService, times(4)).deliverNotification(31);
        inOrder.verify(notificationService, times(2)).deliverNotification(32);
        inOrder.verify(notificationService, times(1)).deliverNotification(33);
        assertEquals(0, weightedRoundRobinScheduler.getCursor());
    }

    @Test
    void shouldRecoverLockedQueueItemsOnStartup() {
        notificationQueueService.onStartup();

        verify(notificationQueueRepository).recoverAllLocked(DeliveryStatus.PROCESSING, DeliveryStatus.RETRYING);
    }

    @Test
    void shouldRecoverStaleLockedQueueItemsDuringRuntime() {
        notificationQueueService.recoverStaleQueueItems();

        verify(notificationQueueRepository).recoverStaleLocked(
                eq(DeliveryStatus.PROCESSING),
                eq(DeliveryStatus.RETRYING),
                any(LocalDateTime.class)
        );
    }
}
