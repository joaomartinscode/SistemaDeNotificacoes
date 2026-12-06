package pt.uportalegre.estgd.ei.es.clientapp.client;

import org.springframework.stereotype.Component;
import pt.uportalegre.estgd.ei.es.clientapp.dto.WebhookMessageDTO;

import java.util.ArrayList;
import java.util.List;

@Component
public class WebhookInbox {

    private static final int MAX_ENTRIES = 100;

    private final List<WebhookMessageDTO> messages = new ArrayList<>();

    public synchronized void add(WebhookMessageDTO message) {
        messages.addFirst(message);
        if (messages.size() > MAX_ENTRIES) {
            messages.removeLast();
        }
    }

    public synchronized List<WebhookMessageDTO> findAll() {
        return new ArrayList<>(messages);
    }
}
