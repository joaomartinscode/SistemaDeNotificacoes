package pt.uportalegre.estgd.ei.es.sistemaNotificacoes;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationQueueRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao.NotificationRepository;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.DeliveryChannel;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.DeliveryFailure;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.factory.DeliveryChannelFactory;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.*;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.RecipientDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.ClientIdentityProvider;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class NotificationServiceTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationQueueRepository notificationQueueRepository;

    @Mock
    private DeliveryChannel emailChannel;

    @Mock
    private DeliveryChannelFactory deliveryChannelFactory;

    @Mock
    private ClientIdentityProvider clientIdentityProvider;

    @InjectMocks
    private NotificationService notificationService;

    private Notification createNotificationTest(int id) {
        List<RecipientDTO> recipients = new ArrayList<>();
        recipients.add(new RecipientDTO("student@test.pt", "TO"));

        Notification notification = new Notification("Test Subject", "Test Content", ChannelType.EMAIL, recipients);
        notification.setId(id);
        notification.setMaxAttempts(3);
        notification.setAttempts(0);
        notification.setStatus(DeliveryStatus.CREATED);
        return notification;
    }

    private void stubFailingEmailDelivery(Notification notification, String errorMessage) {
        when(notificationRepository.findByIdWithAttempts(notification.getId()))
                .thenReturn(Optional.of(notification));
        when(deliveryChannelFactory.getDeliveryChannel(ChannelType.EMAIL)).thenReturn(emailChannel);
        doThrow(new RuntimeException(errorMessage)).when(emailChannel).send(notification);
    }

    private void stubBounceDetection(Notification notification, String trackingId, List<String> failedRecipients) {
        notification.setStatus(DeliveryStatus.SENT);
        notification.setAttempts(1);
        notification.setSentAt(LocalDateTime.now());
        notification.getPayload().put("messageId", trackingId);

        when(notificationRepository.findSentNotificationsSince(eq(DeliveryStatus.SENT), any(LocalDateTime.class)))
                .thenReturn(List.of(notification));
        when(deliveryChannelFactory.getDeliveryChannels()).thenReturn(List.of(emailChannel));
        when(emailChannel.supports(notification.getChannelType())).thenReturn(true);
        when(emailChannel.checkDeliveryStatus(List.of(trackingId)))
                .thenReturn(Map.of(trackingId, new DeliveryFailure("Bounce: Delivery failure", failedRecipients)));
        when(notificationRepository.findByMessageId(trackingId)).thenReturn(Optional.of(notification));
    }

    @Test
    void shouldDeliverNotificationSuccessfully() {
        Notification notification = createNotificationTest(1);
        when(notificationRepository.findByIdWithAttempts(1)).thenReturn(Optional.of(notification));
        when(deliveryChannelFactory.getDeliveryChannel(ChannelType.EMAIL)).thenReturn(emailChannel);
        doNothing().when(emailChannel).send(notification);

        Optional<DeliveryStatus> result = notificationService.deliverNotification(1);

        assertEquals(Optional.of(DeliveryStatus.SENT), result);
        assertEquals(DeliveryStatus.SENT, notification.getStatus());
        assertNotNull(notification.getSentAt());
        assertNull(notification.getFailureReason());
        assertEquals(1, notification.getAttempts());
        assertEquals(1, notification.getAttemptsHistory().size());
        assertEquals(DeliveryStatus.SENT, notification.getAttemptsHistory().get(0).getStatus());
        verify(emailChannel).send(notification);
        verify(notificationRepository).save(notification);
    }

    @Test
    void shouldRetryAndSucceedAfterInitialFailure() {
        Notification notification = createNotificationTest(2);
        when(notificationRepository.findByIdWithAttempts(2)).thenReturn(Optional.of(notification));
        when(deliveryChannelFactory.getDeliveryChannel(ChannelType.EMAIL)).thenReturn(emailChannel);

        doThrow(new RuntimeException("Network failure"))
                .doNothing()
                .when(emailChannel).send(notification);

        Optional<DeliveryStatus> firstAttempt = notificationService.deliverNotification(2);
        assertEquals(Optional.of(DeliveryStatus.RETRYING), firstAttempt);
        assertEquals(1, notification.getAttempts());
        assertEquals("Network failure", notification.getFailureReason());
        assertNull(notification.getSentAt());

        Optional<DeliveryStatus> secondAttempt = notificationService.deliverNotification(2);
        assertEquals(Optional.of(DeliveryStatus.SENT), secondAttempt);
        assertEquals(2, notification.getAttempts());
        assertNull(notification.getFailureReason());
        assertNotNull(notification.getSentAt());
        assertEquals(2, notification.getAttemptsHistory().size());
        assertEquals(DeliveryStatus.SENT, notification.getAttemptsHistory().get(1).getStatus());
    }

    @Test
    void shouldKeepStatusAsRetryingAfterConsecutiveFailures() {
        Notification notification = createNotificationTest(3);
        stubFailingEmailDelivery(notification, "Connection error");

        assertEquals(Optional.of(DeliveryStatus.RETRYING), notificationService.deliverNotification(3));
        assertEquals(1, notification.getAttempts());

        assertEquals(Optional.of(DeliveryStatus.RETRYING), notificationService.deliverNotification(3));
        assertEquals(2, notification.getAttempts());
        assertEquals(2, notification.getAttemptsHistory().size());
    }

    @Test
    void shouldMarkAsFailedWhenMaxAttemptsReached() {
        Notification notification = createNotificationTest(4);
        stubFailingEmailDelivery(notification, "Connection error");

        notificationService.deliverNotification(4);
        notificationService.deliverNotification(4);
        Optional<DeliveryStatus> thirdAttempt = notificationService.deliverNotification(4);

        assertEquals(Optional.of(DeliveryStatus.FAILED), thirdAttempt);
        assertEquals(DeliveryStatus.FAILED, notification.getStatus());
        assertEquals(3, notification.getAttempts());
        assertEquals("Connection error", notification.getFailureReason());
        assertEquals(3, notification.getAttemptsHistory().size());
        assertEquals(DeliveryStatus.FAILED, notification.getAttemptsHistory().get(2).getStatus());
    }

    @Test
    void shouldMarkNotificationAsFailedWhenBounceIsDetected() {
        Notification notification = createNotificationTest(5);
        stubBounceDetection(notification, "<bounce-12345@domain.pt>", List.of());

        notificationService.checkDeliveryStatus();

        assertEquals(DeliveryStatus.FAILED, notification.getStatus());
        assertEquals("Bounce: Delivery failure", notification.getFailureReason());
        assertEquals(1, notification.getAttempts());
        assertEquals(1, notification.getAttemptsHistory().size());
        assertEquals(DeliveryStatus.FAILED, notification.getAttemptsHistory().get(0).getStatus());
        verify(notificationRepository).save(notification);
    }

    @Test
    void shouldSaveFailedRecipientsWhenBounceIncludesXFailedRecipients() {
        Notification notification = createNotificationTest(6);
        List<String> failedRecipients = List.of("bananas@uportalegre.pt");
        stubBounceDetection(notification, "<bounce-999@domain.pt>", failedRecipients);

        notificationService.checkDeliveryStatus();

        assertEquals(DeliveryStatus.FAILED, notification.getStatus());
        assertEquals("Bounce: Delivery failure (Failed recipients: bananas@uportalegre.pt)", notification.getFailureReason());
        assertEquals(failedRecipients, notification.getPayload().get("failedRecipients"));
        verify(notificationRepository).save(notification);
    }

    @Test
    void shouldSaveAndEnqueueNotificationWhenCreated() {
        Notification saved = createNotificationTest(99);
        saved.setPriority(Priority.HIGH);

        when(deliveryChannelFactory.getDeliveryChannel(ChannelType.EMAIL)).thenReturn(emailChannel);
        when(notificationRepository.save(any(Notification.class))).thenReturn(saved);
        when(notificationQueueRepository.save(any(NotificationQueueItem.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        NotificationDTO dto = new NotificationDTO(
                "Test Subject",
                "Test Content",
                ChannelType.EMAIL,
                Priority.HIGH,
                List.of(new RecipientDTO("student@test.pt", "TO"))
        );
        NotificationDTO result = notificationService.processNotification(dto);

        assertNotNull(result);
        assertEquals(99, result.id());
        assertEquals(DeliveryStatus.CREATED, result.status());
        verify(notificationQueueRepository).save(argThat(q ->
                q.getNotificationId().equals(99)
                        && q.getPriority() == Priority.HIGH
                        && q.getStatus() == DeliveryStatus.CREATED
        ));
    }

    @Test
    void shouldReturnAllNotificationsOrderedInFindAll() {
        Notification notification = createNotificationTest(10);
        when(notificationRepository.findAllOrderedByCreatedAtDesc()).thenReturn(List.of(notification));

        List<NotificationDTO> result = notificationService.findAll();

        assertEquals(1, result.size());
        assertEquals(10, result.get(0).id());
        assertEquals("Test Subject", result.get(0).subject());
    }

    @Test
    void shouldDeriveSourceApplicationFromClientIdentityProviderAndIgnoreSpoofedDtoValue() {
        when(clientIdentityProvider.getCurrentApplicationName()).thenReturn(Optional.of("biblioteca"));
        when(clientIdentityProvider.hasPermission("notifications:create")).thenReturn(true);
        when(deliveryChannelFactory.getDeliveryChannel(ChannelType.EMAIL)).thenReturn(emailChannel);
        when(notificationRepository.save(any(Notification.class))).thenAnswer(inv -> {
            Notification n = inv.getArgument(0);
            n.setId(42);
            return n;
        });
        when(notificationQueueRepository.save(any(NotificationQueueItem.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        NotificationDTO spoofedDto = new NotificationDTO(
                "Spoof Attempt", "Hello", ChannelType.EMAIL, Priority.HIGH,
                List.of(new RecipientDTO("user@uportalegre.pt", "TO"))
        ).withSourceApplication("portal-academico");

        NotificationDTO created = notificationService.processApiNotification(spoofedDto);

        ArgumentCaptor<Notification> savedCaptor = ArgumentCaptor.forClass(Notification.class);
        verify(notificationRepository).save(savedCaptor.capture());
        assertEquals("biblioteca", savedCaptor.getValue().getSourceApplication());
        assertEquals("biblioteca", created.sourceApplication());
    }

    @Test
    void shouldRejectForbiddenOperationWhenClientLacksPermission() {
        when(clientIdentityProvider.getCurrentApplicationName()).thenReturn(Optional.of("biblioteca"));
        when(clientIdentityProvider.hasPermission("notifications:read")).thenReturn(false);

        ResponseStatusException ex = assertThrows(
                ResponseStatusException.class,
                () -> notificationService.findByIdForApi(1)
        );
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(notificationRepository);
    }

    @Test
    void shouldFilterListByAuthenticatedClientWhenOnlyMineIsTrue() {
        when(clientIdentityProvider.getCurrentApplicationName()).thenReturn(Optional.of("portal-academico"));
        when(clientIdentityProvider.hasPermission("notifications:read")).thenReturn(true);

        Notification notification = createNotificationTest(5);
        notification.setSourceApplication("portal-academico");
        notification.setStatus(DeliveryStatus.SENT);

        when(notificationRepository.findBySourceApplicationOrderedByCreatedAtDesc("portal-academico"))
                .thenReturn(List.of(notification));

        List<NotificationDTO> results = notificationService.listForApi(null, true);

        assertEquals(1, results.size());
        assertEquals("portal-academico", results.get(0).sourceApplication());
        verify(notificationRepository).findBySourceApplicationOrderedByCreatedAtDesc("portal-academico");
    }
}
