package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.dao;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.DeliveryStatus;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.NotificationQueueItem;

import java.time.LocalDateTime;
import java.util.List;

public interface NotificationQueueRepository extends CrudRepository<NotificationQueueItem, Integer> {

    @Query(value =
            "(SELECT * FROM notification_queue " +
            " WHERE priority = 'HIGH' AND status IN ('CREATED', 'RETRYING') AND next_attempt_at <= :now " +
            " ORDER BY created_at ASC, id ASC LIMIT 1) " +
            "UNION ALL " +
            "(SELECT * FROM notification_queue " +
            " WHERE priority = 'NORMAL' AND status IN ('CREATED', 'RETRYING') AND next_attempt_at <= :now " +
            " ORDER BY created_at ASC, id ASC LIMIT 1) " +
            "UNION ALL " +
            "(SELECT * FROM notification_queue " +
            " WHERE priority = 'LOW' AND status IN ('CREATED', 'RETRYING') AND next_attempt_at <= :now " +
            " ORDER BY created_at ASC, id ASC LIMIT 1)",
            nativeQuery = true)
    List<NotificationQueueItem> findOldestReadyCandidatesByPriority(@Param("now") LocalDateTime now);

    @Modifying
    @Transactional
    @Query("UPDATE NotificationQueueItem q SET q.status = :newStatus, q.lockedAt = :now " +
            "WHERE q.id = :id AND q.status IN :expectedStatuses")
    int claimItem(
            @Param("id") Integer id,
            @Param("expectedStatuses") List<DeliveryStatus> expectedStatuses,
            @Param("newStatus") DeliveryStatus newStatus,
            @Param("now") LocalDateTime now
    );

    @Modifying
    @Transactional
    @Query("UPDATE NotificationQueueItem q SET q.status = :toStatus, q.lockedAt = null " +
            "WHERE q.status = :fromStatus")
    int recoverAllLocked(
            @Param("fromStatus") DeliveryStatus fromStatus,
            @Param("toStatus") DeliveryStatus toStatus
    );

    @Modifying
    @Transactional
    @Query("UPDATE NotificationQueueItem q SET q.status = :toStatus, q.lockedAt = null " +
            "WHERE q.status = :fromStatus AND q.lockedAt <= :staleThreshold")
    int recoverStaleLocked(
            @Param("fromStatus") DeliveryStatus fromStatus,
            @Param("toStatus") DeliveryStatus toStatus,
            @Param("staleThreshold") LocalDateTime staleThreshold
    );
}
