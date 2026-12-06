package pt.uportalegre.estgd.ei.es.clientapp.controllers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pt.uportalegre.estgd.ei.es.clientapp.client.WebhookInbox;
import pt.uportalegre.estgd.ei.es.clientapp.dto.WebhookMessageDTO;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/webhook")
public class WebhookReceiverController {

    private static final Logger log = LoggerFactory.getLogger(WebhookReceiverController.class);

    @Autowired
    private WebhookInbox webhookInbox;

    @Value("${client.app.id:portal-academico}")
    private String clientAppId;

    @PostMapping("/notifications")
    public ResponseEntity<Map<String, Object>> receive(@RequestBody WebhookMessageDTO incoming) {
        WebhookMessageDTO stored = new WebhookMessageDTO(
                incoming.notificationId(),
                incoming.sourceApplication(),
                incoming.channelType(),
                incoming.priority(),
                incoming.subject(),
                incoming.content(),
                incoming.createdAt(),
                incoming.deliveredAt(),
                LocalDateTime.now(),
                incoming.metadata()
        );
        webhookInbox.add(stored);

        log.info("[{}] Received webhook for notification #{} from {} (subject={})",
                clientAppId, stored.notificationId(), stored.sourceApplication(), stored.subject());

        return ResponseEntity.ok(Map.of(
                "status", "received",
                "receiverApp", clientAppId,
                "notificationId", stored.notificationId() != null ? stored.notificationId() : -1
        ));
    }

    @GetMapping("/notifications")
    public ResponseEntity<List<WebhookMessageDTO>> listReceived() {
        return ResponseEntity.ok(webhookInbox.findAll());
    }
}
