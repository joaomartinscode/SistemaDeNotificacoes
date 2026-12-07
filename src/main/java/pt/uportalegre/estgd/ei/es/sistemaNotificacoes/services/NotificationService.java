package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationQueueRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.DeliveryChannel;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.DeliveryFailure;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.factory.DeliveryChannelFactory;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.*;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.ClientIdentityProvider;

import java.time.LocalDateTime;
import java.util.*;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationQueueRepository notificationQueueRepository;

    @Autowired
    private DeliveryChannelFactory deliveryChannelFactory;

    @Autowired(required = false)
    private ClientIdentityProvider clientIdentityProvider;

    @Transactional
    public NotificationDTO processApiNotification(NotificationDTO dto) {
        if (dto == null) {
            throw new IllegalArgumentException("Notification request cannot be null.");
        }
        String authenticatedApp = requireAuthorizedApp("notifications:create");
        return processNotification(dto.withSourceApplication(authenticatedApp));
    }

    @Transactional(readOnly = true)
    public NotificationDTO findByIdForApi(Integer id) {
        requireAuthorizedApp("notifications:read");
        return findById(id);
    }

    @Transactional(readOnly = true)
    public List<NotificationDTO> listForApi(String application, boolean onlyMine) {
        String authenticatedApp = requireAuthorizedApp("notifications:read");
        if (application != null && !application.isBlank()) {
            return findBySourceApplication(application.trim());
        }
        if (onlyMine) {
            return findBySourceApplication(authenticatedApp);
        }
        return findAll();
    }

    private String requireAuthorizedApp(String permission) {
        if (clientIdentityProvider == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        Optional<String> appOptional = clientIdentityProvider.getCurrentApplicationName();
        if (appOptional.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        String appName = appOptional.get();
        if (!clientIdentityProvider.hasPermission(permission)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Application '" + appName + "' is not authorized to perform this operation."
            );
        }
        return appName;
    }

    @Transactional
    public NotificationDTO processNotification(NotificationDTO dto) {
        if (dto == null) {
            throw new IllegalArgumentException("Notification request cannot be null.");
        }
        if (dto.channelType() == null) {
            throw new IllegalArgumentException("Channel type is required.");
        }

        Notification notification = dto.toEntity();
        DeliveryChannel channel = deliveryChannelFactory.getDeliveryChannel(notification.getChannelType());
        channel.validate(notification);
        notification.setStatus(DeliveryStatus.CREATED);

        Notification saved = notificationRepository.save(notification);
        NotificationQueueItem queueItem = new NotificationQueueItem(saved.getId(), saved.getPriority());
        notificationQueueRepository.save(queueItem);

        log.info("Notification #{} saved and enqueued (app={}, channel={}, priority={})",
                saved.getId(), saved.getSourceApplication(), saved.getChannelType(), saved.getPriority());
        return NotificationDTO.fromEntity(saved);
    }

    public Optional<DeliveryStatus> deliverNotification(Integer notificationId) {
        Optional<Notification> optNotification = notificationRepository.findByIdWithAttempts(notificationId);
        if (optNotification.isEmpty()) {
            return Optional.empty();
        }

        Notification notification = optNotification.get();
        submitNotification(notification);
        notification.setUpdatedAt(LocalDateTime.now());
        notificationRepository.save(notification);
        return Optional.of(notification.getStatus());
    }

    private void submitNotification(Notification notification) {
        int currentAttempt = notification.getAttempts() + 1;
        notification.setAttempts(currentAttempt);

        DeliveryStatus status;
        String errorMessage = null;

        try {
            DeliveryChannel channel = deliveryChannelFactory.getDeliveryChannel(notification.getChannelType());
            channel.send(notification);

            notification.setStatus(DeliveryStatus.SENT);
            notification.setSentAt(LocalDateTime.now());
            notification.setFailureReason(null);
            status = DeliveryStatus.SENT;
            log.info("Notification #{} sent successfully on attempt {}", notification.getId(), currentAttempt);
        } catch (Exception e) {
            status = DeliveryStatus.FAILED;
            errorMessage = e.getMessage();

            notification.setSentAt(null);
            notification.setFailureReason(errorMessage);

            if (currentAttempt < notification.getMaxAttempts()) {
                notification.setStatus(DeliveryStatus.RETRYING);
                log.warn("Notification #{} failed on attempt {}/{}. Marked as RETRYING. Reason: {}",
                        notification.getId(), currentAttempt, notification.getMaxAttempts(), errorMessage);
            } else {
                notification.setStatus(DeliveryStatus.FAILED);
                log.error("Notification #{} failed permanently after {} attempts. Reason: {}",
                        notification.getId(), currentAttempt, errorMessage);
            }
        }

        NotificationAttempt attempt = new NotificationAttempt(notification, currentAttempt, status, errorMessage);
        notification.getAttemptsHistory().add(attempt);
    }

    @Transactional
    public void checkDeliveryStatus() {
        LocalDateTime window = LocalDateTime.now().minusMinutes(15);
        List<Notification> sentNotifications = notificationRepository.findSentNotificationsSince(DeliveryStatus.SENT, window);

        for (DeliveryChannel channel : deliveryChannelFactory.getDeliveryChannels()) {
            List<String> messageIds = new ArrayList<>();
            for (Notification notification : sentNotifications) {
                if (channel.supports(notification.getChannelType())) {
                    if (notification.getPayload() != null && notification.getPayload().get("messageId") != null) {
                        messageIds.add(notification.getPayload().get("messageId").toString());
                    }
                }
            }

            if (!messageIds.isEmpty()) {
                Map<String, DeliveryFailure> failuresByTrackingId = channel.checkDeliveryStatus(messageIds);
                if (failuresByTrackingId != null) {
                    for (Map.Entry<String, DeliveryFailure> entry : failuresByTrackingId.entrySet()) {
                        DeliveryFailure failure = entry.getValue();
                        if (failure != null) {
                            handleDeliveryFailure(entry.getKey(), failure.reason(), failure.failedRecipients());
                        }
                    }
                }
            }
        }
    }

    private void handleDeliveryFailure(String trackingId, String reason, List<String> failedRecipients) {
        Optional<Notification> optNotification = notificationRepository.findByMessageId(trackingId);

        if (optNotification.isPresent()) {
            Notification notification = optNotification.get();

            String finalReason = (reason != null && !reason.isBlank()) ? reason : "Delivery failure";
            if (failedRecipients != null && !failedRecipients.isEmpty()) {
                notification.getPayload().put("failedRecipients", new ArrayList<>(failedRecipients));
                finalReason = finalReason + " (Failed recipients: " + String.join(", ", failedRecipients) + ")";
            }

            int attemptNumber = Math.max(1, notification.getAttempts());
            notification.setStatus(DeliveryStatus.FAILED);
            notification.setFailureReason(finalReason);
            notification.setUpdatedAt(LocalDateTime.now());

            NotificationAttempt attempt = new NotificationAttempt(
                    notification,
                    attemptNumber,
                    DeliveryStatus.FAILED,
                    finalReason
            );
            notification.getAttemptsHistory().add(attempt);

            notificationRepository.save(notification);
            log.warn("Notification #{} marked as FAILED during delivery status check (trackingId={}, failedRecipients={})",
                    notification.getId(), trackingId, failedRecipients);
        }
    }

    @Transactional(readOnly = true)
    public List<NotificationDTO> findAll() {
        return toDTOList(notificationRepository.findAllOrderedByCreatedAtDesc());
    }

    @Transactional(readOnly = true)
    public List<NotificationDTO> findBySourceApplication(String sourceApplication) {
        return toDTOList(notificationRepository.findBySourceApplicationOrderedByCreatedAtDesc(sourceApplication));
    }

    @Transactional(readOnly = true)
    public NotificationDTO findById(Integer id) {
        Notification notification = notificationRepository.findByIdWithAttempts(id)
                .orElseThrow(() -> new NoSuchElementException("Notification not found with ID: " + id));
        return NotificationDTO.fromEntity(notification);
    }

    private List<NotificationDTO> toDTOList(List<Notification> notifications) {
        List<NotificationDTO> dtos = new ArrayList<>();
        for (Notification notification : notifications) {
            dtos.add(NotificationDTO.fromEntity(notification));
        }
        return dtos;
    }
}
