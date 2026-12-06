package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.DeliveryStatus;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Notification;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface NotificationRepository extends CrudRepository<Notification, Integer> {

    @Query("SELECT DISTINCT n FROM Notification n LEFT JOIN FETCH n.attemptsHistory ORDER BY n.createdAt DESC")
    List<Notification> findAllOrderedByCreatedAtDesc();

    @Query("SELECT DISTINCT n FROM Notification n LEFT JOIN FETCH n.attemptsHistory " +
            "WHERE n.sourceApplication = :sourceApplication ORDER BY n.createdAt DESC")
    List<Notification> findBySourceApplicationOrderedByCreatedAtDesc(@Param("sourceApplication") String sourceApplication);

    @Query("SELECT n FROM Notification n LEFT JOIN FETCH n.attemptsHistory WHERE n.id = :id")
    Optional<Notification> findByIdWithAttempts(@Param("id") Integer id);

    @Query("SELECT n FROM Notification n WHERE n.status = :status AND n.sentAt >= :since")
    List<Notification> findSentNotificationsSince(@Param("status") DeliveryStatus status, @Param("since") LocalDateTime since);

    @Query(value = "SELECT * FROM notification n " +
            "WHERE JSON_UNQUOTE(JSON_EXTRACT(n.payload, '$.messageId')) = :messageId LIMIT 1",
            nativeQuery = true)
    Optional<Notification> findByMessageId(@Param("messageId") String messageId);
}
