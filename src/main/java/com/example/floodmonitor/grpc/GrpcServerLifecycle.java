package com.example.floodmonitor.grpc;

import io.grpc.InsecureServerCredentials;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

/** Starts and stops the gRPC server together with the Spring application. */
@Component
@ConditionalOnProperty(name = "grpc.server.enabled", havingValue = "true", matchIfMissing = true)
public class GrpcServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(GrpcServerLifecycle.class);

    private final FloodMonitorGrpcService service;
    private final GrpcExceptionInterceptor exceptionInterceptor;
    private final String address;
    private final int port;
    private volatile Server server;

    public GrpcServerLifecycle(FloodMonitorGrpcService service,
                               GrpcExceptionInterceptor exceptionInterceptor,
                               @Value("${grpc.server.address:127.0.0.1}") String address,
                               @Value("${grpc.server.port:9090}") int port) {
        this.service = service;
        this.exceptionInterceptor = exceptionInterceptor;
        this.address = address;
        this.port = port;
    }

    @Override
    public void start() {
        try {
            server = NettyServerBuilder
                    .forAddress(new InetSocketAddress(address, port), InsecureServerCredentials.create())
                    .addService(ServerInterceptors.intercept(service, exceptionInterceptor))
                    .addService(ProtoReflectionServiceV1.newInstance())
                    // Detects clients that disappeared without closing the connection
                    .keepAliveTime(30, TimeUnit.SECONDS)
                    .build()
                    .start();
        } catch (IOException e) {
            throw new UncheckedIOException("gRPC-Server konnte nicht auf " + address + ":" + port + " starten", e);
        }
        log.info("gRPC-Server läuft auf {}:{}", address, server.getPort());
    }

    @Override
    public void stop() {
        Server s = server;
        if (s == null) return;
        // Accept no new calls
        s.shutdown();
        service.closeAllStreams(Status.UNAVAILABLE.withDescription("Der Server wird beendet"));
        try {
            if (!s.awaitTermination(5, TimeUnit.SECONDS)) {
                s.shutdownNow();
            }
        } catch (InterruptedException e) {
            s.shutdownNow();
            Thread.currentThread().interrupt();
        }
        server = null;
    }

    @Override
    public boolean isRunning() {
        return server != null;
    }
}
