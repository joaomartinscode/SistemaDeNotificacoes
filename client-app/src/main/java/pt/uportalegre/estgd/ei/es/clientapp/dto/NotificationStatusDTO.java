package pt.uportalegre.estgd.ei.es.clientapp.dto;

import java.time.LocalDateTime;

public record NotificationStatusDTO(
        Integer id,
        String sourceApplication,
        String channelType,
        String priority,
        String status,
        Integer attempts,
        Integer maxAttempts,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime sentAt,
        String failureReason
) {
}
