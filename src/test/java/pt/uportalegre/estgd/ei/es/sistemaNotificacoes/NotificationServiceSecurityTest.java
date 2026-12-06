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
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.delivery.factory.DeliveryChannelFactory;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.*;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.NotificationDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dto.RecipientDTO;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.security.ClientIdentityProvider;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.services.NotificationService;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class NotificationServiceSecurityTest {

    @Mock
    private NotificationRepository notificationRepository;

    @Mock
    private NotificationQueueRepository notificationQueueRepository;

    @Mock
    private DeliveryChannelFactory deliveryChannelFactory;

    @Mock
    private DeliveryChannel emailChannel;

    @Mock
    private ClientIdentityProvider clientIdentityProvider;

    @InjectMocks
    private NotificationService notificationService;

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

        Notification notification = new Notification(
                "Subject", "Body", ChannelType.EMAIL,
                List.of(new RecipientDTO("student@uportalegre.pt", "TO"))
        );
        notification.setId(5);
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
