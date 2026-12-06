package pt.uportalegre.estgd.ei.es.clientapp.dto;

import java.time.LocalDateTime;

public record NotificationAttemptDTO(
        Integer id,
        Integer attemptNumber,
        LocalDateTime attemptDate,
        String status,
        String errorMessage
) {
}
