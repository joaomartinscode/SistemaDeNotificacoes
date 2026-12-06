package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto;

import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.ChannelType;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class WebhookNotificationRequestDTO extends NotificationRequestDTO {

    private String webhookUrl;
    private String subject;

    public WebhookNotificationRequestDTO() {
    }

    public WebhookNotificationRequestDTO(
            ChannelType channelType,
            Priority priority,
            String webhookUrl,
            String subject,
            String content) {
        super(channelType != null ? channelType : ChannelType.WEBHOOK, priority, content);
        this.webhookUrl = webhookUrl;
        this.subject = subject;
    }

    public WebhookNotificationRequestDTO(
            ChannelType channelType,
            Priority priority,
            String content,
            Map<String, String> params) {
        this(
                channelType,
                priority,
                params != null ? params.get("webhookUrl") : null,
                params != null ? params.get("subject") : null,
                content
        );
    }

    @Override
    public NotificationDTO toNotificationDTO() {
        List<RecipientDTO> recipientDTOs = new ArrayList<>();
        addDestinations(recipientDTOs, this.webhookUrl, "WEBHOOK");

        if (recipientDTOs.isEmpty()) {
            throw new IllegalArgumentException("Webhook notification must have at least one target URL.");
        }

        return new NotificationDTO(
                this.subject,
                getContent(),
                getChannelType(),
                getPriority(),
                recipientDTOs
        );
    }

    public String getWebhookUrl() {
        return webhookUrl;
    }

    public void setWebhookUrl(String webhookUrl) {
        this.webhookUrl = webhookUrl;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }
}
