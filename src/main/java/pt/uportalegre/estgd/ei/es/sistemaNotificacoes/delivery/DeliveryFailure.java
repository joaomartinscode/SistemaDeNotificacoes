package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery;

import java.util.List;

public record DeliveryFailure(
        String reason,
        List<String> failedRecipients
) {
    public DeliveryFailure {
        reason = (reason != null && !reason.isBlank()) ? reason : "Delivery failure";
        failedRecipients = failedRecipients != null ? List.copyOf(failedRecipients) : List.of();
    }
}
