package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.v1.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.v1.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.v1.GetStationRequest;
import com.example.floodmonitor.grpc.v1.ListAlertsRequest;
import com.example.floodmonitor.grpc.v1.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.v1.ListStationsRequest;
import com.example.floodmonitor.grpc.v1.Measurement;
import com.example.floodmonitor.grpc.v1.Station;
import com.example.floodmonitor.grpc.v1.SubscribeMeasurementsRequest;
import com.example.floodmonitor.grpc.v1.WarningLevel;
import com.example.floodmonitor.model.Location;
import com.example.floodmonitor.model.StationStatus;
import com.example.floodmonitor.repository.MeasurementRepository;
import com.example.floodmonitor.repository.StationRepository;
import com.example.floodmonitor.service.MeasurementFeed;
import com.example.floodmonitor.service.MonitoringService;
import com.example.floodmonitor.service.SimulationService;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doThrow;

/**
 * Ruft den Service über generierte Stubs und einen In-Process-Server auf. Daten und Uhr
 * sind fest vorgegeben, der Simulator läuft nur auf ausdrücklichen Aufruf.
 */
@SpringBootTest
@ActiveProfiles("test")
class FloodMonitorGrpcIntegrationTest {

    private static final Instant T0 = Instant.parse("2026-05-01T08:00:00Z");
    private static final Instant NOW = T0.plus(Duration.ofHours(4));
    private static final int QUEUE_CAPACITY = 32;

    @TestConfiguration
    static class ClockTestConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(NOW);
        }
    }

    @Autowired private FloodMonitorGrpcService grpcService;
    @Autowired private GrpcExceptionInterceptor exceptionInterceptor;
    @Autowired private StationRepository stationRepository;
    @Autowired private MeasurementRepository measurementRepository;
    @Autowired private MeasurementFeed feed;
    @Autowired private SimulationService simulationService;
    @Autowired private MutableClock clock;
    @SpyBean private MonitoringService monitoringService;

    private final DelayInterceptor delay = new DelayInterceptor();
    private Server server;
    private ManagedChannel channel;
    private FloodMonitorServiceGrpc.FloodMonitorServiceBlockingStub stub;
    private FloodMonitorServiceGrpc.FloodMonitorServiceStub asyncStub;

    /**
     * Station 1 (Donau, aktiv): 5 stündliche Messungen von 08:00 bis 12:00 Uhr.
     * Station 2 (Donau, aktiv): eine kritische Messung um 12:00 Uhr.
     * Station 3 (Mur, deaktiviert): keine Messung.
     */
    @BeforeEach
    void setUp() throws Exception {
        clock.set(NOW);
        stationRepository.deleteAll();
        measurementRepository.deleteAll();
        station("1", "Donau", StationStatus.ACTIVE);
        station("2", "Donau", StationStatus.ACTIVE);
        station("3", "Mur", StationStatus.DISABLED);

        double[] levels = {1.0, 2.0, 3.2, 4.8, 1.5};
        for (int i = 0; i < levels.length; i++) {
            feed.record(measurement("1", T0.plus(Duration.ofHours(i)), levels[i]));
        }
        feed.record(measurement("2", NOW, 5.0));

        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name)
                .addService(ServerInterceptors.intercept(grpcService, exceptionInterceptor, delay))
                .build().start();
        channel = InProcessChannelBuilder.forName(name).build();
        stub = FloodMonitorServiceGrpc.newBlockingStub(channel);
        asyncStub = FloodMonitorServiceGrpc.newStub(channel);
    }

    @AfterEach
    void tearDown() throws Exception {
        channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        await().until(() -> feed.subscriptionCount() == 0);
    }

    // ---------- Stationen ----------

    // 1. Alle Stationen
    @Test
    void listStations_returnsAll() {
        assertThat(stationIds(ListStationsRequest.getDefaultInstance())).containsExactly("1", "2", "3");
    }

    // 2. Existierende Station
    @Test
    void getStation_existing() {
        Station s = stub.getStation(GetStationRequest.newBuilder().setStationId("1").build());
        assertThat(s.getRiver()).isEqualTo("Donau");
        assertThat(s.getIsActive()).isTrue();
        assertThat(s.getLocation().getLatitude()).isEqualTo(48.2);
        assertThat(s.getNormalWaterLevel()).isEqualTo(150.0);
        assertThat(s.getWarningWaterLevel()).isEqualTo(300.0);
        assertThat(s.getCriticalWaterLevel()).isEqualTo(450.0);
    }

    // 3. Unbekannte und fehlende Station
    @Test
    void getStation_unknown() {
        assertStatus(Status.Code.NOT_FOUND,
                () -> stub.getStation(GetStationRequest.newBuilder().setStationId("999").build()));
    }

    @Test
    void getStation_missingId() {
        assertStatus(Status.Code.INVALID_ARGUMENT,
                () -> stub.getStation(GetStationRequest.getDefaultInstance()));
    }

    // 7. Weggelassener Filter ist etwas anderes als isActive = false
    @Test
    void listStations_distinguishesOmittedIsActiveFromFalse() {
        assertThat(stationIds(ListStationsRequest.getDefaultInstance())).hasSize(3);
        assertThat(stationIds(ListStationsRequest.newBuilder().setIsActive(false).build())).containsExactly("3");
        assertThat(stationIds(ListStationsRequest.newBuilder().setIsActive(true).build()))
                .containsExactly("1", "2");
    }

    @Test
    void listStations_filtersByRiverAndWarningLevel() {
        assertThat(stationIds(ListStationsRequest.newBuilder().setRiver("donau").build()))
                .containsExactly("1", "2");
        assertThat(stationIds(ListStationsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL).build())).containsExactly("2");
        assertThat(stationIds(ListStationsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_UNKNOWN).build())).containsExactly("3");
    }

    @Test
    void listStations_rejectsInvalidFilters() {
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> stub.listStations(
                ListStationsRequest.newBuilder().setRiver(" ").build()));
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> stub.listStations(ListStationsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_UNSPECIFIED).build()));
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> stub.listStations(
                ListStationsRequest.newBuilder().setWarningLevelValue(99).build()));
    }

    // ---------- Messungen ----------

    // 4. Aktuellster Messwert
    @Test
    void getLatestMeasurement() {
        Measurement m = latest("1");
        assertThat(m.getStationId()).isEqualTo("1");
        assertThat(m.getWaterLevel()).isEqualTo(150.0);
        assertThat(FloodMonitorMapper.toDomain(m.getTimestamp())).isEqualTo(NOW);
    }

    @Test
    void getLatestMeasurement_withoutMeasurement() {
        assertStatus(Status.Code.NOT_FOUND, () -> latest("3"));
    }

    // 5. Zeitraum, beide Grenzen inklusive
    @Test
    void listMeasurements_filtersByPeriod() {
        assertThat(levels(history().setFromTime(FloodMonitorMapper.toProto(T0.plus(Duration.ofHours(1))))
                .setToTime(FloodMonitorMapper.toProto(T0.plus(Duration.ofHours(3))))))
                .containsExactly(200.0, 320.0, 480.0);
    }

    // 6. from nach to
    @Test
    void listMeasurements_rejectsFromAfterTo() {
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> levels(history()
                .setFromTime(FloodMonitorMapper.toProto(NOW)).setToTime(FloodMonitorMapper.toProto(T0))));
    }

    @Test
    void listMeasurements_filtersByWarningLevel() {
        assertThat(levels(history().setWarningLevel(WarningLevel.WARNING_LEVEL_WARNING)))
                .containsExactly(320.0);
    }

    // 9. Standardlimit und erlaubter Bereich
    @Test
    void listMeasurements_appliesDefaultLimitAndReturnsNewest() {
        for (int i = 1; i <= 120; i++) {
            feed.record(measurement("1", NOW.plusSeconds(i), i / 100.0));
        }
        assertThat(levels(history())).hasSize(100).startsWith(21.0).endsWith(120.0);
        assertThat(levels(history().setLimit(1000))).hasSize(125);
        assertThat(levels(history().setLimit(1))).containsExactly(120.0);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 1001})
    void listMeasurements_rejectsLimitOutsideRange(int limit) {
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> levels(history().setLimit(limit)));
    }

    // 10. Keine Treffer sind kein Fehler
    @Test
    void listMeasurements_emptyWhenNothingMatches() {
        assertThat(levels(history().setFromTime(FloodMonitorMapper.toProto(NOW.plusSeconds(1))))).isEmpty();
    }

    // ---------- Warnstufen und Warnungen ----------

    // 8. Warnstufen inklusive Grenzwerte, über die Schnittstelle geprüft
    @ParameterizedTest
    @CsvSource({
            "2.99, 0.0,  WARNING_LEVEL_NORMAL",
            "3.0,  0.0,  WARNING_LEVEL_WARNING",
            "4.49, 0.0,  WARNING_LEVEL_WARNING",
            "4.5,  0.0,  WARNING_LEVEL_CRITICAL",
            // Zusatzregel: ab 15 mm/h Regen gilt WARNING schon ab 80 % des Warnwerts
            "2.5,  15.0, WARNING_LEVEL_WARNING",
            "2.5,  14.9, WARNING_LEVEL_NORMAL",
            "2.39, 15.0, WARNING_LEVEL_NORMAL"
    })
    void warningLevel_boundaries(double level, double rain, WarningLevel expected) {
        feed.record(new com.example.floodmonitor.model.Measurement("1", NOW, level, 10.0, 12.0, 20.0, rain, 80.0,
                StationStatus.ACTIVE, com.example.floodmonitor.model.WarningLevel.NORMAL));
        assertThat(stub.getStation(GetStationRequest.newBuilder().setStationId("1").build()).getWarningLevel())
                .isEqualTo(expected);
    }

    @Test
    void listAlerts_returnsLatestMeasurementOfWarnedStations() {
        assertThat(alerts(ListAlertsRequest.getDefaultInstance())).singleElement().satisfies(m -> {
            assertThat(m.getStationId()).isEqualTo("2");
            assertThat(m.getWarningLevel()).isEqualTo(WarningLevel.WARNING_LEVEL_CRITICAL);
        });
        assertThat(alerts(ListAlertsRequest.newBuilder().setRiver("Mur").build())).isEmpty();
        assertThat(alerts(ListAlertsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_WARNING).build())).isEmpty();
    }

    @Test
    void listAlerts_rejectsLevelThatIsNoAlert() {
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> alerts(ListAlertsRequest.newBuilder()
                .setWarningLevel(WarningLevel.WARNING_LEVEL_NORMAL).build()));
    }

    // Veraltet ist eine Messung, die älter als 3 Intervalle ist (im Testprofil 3 Stunden)
    @Test
    void listAlerts_ignoresOutdatedMeasurement() {
        clock.advance(Duration.ofHours(3));
        assertThat(alerts(ListAlertsRequest.getDefaultInstance())).hasSize(1);
        clock.advance(Duration.ofMillis(1));
        assertThat(alerts(ListAlertsRequest.getDefaultInstance())).isEmpty();
    }

    // ---------- Streaming ----------

    // 11. Mehrere neue Messungen, keine historischen
    @Test
    void subscribe_deliversOnlyNewMeasurementsInOrder() {
        Recorder recorder = subscribe(subscription("1"));
        feed.record(measurement("1", NOW.plusSeconds(1), 1.1));
        feed.record(measurement("1", NOW.plusSeconds(2), 1.2));
        feed.record(measurement("1", NOW.plusSeconds(3), 1.3));
        await().untilAsserted(() -> assertThat(recorder.levels()).containsExactly(110.0, 120.0, 130.0));
    }

    @Test
    void subscribe_allClientsShareOneSimulation() {
        Recorder a = subscribe(subscription("1"));
        Recorder b = subscribe(subscription("1"));
        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofSeconds(10));
            simulationService.simulateStep();
        }
        await().until(() -> a.values.size() == 3 && b.values.size() == 3);
        assertThat(a.values).isEqualTo(b.values);
        assertThat(measurementRepository.findByStationId("1")).hasSize(5 + 3);
    }

    @Test
    void subscribe_staysOpenWhileStationIsDisabled() {
        Recorder recorder = subscribe(subscription("1"));
        simulationService.setStatus("1", StationStatus.DISABLED);
        simulationService.simulateStep();
        simulationService.setStatus("1", StationStatus.ACTIVE);
        simulationService.simulateStep();
        await().until(() -> recorder.values.size() == 1);
        assertThat(recorder.error).isNull();
        assertThat(feed.subscriptionCount()).isEqualTo(1);
    }

    // 12. Andere Stationen und Warnstufen werden ausgefiltert
    @Test
    void subscribe_excludesOtherStationsAndLevels() {
        Recorder recorder = subscribe(subscription("1")
                .setWarningLevel(WarningLevel.WARNING_LEVEL_CRITICAL));
        feed.record(measurement("2", NOW.plusSeconds(1), 5.1));   // andere Station
        feed.record(measurement("1", NOW.plusSeconds(2), 1.0));   // andere Warnstufe
        feed.record(measurement("1", NOW.plusSeconds(3), 4.9));
        await().until(() -> !recorder.values.isEmpty());
        assertThat(recorder.levels()).containsExactly(490.0);
    }

    @Test
    void subscribe_validatesRequest() {
        assertStatus(Status.Code.INVALID_ARGUMENT,
                () -> stub.subscribeMeasurements(subscription("").build()).next());
        assertStatus(Status.Code.NOT_FOUND,
                () -> stub.subscribeMeasurements(subscription("999").build()).next());
        assertStatus(Status.Code.INVALID_ARGUMENT, () -> stub.subscribeMeasurements(
                subscription("1").setWarningLevelValue(99).build()).next());
        assertThat(feed.subscriptionCount()).isZero();
    }

    // 13. Abbruch durch den Client entfernt das Abonnement
    @Test
    void subscribe_isRemovedAfterClientCancellation() {
        Recorder recorder = subscribe(subscription("1"));
        Recorder other = subscribe(subscription("1"));

        recorder.call.cancel("Test", null);

        await().until(() -> feed.subscriptionCount() == 1);
        feed.record(measurement("1", NOW.plusSeconds(1), 1.1));
        await().until(() -> other.values.size() == 1);
        assertThat(recorder.values).isEmpty();
        assertThat(recorder.code()).isEqualTo(Status.Code.CANCELLED);
    }

    @Test
    void subscribe_isRemovedAfterDeadline() {
        Recorder recorder = new Recorder(true);
        asyncStub.withDeadlineAfter(300, TimeUnit.MILLISECONDS)
                .subscribeMeasurements(subscription("1").build(), recorder);
        await().until(() -> recorder.error != null);
        assertThat(recorder.code()).isEqualTo(Status.Code.DEADLINE_EXCEEDED);
        await().until(() -> feed.subscriptionCount() == 0);
    }

    @Test
    void subscribe_endsSlowClientWithoutAffectingOthers() {
        Recorder slow = new Recorder(false);   // fordert keine Nachrichten an
        asyncStub.subscribeMeasurements(subscription("1").build(), slow);
        await().until(() -> feed.subscriptionCount() == 1);
        Recorder fast = subscribe(subscription("1"));

        for (int i = 1; i <= QUEUE_CAPACITY; i++) {
            feed.record(measurement("1", NOW.plusSeconds(i), 1.0));
            int expected = i;
            await().until(() -> fast.values.size() == expected);
        }
        assertThat(feed.subscriptionCount()).isEqualTo(2);      // genau voll ist noch erlaubt

        feed.record(measurement("1", NOW.plusSeconds(100), 1.0));

        await().until(() -> slow.error != null);
        assertThat(slow.code()).isEqualTo(Status.Code.RESOURCE_EXHAUSTED);
        assertThat(feed.subscriptionCount()).isEqualTo(1);
        await().until(() -> fast.values.size() == QUEUE_CAPACITY + 1);
    }

    @Test
    void subscribe_endsWithUnavailableOnServerShutdown() {
        Recorder recorder = subscribe(subscription("1"));
        grpcService.closeAllStreams(Status.UNAVAILABLE);
        await().until(() -> recorder.error != null);
        assertThat(recorder.code()).isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(feed.subscriptionCount()).isZero();
    }

    // ---------- Deadline und interne Fehler ----------

    // 14. Absichtlich verzögerter Aufruf
    @Test
    void unaryCall_exceedsDeadline() {
        delay.millis = 1000;
        assertStatus(Status.Code.DEADLINE_EXCEEDED, () -> stub.withDeadlineAfter(100, TimeUnit.MILLISECONDS)
                .listStations(ListStationsRequest.getDefaultInstance()));
    }

    @Test
    void unexpectedError_becomesInternalWithoutDetails() {
        doThrow(new IllegalStateException("geheimes Detail")).when(monitoringService).getStation("1");
        StatusRuntimeException e = assertStatus(Status.Code.INTERNAL,
                () -> stub.getStation(GetStationRequest.newBuilder().setStationId("1").build()));
        assertThat(e.getMessage()).doesNotContain("geheim").doesNotContain("IllegalState");
    }

    // ---------- Hilfsmethoden ----------

    private void station(String id, String river, StationStatus status) {
        com.example.floodmonitor.model.Station s = new com.example.floodmonitor.model.Station();
        s.setId(id);
        s.setStationName("Station " + id);
        s.setRiver(river);
        s.setStatus(status);
        s.setLocation(new Location(48.2, 16.4));
        stationRepository.save(s);
    }

    private static com.example.floodmonitor.model.Measurement measurement(String id, Instant time, double level) {
        var warning = level >= 4.5 ? com.example.floodmonitor.model.WarningLevel.CRITICAL
                : level >= 3.0 ? com.example.floodmonitor.model.WarningLevel.WARNING
                : com.example.floodmonitor.model.WarningLevel.NORMAL;
        return new com.example.floodmonitor.model.Measurement(
                id, time, level, 10.0, 12.0, 20.0, 0.0, 80.0, StationStatus.ACTIVE, warning);
    }

    private List<String> stationIds(ListStationsRequest request) {
        return stub.listStations(request).getStationsList().stream().map(Station::getId).toList();
    }

    private Measurement latest(String id) {
        return stub.getLatestMeasurement(GetLatestMeasurementRequest.newBuilder().setStationId(id).build());
    }

    private static ListMeasurementsRequest.Builder history() {
        return ListMeasurementsRequest.newBuilder().setStationId("1");
    }

    private List<Double> levels(ListMeasurementsRequest.Builder request) {
        return stub.listMeasurements(request.build()).getMeasurementsList().stream()
                .map(Measurement::getWaterLevel).toList();
    }

    private List<Measurement> alerts(ListAlertsRequest request) {
        return stub.listAlerts(request).getAlertsList();
    }

    private static SubscribeMeasurementsRequest.Builder subscription(String id) {
        return SubscribeMeasurementsRequest.newBuilder().setStationId(id);
    }

    /** Startet ein Abonnement und wartet, bis es am Server registriert ist. */
    private Recorder subscribe(SubscribeMeasurementsRequest.Builder request) {
        int before = feed.subscriptionCount();
        Recorder recorder = new Recorder(true);
        asyncStub.subscribeMeasurements(request.build(), recorder);
        await().until(() -> feed.subscriptionCount() == before + 1);
        return recorder;
    }

    private static StatusRuntimeException assertStatus(Status.Code expected, ThrowingCallable call) {
        StatusRuntimeException e = catchThrowableOfType(call, StatusRuntimeException.class);
        assertThat(e).isNotNull();
        assertThat(e.getStatus().getCode()).isEqualTo(expected);
        return e;
    }

    /** Zeichnet einen Stream auf. Ohne autoRead verhält er sich wie ein blockierter Client. */
    private static class Recorder implements ClientResponseObserver<SubscribeMeasurementsRequest, Measurement> {
        final List<Measurement> values = new CopyOnWriteArrayList<>();
        final boolean autoRead;
        volatile Throwable error;
        volatile ClientCallStreamObserver<SubscribeMeasurementsRequest> call;

        Recorder(boolean autoRead) { this.autoRead = autoRead; }

        @Override
        public void beforeStart(ClientCallStreamObserver<SubscribeMeasurementsRequest> requestStream) {
            call = requestStream;
            if (!autoRead) requestStream.disableAutoRequestWithInitial(0);
        }

        @Override public void onNext(Measurement m) { values.add(m); }
        @Override public void onError(Throwable t) { error = t; }
        @Override public void onCompleted() { }

        List<Double> levels() { return values.stream().map(Measurement::getWaterLevel).toList(); }
        Status.Code code() { return Status.fromThrowable(error).getCode(); }
    }

    /** Verzögert Aufrufe, um Deadlines gezielt ablaufen zu lassen. */
    private static class DelayInterceptor implements ServerInterceptor {
        volatile long millis;

        @Override
        public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
                ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
            if (millis > 0) {
                try {
                    Thread.sleep(millis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return next.startCall(call, headers);
        }
    }
}
