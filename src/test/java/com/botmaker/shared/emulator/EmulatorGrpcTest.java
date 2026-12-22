// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.android.emulator.control.SnapshotFilter;
import com.android.emulator.control.SnapshotList;
import com.android.emulator.control.SnapshotPackage;
import com.android.emulator.control.SnapshotServiceGrpc;
import com.botmaker.shared.emulator.EmulatorGrpc.SnapshotState;
import io.grpc.InsecureServerCredentials;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import io.grpc.okhttp.OkHttpServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The client against a server that asks for a token, as an emulator started with {@code -grpc-use-token} does. */
class EmulatorGrpcTest {

    private Server emulator;

    @BeforeEach
    void start() throws IOException {
        emulator = OkHttpServerBuilder.forPort(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
                        InsecureServerCredentials.create())
                .addService(new Snapshots()).intercept(new AsksFor("Bearer right")).build().start();
    }

    @AfterEach
    void stop() {
        emulator.shutdownNow();
    }

    @Test
    void everyCallCarriesTheEmulatorsToken() {
        try (EmulatorGrpc client = EmulatorGrpc.open(emulator.getPort(), () -> Optional.of("right"))) {
            assertEquals(SnapshotState.MISSING, client.snapshot("ready"));
            assertTrue(client.save("ready"));
            assertTrue(client.delete("ready"));
        }
    }

    @Test
    void anotherTokenOrNoneIsAnEmulatorThatDoesNotAnswer() {
        for (Optional<String> token : List.of(Optional.of("wrong"), Optional.<String>empty())) {
            try (EmulatorGrpc client = EmulatorGrpc.open(emulator.getPort(), () -> token)) {
                assertEquals(SnapshotState.UNREACHABLE, client.snapshot("ready"));
                assertFalse(client.save("ready"));
                assertFalse(client.delete("ready"));
            }
        }
    }

    private static final class Snapshots extends SnapshotServiceGrpc.SnapshotServiceImplBase {

        @Override
        public void listSnapshots(SnapshotFilter filter, StreamObserver<SnapshotList> answer) {
            answer.onNext(SnapshotList.getDefaultInstance());
            answer.onCompleted();
        }

        @Override
        public void saveSnapshot(SnapshotPackage wanted, StreamObserver<SnapshotPackage> answer) {
            done(wanted, answer);
        }

        @Override
        public void deleteSnapshot(SnapshotPackage wanted, StreamObserver<SnapshotPackage> answer) {
            done(wanted, answer);
        }

        private static void done(SnapshotPackage wanted, StreamObserver<SnapshotPackage> answer) {
            answer.onNext(wanted.toBuilder().setSuccess(true).build());
            answer.onCompleted();
        }
    }

    private record AsksFor(String authorization) implements ServerInterceptor {

        private static final Metadata.Key<String> AUTHORIZATION =
                Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

        @Override
        public <Q, A> ServerCall.Listener<Q> interceptCall(ServerCall<Q, A> call, Metadata headers,
                                                           ServerCallHandler<Q, A> next) {
            if (authorization.equals(headers.get(AUTHORIZATION))) return next.startCall(call, headers);
            call.close(Status.UNAUTHENTICATED, new Metadata());
            return new ServerCall.Listener<>() {};
        }
    }
}
