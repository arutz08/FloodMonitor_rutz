package com.example.floodmonitor.model;

import java.time.Instant;

/**
 * Measurement of a station. The water level is in meters, the gRPC interface
 * converts it to centimeters in the mapper.
 */
public record Measurement(
        String stationId,
        Instant timestamp,
        double waterLevel,
        double waterTemperature,
        double airTemperature,
        double waterFlow,
        double precipitation,
        double batteryLevel,
        StationStatus status,
        WarningLevel warningLevel
) {
    public Measurement withWarningLevel(WarningLevel level) {
        return new Measurement(stationId, timestamp, waterLevel, waterTemperature, airTemperature,
                waterFlow, precipitation, batteryLevel, status, level);
    }
}
