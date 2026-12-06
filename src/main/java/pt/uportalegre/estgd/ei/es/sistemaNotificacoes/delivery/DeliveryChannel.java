package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery;

import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Notification;

import java.util.List;
import java.util.Map;

public interface DeliveryChannel {
    boolean supports(ChannelType channelType);

    default void validate(Notification notification) {
        if (notification == null) {
            throw new IllegalArgumentException("Notification cannot be null.");
        }
        if (notification.getContent() == null || notification.getContent().isBlank()) {
            throw new IllegalArgumentException("Notification content is required.");
        }
        if (notification.getRecipients() == null || notification.getRecipients().isEmpty()) {
            throw new IllegalArgumentException("Notification must have at least one recipient.");
        }
    }

    void send(Notification notification);

    default Map<String, DeliveryFailure> checkDeliveryStatus(List<String> messageIds) {
        return Map.of();
    }
}
