package pt.uportalegre.estgd.ei.es.clientapp.dto;

import java.time.LocalDateTime;
import java.util.Map;

public record WebhookMessageDTO(
        Integer notificationId,
        String sourceApplication,
        String channelType,
        String priority,
        String subject,
        String content,
        String createdAt,
        String deliveredAt,
        LocalDateTime receivedAt,
        Map<String, Object> metadata
) {
}
