package com.example.floodmonitor.grpc;

import com.example.floodmonitor.exception.InvalidInputException;
import com.example.floodmonitor.exception.ResourceNotFoundException;
import io.grpc.ForwardingServerCall.SimpleForwardingServerCall;
import io.grpc.ForwardingServerCallListener.SimpleForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Central error handling for all RPCs, the counterpart of the GlobalExceptionHandler
 * of the REST interface. Internal details are only logged, never sent to the client.
 */
@Component
public class GrpcExceptionInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(GrpcExceptionInterceptor.class);

    static Status toStatus(Throwable t) {
        if (t instanceof InvalidInputException) {
            return Status.INVALID_ARGUMENT.withDescription(t.getMessage());
        }
        if (t instanceof ResourceNotFoundException) {
            return Status.NOT_FOUND.withDescription(t.getMessage());
        }
        if (t instanceof StatusRuntimeException e) {
            return e.getStatus();
        }
        log.error("Unerwarteter Fehler in einem gRPC-Aufruf", t);
        return Status.INTERNAL.withDescription("Ein interner Serverfehler ist aufgetreten");
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(
            ServerCall<ReqT, RespT> call, Metadata headers, ServerCallHandler<ReqT, RespT> next) {
        CloseOnceCall<ReqT, RespT> guarded = new CloseOnceCall<>(call);
        ServerCall.Listener<ReqT> delegate;
        try {
            delegate = next.startCall(guarded, headers);
        } catch (RuntimeException e) {
            guarded.close(toStatus(e), new Metadata());
            return new ServerCall.Listener<>() {};
        }
        return new SimpleForwardingServerCallListener<>(delegate) {
            @Override public void onMessage(ReqT message) { guard(() -> super.onMessage(message)); }
            // For unary and server-streaming RPCs the service method runs inside onHalfClose
            @Override public void onHalfClose() { guard(super::onHalfClose); }
            @Override public void onReady() { guard(super::onReady); }

            private void guard(Runnable callback) {
                try {
                    callback.run();
                } catch (RuntimeException e) {
                    guarded.close(toStatus(e), new Metadata());
                }
            }
        };
    }

    /** Prevents a second close() if the call had already ended when the error occurred. */
    private static final class CloseOnceCall<ReqT, RespT> extends SimpleForwardingServerCall<ReqT, RespT> {
        private boolean closed;

        private CloseOnceCall(ServerCall<ReqT, RespT> delegate) {
            super(delegate);
        }

        @Override
        public void close(Status status, Metadata trailers) {
            synchronized (this) {
                if (closed) return;
                closed = true;
            }
            super.close(status, trailers);
        }
    }
}
