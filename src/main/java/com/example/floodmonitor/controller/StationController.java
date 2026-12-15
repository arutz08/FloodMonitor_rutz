package com.example.floodmonitor.controller;

import com.example.floodmonitor.model.Measurement;
import com.example.floodmonitor.model.Station;
import com.example.floodmonitor.model.StationStatus;
import com.example.floodmonitor.model.Statistics;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.service.MonitoringService;
import com.example.floodmonitor.service.SimulationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class StationController {

    private final SimulationService simulationService;
    private final MonitoringService monitoringService;

    public StationController(SimulationService simulationService, MonitoringService monitoringService) {
        this.simulationService = simulationService;
        this.monitoringService = monitoringService;
    }

    // ---------- Stations ----------

    @GetMapping(value = "/stations",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public List<Station> getStations(
            @RequestParam(required = false) String id,
            @RequestParam(required = false) String river,
            @RequestParam(required = false) Boolean isActive,
            @RequestParam(name = "warningLevel", required = false) WarningLevel warningLevel) {
        List<Station> result = simulationService.filterStations(river, isActive, warningLevel).stream()
                .filter(s -> id == null || s.getId().equals(id))
                .toList();
        if (id != null && result.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Station mit der ID " + id + " existiert nicht");
        }
        return result;
    }

    @GetMapping(value = "/stations/{stationId}",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public Station getStation(@PathVariable String stationId) {
        return requireStation(stationId);
    }

    @PostMapping(value = "/stations",
            consumes = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE},
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public ResponseEntity<Station> addStation(@RequestBody Station station) {
        if (simulationService.existsById(station.getId())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Station mit der ID " + station.getId() + " existiert bereits");
        }
        simulationService.addStation(station);
        return ResponseEntity.status(HttpStatus.CREATED).body(station);
    }

    @PatchMapping("/stations/{id}/status")
    public Station setStatus(@PathVariable String id, @RequestParam StationStatus status) {
        Station s = simulationService.setStatus(id, status);
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Station mit der ID " + id + " existiert nicht");
        }
        return s;
    }

    @PatchMapping("/stations/{id}/thresholds")
    public Station setThresholds(@PathVariable String id,
                                 @RequestParam double warning,
                                 @RequestParam double critical) {
        Station s = simulationService.setThresholds(id, warning, critical);
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Station mit der ID " + id + " existiert nicht");
        }
        return s;
    }

    @GetMapping(value = "/count",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public int getCount() {
        return simulationService.getCount();
    }

    // ---------- Measurements ----------

    @GetMapping(value = "/stations/{stationId}/measurements/latest",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public Measurement getLatest(@PathVariable String stationId) {
        return monitoringService.getLatestMeasurement(stationId);
    }

    @GetMapping(value = "/stations/{stationId}/measurements",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public List<Measurement> getMeasurements(
            @PathVariable String stationId,
            @RequestParam(required = false) Instant from,
            @RequestParam(required = false) Instant to,
            @RequestParam(name = "warningLevel", required = false) WarningLevel warningLevel,
            @RequestParam(required = false) Integer limit) {
        return monitoringService.findMeasurements(stationId, from, to, warningLevel, limit);
    }

    @GetMapping(value = "/stations/{stationId}/statistics",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public Statistics getStatistics(@PathVariable String stationId,
                                    @RequestParam(required = false) Instant from,
                                    @RequestParam(required = false) Instant to) {
        Station s = requireStation(stationId);
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "'from' darf nicht nach 'to' liegen");
        }
        return simulationService.calculateStatistics(s, from, to);
    }

    // ---------- Alerts ----------

    @GetMapping(value = "/alerts",
            produces = {MediaType.APPLICATION_JSON_VALUE, MediaType.APPLICATION_XML_VALUE})
    public List<Station> getAlerts(
            @RequestParam(name = "warningLevel", required = false) WarningLevel warningLevel,
            @RequestParam(required = false) String river) {
        return simulationService.filterStations(river, null, warningLevel).stream()
                .filter(s -> warningLevel != null
                        || s.getWarningLevel() == WarningLevel.WARNING
                        || s.getWarningLevel() == WarningLevel.CRITICAL)
                .toList();
    }

    // ---------- Helper method ----------

    private Station requireStation(String stationId) {
        return monitoringService.getStation(stationId);
    }
}
