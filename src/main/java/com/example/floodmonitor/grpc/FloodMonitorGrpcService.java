package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.v1.FloodMonitorServiceGrpc;
import com.example.floodmonitor.grpc.v1.GetLatestMeasurementRequest;
import com.example.floodmonitor.grpc.v1.GetStationRequest;
import com.example.floodmonitor.grpc.v1.ListAlertsRequest;
import com.example.floodmonitor.grpc.v1.ListAlertsResponse;
import com.example.floodmonitor.grpc.v1.ListMeasurementsRequest;
import com.example.floodmonitor.grpc.v1.ListMeasurementsResponse;
import com.example.floodmonitor.grpc.v1.ListStationsRequest;
import com.example.floodmonitor.grpc.v1.ListStationsResponse;
import com.example.floodmonitor.grpc.v1.Measurement;
import com.example.floodmonitor.grpc.v1.Station;
import com.example.floodmonitor.grpc.v1.SubscribeMeasurementsRequest;
import com.example.floodmonitor.model.WarningLevel;
import com.example.floodmonitor.service.MeasurementFeed;
import com.example.floodmonitor.service.MonitoringService;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * gRPC endpoints. Reads requests, delegates to the MonitoringService and converts the
 * result. Exceptions are handled by the {@link GrpcExceptionInterceptor}.
 */
@Component
public class FloodMonitorGrpcService extends FloodMonitorServiceGrpc.FloodMonitorServiceImplBase {

    private final MonitoringService monitoringService;
    private final int queueCapacity;
    private final Set<MeasurementStream> streams = ConcurrentHashMap.newKeySet();

    public FloodMonitorGrpcService(MonitoringService monitoringService,
                                   @Value("${grpc.subscription.queue-capacity:32}") int queueCapacity) {
        this.monitoringService = monitoringService;
        this.queueCapacity = queueCapacity;
    }

    @Override
    public void listStations(ListStationsRequest request, StreamObserver<ListStationsResponse> observer) {
        ListStationsResponse.Builder response = ListStationsResponse.newBuilder();
        monitoringService.findStations(
                        request.hasRiver() ? request.getRiver() : null,
                        request.hasIsActive() ? request.getIsActive() : null,
                        request.hasWarningLevel() ? FloodMonitorMapper.toDomain(request.getWarningLevel()) : null)
                .forEach(s -> response.addStations(FloodMonitorMapper.toProto(s)));
        reply(observer, response.build());
    }

    @Override
    public void getStation(GetStationRequest request, StreamObserver<Station> observer) {
        reply(observer, FloodMonitorMapper.toProto(monitoringService.getStation(request.getStationId())));
    }

    @Override
    public void getLatestMeasurement(GetLatestMeasurementRequest request, StreamObserver<Measurement> observer) {
        reply(observer, FloodMonitorMapper.toProto(
                monitoringService.getLatestMeasurement(request.getStationId())));
    }

    @Override
    public void listMeasurements(ListMeasurementsRequest request,
                                 StreamObserver<ListMeasurementsResponse> observer) {
        ListMeasurementsResponse.Builder response = ListMeasurementsResponse.newBuilder();
        monitoringService.findMeasurements(
                        request.getStationId(),
                        request.hasFromTime() ? FloodMonitorMapper.toDomain(request.getFromTime()) : null,
                        request.hasToTime() ? FloodMonitorMapper.toDomain(request.getToTime()) : null,
                        request.hasWarningLevel() ? FloodMonitorMapper.toDomain(request.getWarningLevel()) : null,
                        request.hasLimit() ? request.getLimit() : MonitoringService.DEFAULT_LIMIT)
                .forEach(m -> response.addMeasurements(FloodMonitorMapper.toProto(m)));
        reply(observer, response.build());
    }

    @Override
    public void listAlerts(ListAlertsRequest request, StreamObserver<ListAlertsResponse> observer) {
        ListAlertsResponse.Builder response = ListAlertsResponse.newBuilder();
        monitoringService.findAlerts(
                        request.hasRiver() ? request.getRiver() : null,
                        request.hasWarningLevel() ? FloodMonitorMapper.toDomain(request.getWarningLevel()) : null)
                .forEach(m -> response.addAlerts(FloodMonitorMapper.toProto(m)));
        reply(observer, response.build());
    }

    @Override
    public void subscribeMeasurements(SubscribeMeasurementsRequest request,
                                      StreamObserver<Measurement> observer) {
        WarningLevel level = request.hasWarningLevel()
                ? FloodMonitorMapper.toDomain(request.getWarningLevel()) : null;
        // Validate before registering
        monitoringService.getStation(request.getStationId());

        AtomicReference<MeasurementFeed.Subscription> subscription = new AtomicReference<>();
        AtomicReference<MeasurementStream> self = new AtomicReference<>();
        MeasurementStream stream = new MeasurementStream(
                (ServerCallStreamObserver<Measurement>) observer, queueCapacity, () -> {
                    streams.remove(self.get());
                    MeasurementFeed.Subscription s = subscription.get();
                    if (s != null) s.close();
                });
        self.set(stream);
        streams.add(stream);
        subscription.set(monitoringService.subscribe(request.getStationId(), level,
                m -> stream.offer(FloodMonitorMapper.toProto(m))));
        // If the stream ended during registration, its subscription was not known yet and must be closed here
        if (!streams.contains(stream)) {
            subscription.get().close();
        }
    }

    /** Ends all subscriptions in an orderly way, e.g. on shutdown. */
    void closeAllStreams(Status status) {
        streams.forEach(s -> s.fail(status));
    }

    private static <T> void reply(StreamObserver<T> observer, T response) {
        observer.onNext(response);
        observer.onCompleted();
    }
}
