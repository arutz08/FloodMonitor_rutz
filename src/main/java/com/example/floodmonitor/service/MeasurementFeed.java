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
 * Speichert neue Messungen und verteilt sie an alle aktiven Abonnenten.
 * Kennt kein gRPC und startet keine eigene Simulation.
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
     * Speichern und Verteilen sind gegenüber {@link #subscribe} atomar: Ein Abonnent
     * erhält genau die Messungen, die nach seiner Registrierung gespeichert wurden.
     * Listener dürfen daher nicht blockieren.
     */
    public synchronized void record(Measurement m) {
        measurementRepository.add(m.stationId(), m);
        for (Subscription s : subscriptions) {
            if (!s.matches(m)) continue;
            try {
                s.listener.accept(m);
            } catch (RuntimeException e) {
                // Ein fehlerhafter Abonnent darf weder Simulation noch andere Abonnenten stören
                log.warn("Abonnent wird nach Fehler entfernt", e);
                s.close();
            }
        }
    }

    /** @param warningLevel optionaler Filter, {@code null} = alle Warnstufen */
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

        /** Mehrfacher Aufruf ist erlaubt. */
        @Override
        public void close() {
            subscriptions.remove(this);
        }
    }
}
