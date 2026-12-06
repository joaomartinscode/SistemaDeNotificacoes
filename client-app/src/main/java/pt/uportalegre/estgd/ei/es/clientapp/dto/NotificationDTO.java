package pt.uportalegre.estgd.ei.es.clientapp.dto;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public record NotificationDTO(
        Integer id,
        String sourceApplication,
        String subject,
        String content,
        String channelType,
        String status,
        String priority,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime sentAt,
        String failureReason,
        List<RecipientDTO> recipients,
        Map<String, Object> payload,
        Integer attempts,
        Integer maxAttempts,
        List<NotificationAttemptDTO> attemptsHistory
) {
    public static NotificationDTO createRequest(
            String subject,
            String content,
            String channelType,
            String priority,
            List<RecipientDTO> recipients) {
        return new NotificationDTO(
                null,
                null,
                subject,
                content,
                channelType,
                null,
                priority,
                null,
                null,
                null,
                null,
                recipients,
                null,
                null,
                null,
                null
        );
    }
}
