package com.example.floodmonitor.grpc;

import com.example.floodmonitor.exception.InvalidInputException;
import com.example.floodmonitor.grpc.v1.Location;
import com.example.floodmonitor.grpc.v1.Measurement;
import com.example.floodmonitor.grpc.v1.Station;
import com.example.floodmonitor.grpc.v1.StationStatus;
import com.example.floodmonitor.grpc.v1.WarningLevel;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.Timestamps;

import java.time.Instant;

/**
 * Converts between domain and Protobuf classes. This is the only class that converts between both.
 * Domain classes are fully qualified because they share their names with the Protobuf classes.
 */
final class FloodMonitorMapper {

    private FloodMonitorMapper() {}

    // ---------- Domain -> Protobuf ----------

    static Station toProto(com.example.floodmonitor.model.Station s) {
        Station.Builder b = Station.newBuilder()
                .setId(s.getId())
                .setName(orEmpty(s.getStationName()))
                .setRiver(orEmpty(s.getRiver()))
                .setNormalWaterLevel(metersToCm(s.getNormalWaterLevel()))
                .setWarningWaterLevel(metersToCm(s.getWarningThreshold()))
                .setCriticalWaterLevel(metersToCm(s.getCriticalThreshold()))
                .setIsActive(s.getStatus() == com.example.floodmonitor.model.StationStatus.ACTIVE)
                .setStatus(toProto(s.getStatus()))
                .setWarningLevel(toProto(s.getWarningLevel()));
        if (s.getLocation() != null) {
            b.setLocation(Location.newBuilder()
                    .setLatitude(s.getLocation().latitude())
                    .setLongitude(s.getLocation().longitude()));
        }
        return b.build();
    }

    static Measurement toProto(com.example.floodmonitor.model.Measurement m) {
        return Measurement.newBuilder()
                .setStationId(m.stationId())
                .setTimestamp(toProto(m.timestamp()))
                .setWaterLevel(metersToCm(m.waterLevel()))
                .setFlowRate(m.waterFlow())
                .setRainfall(m.precipitation())
                .setTemperature(m.airTemperature())
                .setBatteryLevel(m.batteryLevel())
                .setStatus(toProto(m.status()))
                .setWarningLevel(toProto(m.warningLevel()))
                .setWaterTemperature(m.waterTemperature())
                .build();
    }

    static Timestamp toProto(Instant t) {
        return Timestamp.newBuilder().setSeconds(t.getEpochSecond()).setNanos(t.getNano()).build();
    }

    static WarningLevel toProto(com.example.floodmonitor.model.WarningLevel level) {
        return switch (level) {
            case NORMAL -> WarningLevel.WARNING_LEVEL_NORMAL;
            case WARNING -> WarningLevel.WARNING_LEVEL_WARNING;
            case CRITICAL -> WarningLevel.WARNING_LEVEL_CRITICAL;
            case UNKNOWN -> WarningLevel.WARNING_LEVEL_UNKNOWN;
        };
    }

    static StationStatus toProto(com.example.floodmonitor.model.StationStatus status) {
        return switch (status) {
            case ACTIVE -> StationStatus.STATION_STATUS_ONLINE;
            case MAINTENANCE -> StationStatus.STATION_STATUS_MAINTENANCE;
            case DISABLED, FAILED -> StationStatus.STATION_STATUS_OFFLINE;
        };
    }

    // ---------- Protobuf -> Domain (filter values only) ----------

    static com.example.floodmonitor.model.WarningLevel toDomain(WarningLevel level) {
        return switch (level) {
            case WARNING_LEVEL_NORMAL -> com.example.floodmonitor.model.WarningLevel.NORMAL;
            case WARNING_LEVEL_WARNING -> com.example.floodmonitor.model.WarningLevel.WARNING;
            case WARNING_LEVEL_CRITICAL -> com.example.floodmonitor.model.WarningLevel.CRITICAL;
            case WARNING_LEVEL_UNKNOWN -> com.example.floodmonitor.model.WarningLevel.UNKNOWN;
            case WARNING_LEVEL_UNSPECIFIED, UNRECOGNIZED ->
                    throw new InvalidInputException("Ungültiger Wert für den Filter warning_level");
        };
    }

    static Instant toDomain(Timestamp t) {
        if (!Timestamps.isValid(t)) {
            throw new InvalidInputException("Ungültiger Zeitstempel");
        }
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    // ---------- Helper methods ----------

    /** Rounded to 0.1 cm to avoid floating-point errors such as 110.00000000000001. */
    private static double metersToCm(double meters) {
        return Math.round(meters * 1000.0) / 10.0;
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
