package com.example.floodmonitor.grpc;

import com.example.floodmonitor.grpc.v1.Measurement;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;

import java.util.ArrayDeque;
import java.util.Queue;

/**
 * Ein laufender SubscribeMeasurements-Aufruf.
 *
 * <p>StreamObserver ist nicht threadsicher. Simulator-Thread und gRPC-Callbacks greifen
 * deshalb nur über synchronisierte Methoden zu. Neue Werte landen in einer begrenzten
 * Warteschlange und werden nur gesendet, solange der Transport bereit ist. Ist die
 * Warteschlange voll, endet der Stream mit RESOURCE_EXHAUSTED.
 */
final class MeasurementStream {

    private final ServerCallStreamObserver<Measurement> observer;
    private final int capacity;
    private final Runnable onClosed;
    private final Queue<Measurement> queue = new ArrayDeque<>();
    private boolean terminated;

    /** @param onClosed wird genau einmal aufgerufen und gibt die Registrierung frei */
    MeasurementStream(ServerCallStreamObserver<Measurement> observer, int capacity, Runnable onClosed) {
        this.observer = observer;
        this.capacity = capacity;
        this.onClosed = onClosed;
        observer.setOnReadyHandler(this::drain);
        // Wird bei Abbruch durch den Client, Verbindungsverlust und abgelaufener Deadline aufgerufen
        observer.setOnCancelHandler(this::cancelled);
    }

    /** Blockiert nie, auch nicht bei langsamen Clients. */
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

    /** Der Aufruf ist schon beendet, es darf nichts mehr gesendet werden. */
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
