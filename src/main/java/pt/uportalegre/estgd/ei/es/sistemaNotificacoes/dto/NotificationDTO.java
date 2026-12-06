package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.*;

import java.time.LocalDateTime;
import java.util.*;

public record NotificationDTO(
        Integer id,
        String sourceApplication,
        String subject,
        @NotBlank(message = "Content is required.")
        String content,
        @NotNull(message = "Channel type is required.")
        ChannelType channelType,
        DeliveryStatus status,
        Priority priority,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime sentAt,
        String failureReason,
        @NotEmpty(message = "Notification must have at least one recipient.")
        List<@Valid RecipientDTO> recipients,
        Map<String, Object> payload,
        Integer attempts,
        Integer maxAttempts,
        List<NotificationAttemptDTO> attemptsHistory
) {
    public NotificationDTO {
        sourceApplication = (sourceApplication != null && !sourceApplication.isBlank())
                ? sourceApplication.trim()
                : "SERVER_UI";
        priority = priority != null ? priority : Priority.NORMAL;
        recipients = recipients != null ? recipients : new ArrayList<>();
        if (payload == null) {
            payload = new HashMap<>();
            if (subject != null) {
                payload.put("subject", subject);
            }
        }
        attemptsHistory = attemptsHistory != null ? attemptsHistory : new ArrayList<>();
    }

    public NotificationDTO(String subject, String content, ChannelType channelType, Priority priority, List<RecipientDTO> recipients) {
        this(null, "SERVER_UI", subject, content, channelType, null, priority, null, null, null, null, recipients, null, 0, 3, null);
    }

    public NotificationDTO withSourceApplication(String app) {
        return new NotificationDTO(
                this.id,
                app,
                this.subject,
                this.content,
                this.channelType,
                this.status,
                this.priority,
                this.createdAt,
                this.updatedAt,
                this.sentAt,
                this.failureReason,
                this.recipients,
                this.payload,
                this.attempts,
                this.maxAttempts,
                this.attemptsHistory
        );
    }

    public static NotificationDTO fromEntity(Notification notification) {
        if (notification == null) {
            return null;
        }

        List<RecipientDTO> recipientDTOs = new ArrayList<>();
        if (notification.getRecipients() != null) {
            recipientDTOs.addAll(notification.getRecipients());
        }

        List<NotificationAttemptDTO> attemptsDTOs = new ArrayList<>();
        if (notification.getAttemptsHistory() != null) {
            for (NotificationAttempt attempt : notification.getAttemptsHistory()) {
                attemptsDTOs.add(NotificationAttemptDTO.fromEntity(attempt));
            }
        }

        return new NotificationDTO(
                notification.getId(),
                notification.getSourceApplication(),
                notification.getSubject(),
                notification.getContent(),
                notification.getChannelType(),
                notification.getStatus(),
                notification.getPriority(),
                notification.getCreatedAt(),
                notification.getUpdatedAt(),
                notification.getSentAt(),
                notification.getFailureReason(),
                recipientDTOs,
                notification.getPayload(),
                notification.getAttempts(),
                notification.getMaxAttempts(),
                attemptsDTOs
        );
    }

    public Notification toEntity() {
        Notification entity = new Notification(this.subject, this.content, this.channelType, this.recipients);
        entity.setSourceApplication(this.sourceApplication);
        if (this.id != null) {
            entity.setId(this.id);
        }
        if (this.status != null) {
            entity.setStatus(this.status);
        }
        if (this.priority != null) {
            entity.setPriority(this.priority);
        }
        if (this.payload != null) {
            entity.getPayload().putAll(this.payload);
        }
        return entity;
    }
}
