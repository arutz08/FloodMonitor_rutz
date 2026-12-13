package com.example.floodmonitor.repository;

import com.example.floodmonitor.model.Measurement;
import org.springframework.stereotype.Repository;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Messungen im Arbeitsspeicher. Alle Methoden sind synchronisiert, weil Simulator,
 * REST- und gRPC-Threads gleichzeitig zugreifen.
 */
@Repository
public class MeasurementRepository {

    private static final int MAX_HISTORY = 1000;

    private final Map<String, Deque<Measurement>> data = new HashMap<>();

    public synchronized void add(String stationId, Measurement m) {
        Deque<Measurement> history = data.computeIfAbsent(stationId, k -> new ArrayDeque<>());
        history.addLast(m);
        if (history.size() > MAX_HISTORY) {
            history.removeFirst();
        }
    }

    public synchronized List<Measurement> findByStationId(String stationId) {
        Deque<Measurement> history = data.get(stationId);
        return history == null ? new ArrayList<>() : new ArrayList<>(history);
    }

    public synchronized Optional<Measurement> findLatest(String stationId) {
        Deque<Measurement> history = data.get(stationId);
        return history == null ? Optional.empty() : Optional.ofNullable(history.peekLast());
    }

    public synchronized void deleteAll() {
        data.clear();
    }
}
