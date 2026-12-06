package pt.uportalegre.estgd.ei.es.clientapp.controllers;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import pt.uportalegre.estgd.ei.es.clientapp.client.NotificationApiClient;
import pt.uportalegre.estgd.ei.es.clientapp.client.WebhookInbox;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.NotificationStatusDTO;
import pt.uportalegre.estgd.ei.es.clientapp.dto.RecipientDTO;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;

@Controller
public class ClientNotificationController {

    private static final Logger log = LoggerFactory.getLogger(ClientNotificationController.class);
    private static final List<String> CHANNELS = List.of("EMAIL", "WEBHOOK");
    private static final List<String> PRIORITIES = List.of("HIGH", "NORMAL", "LOW");

    @Autowired
    private NotificationApiClient notificationApiClient;

    @Autowired
    private WebhookInbox webhookInbox;

    @Value("${client.app.id:portal-academico}")
    private String clientAppId;

    @Value("${client.app.name:Portal Academico}")
    private String clientAppName;

    @Value("${server.port:8081}")
    private String serverPort;

    @GetMapping("/")
    public String index() {
        return "redirect:/notifications";
    }

    @GetMapping("/notifications")
    public String list(Model model) {
        return renderList(model, null);
    }

    @GetMapping("/notifications/new")
    public String showForm(Model model) {
        populateClientMetadata(model);
        populateFormModel(model);
        return "form";
    }

    @PostMapping("/notifications/send")
    public String create(
            @RequestParam String channelType,
            @RequestParam(required = false, defaultValue = "NORMAL") String priority,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String cc,
            @RequestParam(required = false) String bcc,
            @RequestParam(required = false) String webhookUrl,
            @RequestParam(required = false) String subject,
            @RequestParam String content,
            Model model) {

        try {
            List<RecipientDTO> recipients = new ArrayList<>();
            if ("WEBHOOK".equalsIgnoreCase(channelType)) {
                addDestinations(recipients, webhookUrl, "WEBHOOK");
            } else {
                addDestinations(recipients, to, "TO");
                addDestinations(recipients, cc, "CC");
                addDestinations(recipients, bcc, "BCC");
            }

            if (recipients.isEmpty()) {
                throw new IllegalArgumentException("Notification must have at least one recipient.");
            }

            NotificationDTO request = NotificationDTO.createRequest(subject, content, channelType, priority, recipients);
            NotificationDTO created = notificationApiClient.createNotification(request);
            log.info("[{}] Notification #{} accepted by Notification Service with status {}",
                    clientAppId, created.id(), created.status());
            return "redirect:/notifications/" + created.id();
        } catch (IllegalArgumentException | IllegalStateException e) {
            log.warn("[{}] Failed to submit notification: {}", clientAppId, e.getMessage());
            populateClientMetadata(model);
            populateFormModel(model);
            model.addAttribute("error", e.getMessage());
            return "form";
        }
    }

    @GetMapping("/notifications/{id}")
    public String showResult(@PathVariable Integer id, Model model) {
        populateClientMetadata(model);
        try {
            NotificationDTO notification = notificationApiClient.getResult(id);
            model.addAttribute("notification", notification);
            return "detail";
        } catch (NoSuchElementException | IllegalArgumentException | IllegalStateException e) {
            return renderList(model, e.getMessage());
        }
    }

    @GetMapping("/notifications/{id}/status")
    public String showStatus(@PathVariable Integer id, Model model) {
        populateClientMetadata(model);
        try {
            NotificationStatusDTO status = notificationApiClient.getStatus(id);
            model.addAttribute("status", status);
            return "status";
        } catch (NoSuchElementException | IllegalArgumentException | IllegalStateException e) {
            return renderList(model, e.getMessage());
        }
    }

    @GetMapping("/notifications/lookup")
    public String lookup(@RequestParam Integer id, @RequestParam(defaultValue = "result") String mode) {
        if ("status".equalsIgnoreCase(mode)) {
            return "redirect:/notifications/" + id + "/status";
        }
        return "redirect:/notifications/" + id;
    }

    private String renderList(Model model, String initialError) {
        populateClientMetadata(model);
        model.addAttribute("receivedWebhooks", webhookInbox.findAll());
        if (initialError != null) {
            model.addAttribute("error", initialError);
        }
        try {
            model.addAttribute("notifications", notificationApiClient.listMyNotifications());
        } catch (IllegalStateException e) {
            model.addAttribute("notifications", List.of());
            if (initialError == null) {
                model.addAttribute("error", e.getMessage());
            }
        }
        return "list";
    }

    private void addDestinations(List<RecipientDTO> list, String rawDestinations, String type) {
        if (rawDestinations == null || rawDestinations.trim().isEmpty()) {
            return;
        }
        for (String dest : rawDestinations.split(",")) {
            String clean = dest.trim();
            if (!clean.isEmpty()) {
                list.add(new RecipientDTO(clean, type));
            }
        }
    }

    private void populateClientMetadata(Model model) {
        model.addAttribute("clientAppId", clientAppId);
        model.addAttribute("clientAppName", clientAppName);
        model.addAttribute("webhookEndpoint", "http://localhost:" + serverPort + "/webhook/notifications");
    }

    private void populateFormModel(Model model) {
        model.addAttribute("channels", CHANNELS);
        model.addAttribute("priorities", PRIORITIES);
    }
}
