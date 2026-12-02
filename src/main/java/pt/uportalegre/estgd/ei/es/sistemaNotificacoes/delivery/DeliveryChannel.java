package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery;

import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Notification;

import java.util.List;
import java.util.Map;

public interface DeliveryChannel {
    boolean supports(ChannelType channelType);
    void send(Notification notification);
    Map<String, List<String>> checkDeliveryStatus(List<String> messageIds);
}
