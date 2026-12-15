package com.example.floodmonitor.grpc;

import com.example.floodmonitor.exception.InvalidInputException;
import com.example.floodmonitor.grpc.legacy.LegacyMeasurement;
import com.example.floodmonitor.grpc.v1.Measurement;
import com.example.floodmonitor.grpc.v1.StationStatus;
import com.example.floodmonitor.grpc.v1.WarningLevel;
import com.google.protobuf.Timestamp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FloodMonitorMapperTest {

    private static final Instant TIME = Instant.parse("2026-05-01T08:00:00.123456789Z");

    private final com.example.floodmonitor.model.Measurement domain =
            new com.example.floodmonitor.model.Measurement("1", TIME, 1.1, 9.5, 14.3, 13.8, 2.5, 87.0,
                    com.example.floodmonitor.model.StationStatus.ACTIVE,
                    com.example.floodmonitor.model.WarningLevel.WARNING);

    // 15. Timestamps and enums are preserved
    @Test
    void timestamp_keepsNanoseconds() {
        assertThat(FloodMonitorMapper.toDomain(FloodMonitorMapper.toProto(TIME))).isEqualTo(TIME);
    }

    @Test
    void timestamp_beforeEpoch() {
        Instant t = Instant.parse("1969-12-31T23:59:59.5Z");
        assertThat(FloodMonitorMapper.toDomain(FloodMonitorMapper.toProto(t))).isEqualTo(t);
    }

    @Test
    void invalidTimestamp_isRejected() {
        assertThatThrownBy(() -> FloodMonitorMapper.toDomain(Timestamp.newBuilder().setNanos(-1).build()))
                .isInstanceOf(InvalidInputException.class);
    }

    @ParameterizedTest
    @EnumSource(com.example.floodmonitor.model.WarningLevel.class)
    void warningLevel_roundTrip(com.example.floodmonitor.model.WarningLevel level) {
        WarningLevel proto = FloodMonitorMapper.toProto(level);
        assertThat(proto.name()).isEqualTo("WARNING_LEVEL_" + level.name());
        assertThat(FloodMonitorMapper.toDomain(proto)).isEqualTo(level);
    }

    @ParameterizedTest
    @CsvSource({
            "ACTIVE,      STATION_STATUS_ONLINE",
            "MAINTENANCE, STATION_STATUS_MAINTENANCE",
            "DISABLED,    STATION_STATUS_OFFLINE",
            "FAILED,      STATION_STATUS_OFFLINE"
    })
    void stationStatus(com.example.floodmonitor.model.StationStatus status, StationStatus expected) {
        assertThat(FloodMonitorMapper.toProto(status)).isEqualTo(expected);
    }

    @Test
    void measurement_mapsAllFieldsAndConvertsMetersToCm() {
        Measurement m = FloodMonitorMapper.toProto(domain);
        assertThat(m.getStationId()).isEqualTo("1");
        // Without rounding this would be 110.00000000000001
        assertThat(m.getWaterLevel()).isEqualTo(110.0);
        assertThat(m.getFlowRate()).isEqualTo(13.8);
        assertThat(m.getRainfall()).isEqualTo(2.5);
        assertThat(m.getTemperature()).isEqualTo(14.3);
        assertThat(m.getBatteryLevel()).isEqualTo(87.0);
        assertThat(m.getStatus()).isEqualTo(StationStatus.STATION_STATUS_ONLINE);
        assertThat(m.getWarningLevel()).isEqualTo(WarningLevel.WARNING_LEVEL_WARNING);
        assertThat(m.getWaterTemperature()).isEqualTo(9.5);
    }

    // Backward-compatible contract change: water_temperature was added later
    @Test
    void oldClient_canReadNewMessage() throws Exception {
        Measurement current = FloodMonitorMapper.toProto(domain);

        LegacyMeasurement old = LegacyMeasurement.parseFrom(current.toByteArray());

        assertThat(old.getStationId()).isEqualTo("1");
        assertThat(old.getWaterLevel()).isEqualTo(110.0);
        assertThat(old.getWarningLevel()).isEqualTo(WarningLevel.WARNING_LEVEL_WARNING_VALUE);
        // Unknown fields are not lost when the message is passed on
        assertThat(Measurement.parseFrom(old.toByteArray())).isEqualTo(current);
    }

    @Test
    void newClient_canReadOldMessage() throws Exception {
        LegacyMeasurement old = LegacyMeasurement.newBuilder().setStationId("1").setWaterLevel(110.0).build();

        Measurement current = Measurement.parseFrom(old.toByteArray());

        assertThat(current.getWaterLevel()).isEqualTo(110.0);
        assertThat(current.hasWaterTemperature()).isFalse();
    }
}
