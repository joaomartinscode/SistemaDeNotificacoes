package pt.uportalegre.estgd.ei.es.sistemaNotificacoes.scheduler;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.NotificationQueueItem;
import pt.uportalegre.estgd.ei.es.sistemaNotificacoes.domain.Priority;

import java.util.ArrayList;
import java.util.List;

@Component
public class WeightedRoundRobinScheduler {

    private static final Logger log = LoggerFactory.getLogger(WeightedRoundRobinScheduler.class);

    @Value("${notification.scheduler.wrr.high-weight:4}")
    private int highWeight = 4;

    @Value("${notification.scheduler.wrr.normal-weight:2}")
    private int normalWeight = 2;

    @Value("${notification.scheduler.wrr.low-weight:1}")
    private int lowWeight = 1;

    private final List<Priority> cycle = new ArrayList<>();
    private int cursor = 0;

    public WeightedRoundRobinScheduler() {
    }

    public WeightedRoundRobinScheduler(int highWeight, int normalWeight, int lowWeight) {
        this.highWeight = highWeight;
        this.normalWeight = normalWeight;
        this.lowWeight = lowWeight;
        init();
    }

    @PostConstruct
    public void init() {
        if (highWeight <= 0 || normalWeight <= 0 || lowWeight <= 0) {
            throw new IllegalArgumentException("All WRR priority weights must be greater than zero");
        }

        cycle.clear();
        addToCycle(Priority.HIGH, highWeight);
        addToCycle(Priority.NORMAL, normalWeight);
        addToCycle(Priority.LOW, lowWeight);

        log.info("WRR scheduler initialized with cycle {}", cycle);
    }

    private void addToCycle(Priority priority, int weight) {
        for (int i = 0; i < weight; i++) {
            cycle.add(priority);
        }
    }

    public synchronized NotificationQueueItem selectNextCandidate(List<NotificationQueueItem> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }

        NotificationQueueItem bestCandidate = null;
        int bestDistance = cycle.size();

        for (NotificationQueueItem candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            int distance = distanceFromCursor(candidate.getPriority());
            if (distance >= 0 && distance < bestDistance) {
                bestDistance = distance;
                bestCandidate = candidate;
            }
        }
        if (bestCandidate != null && bestDistance > 0) {
            log.debug("WRR skipped {} empty slot(s) from cursor {} and selected {}",
                    bestDistance, cursor, bestCandidate.getPriority());
        }
        return bestCandidate;
    }

    public synchronized void advanceCursor(Priority claimedPriority) {
        int distance = distanceFromCursor(claimedPriority);
        if (distance >= 0) {
            int previousCursor = cursor;
            cursor = (cursor + distance + 1) % cycle.size();
            log.debug("WRR cursor moved {} -> {} after claiming {}", previousCursor, cursor, claimedPriority);
        }
    }

    private int distanceFromCursor(Priority priority) {
        if (priority == null) {
            return -1;
        }
        for (int offset = 0; offset < cycle.size(); offset++) {
            int index = (cursor + offset) % cycle.size();
            if (cycle.get(index) == priority) {
                return offset;
            }
        }
        return -1;
    }

    public synchronized int getCursor() {
        return cursor;
    }
}
