package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.controllers.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.annotation.*;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationStatusDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.net.URI;
import java.util.*;

@RestController
@RequestMapping("/api/v1/notifications")
@Tag(name = "Notifications API", description = "Versioned integration contract for external client applications")
public class NotificationApiController {

    public static final String CLIENT_APP_HEADER = "X-Client-App";

    private static final Logger log = LoggerFactory.getLogger(NotificationApiController.class);

    @Autowired
    private NotificationService notificationService;

    @Operation(
            summary = "Submit a new notification",
            description = "Validates and enqueues a notification for asynchronous delivery. Requires the X-Client-App header."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Notification accepted and enqueued for processing"),
            @ApiResponse(responseCode = "400", description = "Missing X-Client-App header or invalid notification payload")
    })
    @PostMapping
    public ResponseEntity<?> create(
            @Parameter(description = "Identifier of the external client application", required = true, example = "portal-academico")
            @RequestHeader(value = CLIENT_APP_HEADER, required = false) String clientApp,
            @Valid @RequestBody NotificationDTO request,
            BindingResult bindingResult) {

        if (clientApp == null || clientApp.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Header " + CLIENT_APP_HEADER + " is required."));
        }

        if (bindingResult.hasErrors()) {
            List<String> details = new ArrayList<>();
            for (FieldError fieldError : bindingResult.getFieldErrors()) {
                details.add(fieldError.getField() + ": " + fieldError.getDefaultMessage());
            }
            Map<String, Object> errorBody = new LinkedHashMap<>();
            errorBody.put("error", "Invalid notification request.");
            errorBody.put("details", details);
            return ResponseEntity.badRequest().body(errorBody);
        }

        try {
            NotificationDTO toProcess = request.withSourceApplication(clientApp.trim());
            NotificationDTO created = notificationService.processNotification(toProcess);
            log.info("API accepted notification #{} from app={} (channel={}, priority={})",
                    created.id(), created.sourceApplication(), created.channelType(), created.priority());

            return ResponseEntity
                    .accepted()
                    .location(URI.create("/api/v1/notifications/" + created.id()))
                    .body(created);
        } catch (IllegalArgumentException e) {
            log.warn("API rejected notification from app={}: {}", clientApp, e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(
            summary = "Get notification status",
            description = "Returns the current delivery status and summary metadata of a notification."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Notification status retrieved"),
            @ApiResponse(responseCode = "404", description = "Notification not found")
    })
    @GetMapping("/{id}/status")
    public ResponseEntity<?> getStatus(@PathVariable Integer id) {
        try {
            NotificationDTO notification = notificationService.findById(id);
            return ResponseEntity.ok(NotificationStatusDTO.fromNotificationDTO(notification));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(
            summary = "Get notification processing result",
            description = "Returns full notification details including delivery result, failure reason, and attempts history."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Notification result retrieved"),
            @ApiResponse(responseCode = "404", description = "Notification not found")
    })
    @GetMapping("/{id}")
    public ResponseEntity<?> getResult(@PathVariable Integer id) {
        try {
            return ResponseEntity.ok(notificationService.findById(id));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(
            summary = "List notifications",
            description = "Lists notifications ordered by creation date. Optionally filters by application query parameter or X-Client-App header."
    )
    @GetMapping
    public ResponseEntity<List<NotificationDTO>> list(
            @Parameter(description = "Optional filter by source application identifier")
            @RequestParam(required = false) String application,
            @Parameter(description = "If true, filters using the X-Client-App header")
            @RequestParam(defaultValue = "false") boolean onlyMine,
            @RequestHeader(value = CLIENT_APP_HEADER, required = false) String clientApp) {

        if (application != null && !application.isBlank()) {
            return ResponseEntity.ok(notificationService.findBySourceApplication(application.trim()));
        }
        if (onlyMine && clientApp != null && !clientApp.isBlank()) {
            return ResponseEntity.ok(notificationService.findBySourceApplication(clientApp.trim()));
        }
        return ResponseEntity.ok(notificationService.findAll());
    }
}
