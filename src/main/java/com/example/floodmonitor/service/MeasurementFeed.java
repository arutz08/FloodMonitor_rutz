package com.example.floodmonitor.service;

import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.repository.MeasurementRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Stores new measurements and distributes them to all active subscribers.
 * Knows nothing about gRPC and does not start a simulation of its own.
 */
@Component
public class MeasurementFeed {

    private static final Logger log = LoggerFactory.getLogger(MeasurementFeed.class);

    private final MeasurementRepository measurementRepository;
    private final Set<Subscription> subscriptions = ConcurrentHashMap.newKeySet();

    public MeasurementFeed(MeasurementRepository measurementRepository) {
        this.measurementRepository = measurementRepository;
    }

    /**
     * Storing and distributing are atomic with respect to {@link #subscribe}: a subscriber
     * receives exactly the matching measurements stored after its registration.
     * Listeners must therefore not block.
     */
    public synchronized void record(Measurement m) {
        measurementRepository.add(m.stationId(), m);
        for (Subscription s : subscriptions) {
            if (!s.matches(m)) continue;
            try {
                s.listener.accept(m);
            } catch (RuntimeException e) {
                // A faulty subscriber must not disturb the simulation or other subscribers
                log.warn("Abonnent wird nach Fehler entfernt", e);
                s.close();
            }
        }
    }

    /** @param warningLevel optional filter, {@code null} = all warning levels */
    public synchronized Subscription subscribe(String stationId, WarningLevel warningLevel,
                                               Consumer<Measurement> listener) {
        Subscription s = new Subscription(stationId, warningLevel, listener);
        subscriptions.add(s);
        return s;
    }

    public int subscriptionCount() {
        return subscriptions.size();
    }

    public final class Subscription implements AutoCloseable {
        private final String stationId;
        private final WarningLevel warningLevel;
        private final Consumer<Measurement> listener;

        private Subscription(String stationId, WarningLevel warningLevel, Consumer<Measurement> listener) {
            this.stationId = stationId;
            this.warningLevel = warningLevel;
            this.listener = listener;
        }

        private boolean matches(Measurement m) {
            return stationId.equals(m.stationId())
                    && (warningLevel == null || warningLevel == m.warningLevel());
        }

        /** May be called more than once. */
        @Override
        public void close() {
            subscriptions.remove(this);
        }
    }
}
