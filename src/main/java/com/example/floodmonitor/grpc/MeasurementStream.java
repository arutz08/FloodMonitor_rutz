package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.v1.Measurement;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;

import java.util.ArrayDeque;
import java.util.Queue;

/**
 * One running SubscribeMeasurements call.
 *
 * <p>StreamObserver is not thread-safe. The simulator thread and the gRPC callbacks
 * therefore only access it through synchronized methods. New values go into a bounded
 * queue and are only sent while the transport is ready. If a new value arrives while
 * the queue is full, the stream ends with RESOURCE_EXHAUSTED.
 */
final class MeasurementStream {

    private final ServerCallStreamObserver<Measurement> observer;
    private final int capacity;
    private final Runnable onClosed;
    private final Queue<Measurement> queue = new ArrayDeque<>();
    private boolean terminated;

    /** @param onClosed called exactly once, releases the registration */
    MeasurementStream(ServerCallStreamObserver<Measurement> observer, int capacity, Runnable onClosed) {
        this.observer = observer;
        this.capacity = capacity;
        this.onClosed = onClosed;
        observer.setOnReadyHandler(this::drain);
        // Called on client cancellation, connection loss and expired deadline
        observer.setOnCancelHandler(this::cancelled);
    }

    /** Never waits for the client, not even for a slow one. */
    synchronized void offer(Measurement m) {
        if (terminated) return;
        if (queue.size() >= capacity) {
            fail(Status.RESOURCE_EXHAUSTED.withDescription(
                    "Client liest zu langsam, das Abonnement wurde beendet"));
            return;
        }
        queue.add(m);
        drain();
    }

    synchronized void fail(Status status) {
        if (release()) {
            observer.onError(status.asRuntimeException());
        }
    }

    private synchronized void drain() {
        while (!terminated && !queue.isEmpty() && observer.isReady()) {
            observer.onNext(queue.remove());
        }
    }

    /** The call has already ended, nothing may be sent anymore. */
    private synchronized void cancelled() {
        release();
    }

    private boolean release() {
        if (terminated) return false;
        terminated = true;
        queue.clear();
        onClosed.run();
        return true;
    }
}
