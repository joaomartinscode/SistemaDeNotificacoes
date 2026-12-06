package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto;

import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.DeliveryStatus;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;

import java.time.LocalDateTime;

public record NotificationStatusDTO(
        Integer id,
        String sourceApplication,
        ChannelType channelType,
        Priority priority,
        DeliveryStatus status,
        Integer attempts,
        Integer maxAttempts,
        LocalDateTime createdAt,
        LocalDateTime updatedAt,
        LocalDateTime sentAt,
        String failureReason
) {
    public static NotificationStatusDTO fromNotificationDTO(NotificationDTO dto) {
        if (dto == null) {
            return null;
        }
        return new NotificationStatusDTO(
                dto.id(),
                dto.sourceApplication(),
                dto.channelType(),
                dto.priority(),
                dto.status(),
                dto.attempts(),
                dto.maxAttempts(),
                dto.createdAt(),
                dto.updatedAt(),
                dto.sentAt(),
                dto.failureReason()
        );
    }
}
