package com.example.floodmonitor.service;

import com.example.floodmonitor.model.Location;
import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.Station;
import com.example.floodmonitor.model.StationStatus;
import com.example.floodmonitor.model.Statistics;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.repository.MeasurementRepository;
import com.example.floodmonitor.repository.StationRepository;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.List;
import java.util.Random;

@Service
public class SimulationService {

    private static final String[] STATION_NAMES = {
            "Station Vienna", "Station Linz", "Station Salzburg",
            "Station Graz", "Station Innsbruck"
    };
    private static final String[] RIVERS = {"Donau", "Donau", "Salzach", "Mur", "Inn"};
    private static final Location[] LOCATIONS = {
            new Location(48.2082, 16.3738), new Location(48.3069, 14.2858),
            new Location(47.8095, 13.0550), new Location(47.0707, 15.4395),
            new Location(47.2692, 11.4041)
    };

    // Discharge = 12 * h^1.5 (m³/s)
    private static final double FLOW_FACTOR = 12.0;
    // Below this value the station switches to MAINTENANCE
    private static final double LOW_BATTERY = 10.0;

    private final Random random = new Random();
    private final StationRepository stationRepository;
    private final MeasurementRepository measurementRepository;
    private final MeasurementFeed measurementFeed;
    private final Clock clock;

    @Value("${simulation.interval:10000}")
    private long intervalMs;

    @Value("${simulation.enabled:true}")
    private boolean enabled;

    public SimulationService(StationRepository stationRepository,
                             MeasurementRepository measurementRepository,
                             MeasurementFeed measurementFeed,
                             Clock clock) {
        this.stationRepository = stationRepository;
        this.measurementRepository = measurementRepository;
        this.measurementFeed = measurementFeed;
        this.clock = clock;
    }

    @PostConstruct
    void init() {
        for (Station s : generateStations()) {
            stationRepository.save(s);
            s.setWarningLevel(calculateWarningLevel(s));
        }
    }

    // ---------- Simulation ----------

    @Scheduled(fixedRateString = "${simulation.interval:10000}")
    public void simulate() {
        // Switched off in tests
        if (!enabled) return;
        simulateStep();
    }

    /** A single simulation step, can be called directly in tests. */
    public void simulateStep() {
        for (Station s : stationRepository.findAll()) {
            switch (s.getStatus()) {
                case ACTIVE -> simulateMeasurement(s);
                case MAINTENANCE -> performMaintenance(s);
                // DISABLED, FAILED: no new measurement
                default -> { }
            }
            s.setWarningLevel(calculateWarningLevel(s));
        }
    }

    private void simulateMeasurement(Station s) {
        Measurement prev = getLatestMeasurement(s);
        if (prev == null) return;

        // Precipitation fades out, with a small chance of a new rain event
        double rain = prev.precipitation() * 0.9;
        if (random.nextDouble() < 0.05) {
            rain += 5 + random.nextDouble() * 15;
        }
        rain = round(Math.min(rain, 30.0), 1);

        // The water level builds on the previous value
        double level = prev.waterLevel();
        level += rain * 0.02 - (level - s.getNormalWaterLevel()) * 0.05 + random.nextGaussian() * 0.03;
        level = round(Math.max(0.0, level), 2);

        double flow = round(FLOW_FACTOR * Math.pow(level, 1.5), 1);
        double temp = round(clamp(prev.waterTemperature() + random.nextGaussian() * 0.1, 0.0, 30.0), 1);
        double airTemp = round(clamp(prev.airTemperature() + random.nextGaussian() * 0.2, -20.0, 40.0), 1);
        double battery = round(clamp(prev.batteryLevel() - (0.2 + random.nextDouble() * 0.6), 0.0, 100.0), 1);

        measurementFeed.record(new Measurement(s.getId(), clock.instant(), level, temp, airTemp,
                flow, rain, battery, StationStatus.ACTIVE, levelFor(s, level, rain)));

        if (battery < LOW_BATTERY) {
            s.setStatus(StationStatus.MAINTENANCE);
        }
    }

    // Maintenance: the battery is charged, water values stay unchanged
    private void performMaintenance(Station s) {
        Measurement prev = getLatestMeasurement(s);
        if (prev == null) return;
        double battery = round(Math.min(100.0, prev.batteryLevel() + 20.0), 1);
        measurementFeed.record(new Measurement(s.getId(), clock.instant(), prev.waterLevel(),
                prev.waterTemperature(), prev.airTemperature(), prev.waterFlow(), prev.precipitation(),
                battery, StationStatus.MAINTENANCE, WarningLevel.UNKNOWN));
        if (battery >= 80.0) {
            s.setStatus(StationStatus.ACTIVE);
        }
    }

    // ---------- Warning level ----------

    /** Rates a single measurement. */
    private WarningLevel levelFor(Station s, double waterLevel, double precipitation) {
        if (waterLevel < 0) return WarningLevel.UNKNOWN;
        if (waterLevel >= s.getCriticalThreshold()) return WarningLevel.CRITICAL;
        if (waterLevel >= s.getWarningThreshold()) return WarningLevel.WARNING;
        // Additional rule: heavy rain and a water level close to the warning threshold
        if (precipitation >= 15.0 && waterLevel >= 0.8 * s.getWarningThreshold()) {
            return WarningLevel.WARNING;
        }
        return WarningLevel.NORMAL;
    }

    /** Current warning level of the station. */
    public WarningLevel calculateWarningLevel(Station s) {
        return effectiveLevel(s, getLatestMeasurement(s));
    }

    /** Latest measurement with the station's current warning level, {@code null} if there is none. */
    public Measurement getLatestWithEffectiveLevel(Station s) {
        Measurement m = getLatestMeasurement(s);
        return m == null ? null : m.withWarningLevel(effectiveLevel(s, m));
    }

    private WarningLevel effectiveLevel(Station s, Measurement m) {
        if (s.getStatus() != StationStatus.ACTIVE || !isCurrent(m)) {
            return WarningLevel.UNKNOWN;
        }
        return levelFor(s, m.waterLevel(), m.precipitation());
    }

    private boolean isCurrent(Measurement m) {
        return m != null && m.timestamp() != null
                && Duration.between(m.timestamp(), clock.instant()).toMillis() <= 3 * intervalMs;
    }

    // ---------- Queries ----------

    public List<Station> getStations() {
        return stationRepository.findAll();
    }

    public List<Station> filterStations(String river, Boolean isActive, WarningLevel level) {
        List<Station> stations = stationRepository.findAll();
        // Recalculate: a measurement may have become outdated since the last simulation step
        stations.forEach(s -> s.setWarningLevel(calculateWarningLevel(s)));
        return stations.stream()
                .filter(s -> river == null || river.equalsIgnoreCase(s.getRiver()))
                .filter(s -> isActive == null || (s.getStatus() == StationStatus.ACTIVE) == isActive)
                .filter(s -> level == null || s.getWarningLevel() == level)
                .toList();
    }

    public Measurement getLatestMeasurement(Station s) {
        return measurementRepository.findLatest(s.getId()).orElse(null);
    }

    public List<Measurement> getMeasurements(Station s) {
        return measurementRepository.findByStationId(s.getId());
    }

    public List<Measurement> filterMeasurements(Station s, Instant from, Instant to,
                                                WarningLevel level, Integer limit) {
        List<Measurement> result = measurementRepository.findByStationId(s.getId()).stream()
                .filter(m -> from == null || !m.timestamp().isBefore(from))
                .filter(m -> to == null || !m.timestamp().isAfter(to))
                .filter(m -> level == null || m.warningLevel() == level)
                .toList();
        // limit: the newest N entries (order stays ascending)
        if (limit != null && limit < result.size()) {
            result = result.subList(result.size() - limit, result.size());
        }
        return new ArrayList<>(result);
    }

    public Statistics calculateStatistics(Station s, Instant from, Instant to) {
        List<Measurement> list = filterMeasurements(s, from, to, null, null);
        if (list.isEmpty()) {
            return new Statistics(s.getId(), 0, 0, 0, 0, 0, 0, 0, 0);
        }
        DoubleSummaryStatistics level = list.stream().mapToDouble(Measurement::waterLevel).summaryStatistics();
        double avgFlow = list.stream().mapToDouble(Measurement::waterFlow).average().orElse(0);
        double rainSum = list.stream().mapToDouble(Measurement::precipitation).sum();
        long critical = list.stream().filter(m -> m.warningLevel() == WarningLevel.CRITICAL).count();
        long warnings = list.stream().filter(m -> m.warningLevel() == WarningLevel.WARNING).count() + critical;

        return new Statistics(s.getId(), list.size(),
                level.getMin(), level.getMax(), round(level.getAverage(), 2),
                round(avgFlow, 1), round(rainSum, 1), warnings, critical);
    }

    public boolean existsById(String id) {
        return stationRepository.existsById(id);
    }

    public Station findById(String id) {
        Station s = stationRepository.findById(id).orElse(null);
        if (s != null) s.setWarningLevel(calculateWarningLevel(s));
        return s;
    }

    public Station addStation(Station station) {
        if (station.getStatus() == null) station.setStatus(StationStatus.ACTIVE);
        // UNKNOWN because there is no measurement yet
        station.setWarningLevel(calculateWarningLevel(station));
        return stationRepository.save(station);
    }

    public Station setStatus(String id, StationStatus status) {
        Station s = findById(id);
        if (s != null) {
            s.setStatus(status);
            s.setWarningLevel(calculateWarningLevel(s));
        }
        return s;
    }

    public Station setThresholds(String id, double warning, double critical) {
        Station s = findById(id);
        if (s != null) {
            s.setWarningThreshold(warning);
            s.setCriticalThreshold(critical);
            s.setWarningLevel(calculateWarningLevel(s));
        }
        return s;
    }

    public int getCount() {
        return stationRepository.count();
    }

    // ---------- Initial data ----------

    public List<Station> generateStations() {
        List<Station> generated = new ArrayList<>();
        for (int i = 0; i < STATION_NAMES.length; i++) {
            Station s = new Station();
            s.setId(String.valueOf(i + 1));
            s.setStationName(STATION_NAMES[i]);
            s.setRiver(RIVERS[i]);
            s.setLocation(LOCATIONS[i]);

            double level = round(0.5 + random.nextDouble() * 2.0, 2);
            measurementFeed.record(new Measurement(
                    s.getId(),
                    clock.instant(),
                    level,
                    round(4.0 + random.nextDouble() * 16.0, 1),
                    round(5.0 + random.nextDouble() * 20.0, 1),
                    round(FLOW_FACTOR * Math.pow(level, 1.5), 1),
                    0.0,
                    round(60.0 + random.nextDouble() * 40.0, 1),
                    StationStatus.ACTIVE,
                    levelFor(s, level, 0.0)));
            generated.add(s);
        }
        return generated;
    }

    // ---------- Helper methods ----------

    private static double round(double v, int digits) {
        double f = Math.pow(10, digits);
        return Math.round(v * f) / f;
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }
}