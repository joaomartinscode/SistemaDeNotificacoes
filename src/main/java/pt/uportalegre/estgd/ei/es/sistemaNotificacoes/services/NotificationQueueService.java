package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationQueueRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.DeliveryStatus;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.NotificationQueueItem;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.scheduler.WeightedRoundRobinScheduler;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

@Service
public class NotificationQueueService {

    private static final Logger log = LoggerFactory.getLogger(NotificationQueueService.class);
    private static final int MAX_ITEMS_PER_CYCLE = 25;
    private static final long RETRY_DELAY_SECONDS = 10;
    private static final List<DeliveryStatus> READY_STATUSES = Arrays.asList(
            DeliveryStatus.CREATED,
            DeliveryStatus.RETRYING
    );

    @Autowired
    private NotificationQueueRepository notificationQueueRepository;

    @Autowired
    private WeightedRoundRobinScheduler weightedRoundRobinScheduler;

    @Autowired
    private NotificationService notificationService;

    public NotificationQueueService() {
    }

    public NotificationQueueService(
            NotificationQueueRepository notificationQueueRepository,
            WeightedRoundRobinScheduler weightedRoundRobinScheduler,
            NotificationService notificationService) {
        this.notificationQueueRepository = notificationQueueRepository;
        this.weightedRoundRobinScheduler = weightedRoundRobinScheduler;
        this.notificationService = notificationService;
    }

    public void processQueue() {
        recoverStaleQueueItems();

        for (int i = 0; i < MAX_ITEMS_PER_CYCLE; i++) {
            if (!processNextQueueItem()) {
                break;
            }
        }
    }

    public boolean processNextQueueItem() {
        List<NotificationQueueItem> candidates =
                notificationQueueRepository.findOldestReadyCandidatesByPriority(LocalDateTime.now());

        NotificationQueueItem selected = weightedRoundRobinScheduler.selectNextCandidate(candidates);
        if (selected == null) {
            return false;
        }

        return processQueueItem(selected);
    }

    private boolean processQueueItem(NotificationQueueItem item) {
        int claimed = notificationQueueRepository.claimItem(
                item.getId(),
                READY_STATUSES,
                DeliveryStatus.PROCESSING,
                LocalDateTime.now()
        );
        if (claimed == 0) {
            log.warn("Queue item #{} (priority={}) already claimed by another worker; WRR cursor remains at {}",
                    item.getId(), item.getPriority(), weightedRoundRobinScheduler.getCursor());
            return false;
        }

        Optional<DeliveryStatus> resultStatus = notificationService.deliverNotification(item.getNotificationId());
        if (resultStatus.isEmpty()) {
            log.warn("Queue item #{} references missing notification #{}; removing from queue",
                    item.getId(), item.getNotificationId());
            notificationQueueRepository.delete(item);
            return false;
        }

        weightedRoundRobinScheduler.advanceCursor(item.getPriority());

        if (resultStatus.get() == DeliveryStatus.RETRYING) {
            int retryNumber = item.getRetryCount();
            long delaySeconds = RETRY_DELAY_SECONDS * (1L << Math.min(retryNumber, 10));
            item.setStatus(DeliveryStatus.RETRYING);
            item.setLockedAt(null);
            item.setRetryCount(retryNumber + 1);
            item.setNextAttemptAt(LocalDateTime.now().plusSeconds(delaySeconds));
            notificationQueueRepository.save(item);
            log.info("Notification #{} re-queued for retry #{} after {}s",
                    item.getNotificationId(), item.getRetryCount(), delaySeconds);
        } else {
            notificationQueueRepository.delete(item);
        }
        return true;
    }

    public void recoverStaleQueueItems() {
        LocalDateTime staleThreshold = LocalDateTime.now().minusMinutes(5);
        int recovered = notificationQueueRepository.recoverStaleLocked(
                DeliveryStatus.PROCESSING,
                DeliveryStatus.RETRYING,
                staleThreshold
        );
        if (recovered > 0) {
            log.warn("Recovered {} stale queue item(s) back to RETRYING", recovered);
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        int recovered = notificationQueueRepository.recoverAllLocked(DeliveryStatus.PROCESSING, DeliveryStatus.RETRYING);
        if (recovered > 0) {
            log.info("Startup recovery: reset {} interrupted queue item(s) to RETRYING", recovered);
        }
    }
}
