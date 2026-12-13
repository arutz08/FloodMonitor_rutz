package com.example.floodmonitor.model;

import java.time.Instant;

/**
 * Messung einer Station. Wasserstand in Metern, die gRPC-Schnittstelle rechnet
 * erst im Mapper in Zentimeter um.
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
