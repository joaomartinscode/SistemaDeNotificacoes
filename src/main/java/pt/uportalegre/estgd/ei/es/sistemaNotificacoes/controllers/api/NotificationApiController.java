package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.controllers.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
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
@Tag(name = "Notifications API", description = "OAuth2/JWT-protected REST API for external client applications")
@SecurityRequirement(name = "bearerAuth")
public class NotificationApiController {

    private static final Logger log = LoggerFactory.getLogger(NotificationApiController.class);

    @Autowired
    private NotificationService notificationService;

    @Operation(
            summary = "Submit a new notification",
            description = "Validates and enqueues a notification for asynchronous delivery. Requires permission 'notifications:create'."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "Notification accepted and enqueued"),
            @ApiResponse(responseCode = "400", description = "Invalid notification payload"),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, or expired Bearer JWT"),
            @ApiResponse(responseCode = "403", description = "Missing 'notifications:create' permission")
    })
    @PreAuthorize("hasAuthority('notifications:create')")
    @PostMapping
    public ResponseEntity<?> create(
            @Valid @RequestBody NotificationDTO request,
            BindingResult bindingResult) {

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
            NotificationDTO created = notificationService.processApiNotification(request);
            log.info("API accepted notification #{} from app={} (channel={}, priority={})",
                    created.id(), created.sourceApplication(), created.channelType(), created.priority());

            return ResponseEntity
                    .accepted()
                    .location(URI.create("/api/v1/notifications/" + created.id()))
                    .body(created);
        } catch (IllegalArgumentException e) {
            log.warn("API rejected notification: {}", e.getMessage());
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(summary = "Get notification status", description = "Requires permission 'notifications:read'.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Notification status retrieved"),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, or expired Bearer JWT"),
            @ApiResponse(responseCode = "403", description = "Missing 'notifications:read' permission"),
            @ApiResponse(responseCode = "404", description = "Notification not found")
    })
    @PreAuthorize("hasAuthority('notifications:read')")
    @GetMapping("/{id}/status")
    public ResponseEntity<?> getStatus(@PathVariable Integer id) {
        try {
            NotificationDTO notification = notificationService.findByIdForApi(id);
            return ResponseEntity.ok(NotificationStatusDTO.fromNotificationDTO(notification));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(summary = "Get notification processing result", description = "Requires permission 'notifications:read'.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Notification result retrieved"),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, or expired Bearer JWT"),
            @ApiResponse(responseCode = "403", description = "Missing 'notifications:read' permission"),
            @ApiResponse(responseCode = "404", description = "Notification not found")
    })
    @PreAuthorize("hasAuthority('notifications:read')")
    @GetMapping("/{id}")
    public ResponseEntity<?> getResult(@PathVariable Integer id) {
        try {
            return ResponseEntity.ok(notificationService.findByIdForApi(id));
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", e.getMessage()));
        }
    }

    @Operation(summary = "List notifications", description = "Requires permission 'notifications:read'.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Notifications retrieved"),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, or expired Bearer JWT"),
            @ApiResponse(responseCode = "403", description = "Missing 'notifications:read' permission")
    })
    @PreAuthorize("hasAuthority('notifications:read')")
    @GetMapping
    public ResponseEntity<List<NotificationDTO>> list(
            @Parameter(description = "Optional filter by source application identifier")
            @RequestParam(required = false) String application,
            @Parameter(description = "If true, filters by the authenticated client application")
            @RequestParam(defaultValue = "false") boolean onlyMine) {

        return ResponseEntity.ok(notificationService.listForApi(application, onlyMine));
    }
}
