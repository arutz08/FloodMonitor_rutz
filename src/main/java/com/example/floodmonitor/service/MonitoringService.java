package com.example.floodmonitor.service;

import com.example.floodmonitor.exception.InvalidInputException;
import com.example.floodmonitor.exception.ResourceNotFoundException;
import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.Station;
import com.example.floodmonitor.model.WarningLevel;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;

/**
 * Validierte Abfragen, die REST und gRPC gemeinsam verwenden. Fehler werden als
 * fachliche Exceptions gemeldet, jede Schnittstelle übersetzt sie in ihre Statuscodes.
 */
@Service
public class MonitoringService {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 1000;

    private final SimulationService simulationService;
    private final MeasurementFeed measurementFeed;

    public MonitoringService(SimulationService simulationService, MeasurementFeed measurementFeed) {
        this.simulationService = simulationService;
        this.measurementFeed = measurementFeed;
    }

    public List<Station> findStations(String river, Boolean isActive, WarningLevel level) {
        requireNotBlank(river, "river");
        return simulationService.filterStations(river, isActive, level);
    }

    public Station getStation(String stationId) {
        if (stationId == null || stationId.isBlank()) {
            throw new InvalidInputException("Die Stations-ID fehlt");
        }
        Station s = simulationService.findById(stationId);
        if (s == null) {
            throw new ResourceNotFoundException("Station mit der ID " + stationId + " existiert nicht");
        }
        return s;
    }

    public Measurement getLatestMeasurement(String stationId) {
        Measurement m = simulationService.getLatestMeasurement(getStation(stationId));
        if (m == null) {
            throw new ResourceNotFoundException("Station " + stationId + " hat noch keine Messung");
        }
        return m;
    }

    /** @param limit {@code null} = unbegrenzt, sonst 1 bis {@value #MAX_LIMIT} */
    public List<Measurement> findMeasurements(String stationId, Instant from, Instant to,
                                              WarningLevel level, Integer limit) {
        Station s = getStation(stationId);
        if (limit != null && (limit < 1 || limit > MAX_LIMIT)) {
            throw new InvalidInputException("limit muss zwischen 1 und " + MAX_LIMIT + " liegen");
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new InvalidInputException("'from' darf nicht nach 'to' liegen");
        }
        return simulationService.filterMeasurements(s, from, to, level, limit);
    }

    /** Letzte Messung jeder Station, deren aktuelle Warnstufe WARNING oder CRITICAL ist. */
    public List<Measurement> findAlerts(String river, WarningLevel level) {
        requireNotBlank(river, "river");
        if (level != null && !isAlert(level)) {
            throw new InvalidInputException("Warnungen können nur nach WARNING oder CRITICAL gefiltert werden");
        }
        return simulationService.filterStations(river, null, null).stream()
                .map(simulationService::getLatestWithEffectiveLevel)
                .filter(m -> m != null && isAlert(m.warningLevel()))
                .filter(m -> level == null || m.warningLevel() == level)
                .toList();
    }

    /** Registriert einen Abonnenten für neue Messungen. Der Aufrufer muss ihn wieder schließen. */
    public MeasurementFeed.Subscription subscribe(String stationId, WarningLevel level,
                                                  Consumer<Measurement> listener) {
        getStation(stationId);
        return measurementFeed.subscribe(stationId, level, listener);
    }

    private static boolean isAlert(WarningLevel level) {
        return level == WarningLevel.WARNING || level == WarningLevel.CRITICAL;
    }

    private static void requireNotBlank(String value, String name) {
        if (value != null && value.isBlank()) {
            throw new InvalidInputException("Der Filter '" + name + "' darf nicht leer sein");
        }
    }
}
