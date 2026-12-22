// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import com.android.emulator.control.SnapshotDetails;
import com.android.emulator.control.SnapshotFilter;
import com.android.emulator.control.SnapshotList;
import com.android.emulator.control.SnapshotPackage;
import com.android.emulator.control.SnapshotServiceGrpc;
import com.botmaker.shared.Diag;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.okhttp.OkHttpChannelBuilder;
import io.grpc.stub.MetadataUtils;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The Android emulator's own API, over gRPC on loopback: an emulator started with {@link #arguments} answers it. Its
 * snapshots and VM state go through here, never through console text (2026-12-06, the user's call). The stubs are
 * generated from AOSP's {@code snapshot_service.proto} and {@code emulator_controller.proto} ({@code src/main/proto}).
 *
 * <p>Every call carries the emulator's own token ({@link EmulatorTokens}): who can call this port sees the device's
 * screen and presses on it.
 *
 * <p>Best-effort and never-throws: an emulator that does not answer is {@link SnapshotState#UNREACHABLE}, a save it
 * refused is {@code false}.
 */
public final class EmulatorGrpc implements AutoCloseable {

    /** The emulator's own default gRPC port, which the first console port {@code 5554} goes with. */
    static final int FIRST_GRPC_PORT = 8554;
    private static final Duration ASK = Duration.ofSeconds(30);
    private static final Duration SAVE = Duration.ofMinutes(5);
    /** How long a gRPC server that does not take calls yet is given after Android says it booted. */
    private static final Duration WARM_UP = Duration.ofSeconds(15);
    private static final Duration RETRY = Duration.ofMillis(500);

    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final Supplier<Optional<String>> token;
    private final ManagedChannel channel;

    private EmulatorGrpc(Supplier<Optional<String>> token, ManagedChannel channel) {
        this.token = token;
        this.channel = channel;
    }

    /** A channel to the emulator whose gRPC answers on {@code port} of loopback; nothing is sent yet. */
    public static EmulatorGrpc open(int port) {
        return open(port, () -> EmulatorTokens.of(port));
    }

    /** {@link #open(int)} with the token {@code token} gives, asked at each call. */
    static EmulatorGrpc open(int port, Supplier<Optional<String>> token) {
        return new EmulatorGrpc(token, OkHttpChannelBuilder.forAddress("127.0.0.1", port).usePlaintext().build());
    }

    /**
     * What starts an emulator on console port {@code consolePort} with its gRPC beside it, on loopback and behind a
     * token. {@code -grpc} alone opens it to the whole network with no password (seen 2026-12-22).
     */
    public static List<String> arguments(int consolePort) {
        return List.of("-grpc", Integer.toString(portFor(consolePort)), "-grpc-use-token");
    }

    /** The snapshot calls, each given {@code within} to answer, with the token the emulator has now. */
    private SnapshotServiceGrpc.SnapshotServiceBlockingStub snapshots(Duration within) {
        Metadata headers = new Metadata();
        token.get().ifPresent(secret -> headers.put(AUTHORIZATION, "Bearer " + secret));
        return SnapshotServiceGrpc.newBlockingStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(within.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** The gRPC port an emulator on console port {@code consolePort} takes: {@code 8554} beside {@code 5554}, and so on. */
    public static int portFor(int consolePort) {
        return FIRST_GRPC_PORT + (consolePort - AvdPlatform.FIRST_PORT);
    }

    /** How the snapshot named {@code id} stands in this emulator. */
    public SnapshotState snapshot(String id) {
        long deadline = System.nanoTime() + WARM_UP.toNanos();
        while (true) {
            try {
                SnapshotList list = snapshots(ASK).listSnapshots(
                        SnapshotFilter.newBuilder().setStatusFilter(SnapshotFilter.LoadStatus.All).build());
                return list.getSnapshotsList().stream().filter(s -> s.getSnapshotId().equals(id)).findFirst()
                        .map(EmulatorGrpc::state).orElse(SnapshotState.MISSING);
            } catch (StatusRuntimeException e) {
                // Android may say it has booted a moment before the emulator's gRPC takes calls.
                if (e.getStatus().getCode() == Status.Code.UNAVAILABLE && System.nanoTime() < deadline) {
                    try {
                        Thread.sleep(RETRY);
                        continue;
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                    }
                }
                Diag.log("[Emulator] gRPC ListSnapshots failed: " + e.getStatus().getCode());
                return SnapshotState.UNREACHABLE;
            }
        }
    }

    /** Saves the running device as the snapshot {@code id}; whether the emulator said it did. */
    public boolean save(String id) {
        try {
            SnapshotPackage saved = snapshots(SAVE).saveSnapshot(SnapshotPackage.newBuilder().setSnapshotId(id).build());
            if (!saved.getSuccess()) Diag.log("[Emulator] gRPC SaveSnapshot refused: " + saved.getErr().toStringUtf8());
            return saved.getSuccess();
        } catch (StatusRuntimeException e) {
            Diag.log("[Emulator] gRPC SaveSnapshot failed: " + e.getStatus().getCode());
            return false;
        }
    }

    /** Deletes the snapshot {@code id} from this emulator's AVD; whether the emulator said it did. */
    public boolean delete(String id) {
        try {
            SnapshotPackage deleted = snapshots(ASK).deleteSnapshot(SnapshotPackage.newBuilder().setSnapshotId(id).build());
            if (!deleted.getSuccess()) {
                Diag.log("[Emulator] gRPC DeleteSnapshot refused: " + deleted.getErr().toStringUtf8());
            }
            return deleted.getSuccess();
        } catch (StatusRuntimeException e) {
            Diag.log("[Emulator] gRPC DeleteSnapshot failed: " + e.getStatus().getCode());
            return false;
        }
    }

    private static SnapshotState state(SnapshotDetails details) {
        return switch (details.getStatus()) {
            case Loaded -> SnapshotState.LOADED;
            case Compatible -> SnapshotState.COMPATIBLE;
            case Incompatible -> SnapshotState.INCOMPATIBLE;
            default -> SnapshotState.UNKNOWN;
        };
    }

    @Override
    public void close() {
        channel.shutdownNow();
    }

    /** How one snapshot stands in a running emulator, as its {@code ListSnapshots} says. */
    public enum SnapshotState {
        /** The running device started from it. */
        LOADED("loaded", "loaded"),
        /** The emulator could load it, but the running device did not start from it. */
        COMPATIBLE("compatible", "not loaded"),
        /** The emulator will not load it: another emulator version, image or AVD configuration took it. */
        INCOMPATIBLE("incompatible", "made by another emulator or image"),
        /** The emulator lists no snapshot of that name. */
        MISSING("missing", "missing"),
        /** The emulator's gRPC did not answer. */
        UNREACHABLE("unreachable", "not answering"),
        UNKNOWN("unknown", "in a state this build doesn't know");

        private final String id;
        private final String displayName;

        SnapshotState(String id, String displayName) {
            this.id = id;
            this.displayName = displayName;
        }

        public String id() {
            return id;
        }

        public String displayName() {
            return displayName;
        }

        /** The state named {@code id}; {@link #UNKNOWN} for any other, never a throw. */
        public static SnapshotState fromId(String id) {
            String wanted = id == null ? "" : id.strip().toLowerCase(Locale.ROOT);
            return Arrays.stream(values()).filter(s -> s.id.equals(wanted)).findFirst().orElse(UNKNOWN);
        }
    }
}
