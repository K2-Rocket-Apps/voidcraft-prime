package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.transporter.CommunicatorRegistry;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportRecallService;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * What the ship computer's {@code transporter_status} reads (ADR-0152 Amendment 10): the ship's installations as her
 * Transporter Operations console shows them, and her crew's paired communicators by number. It names no coordinate
 * and no other ship's interior: the same words her own console already shows her own crew.
 */
public final class TransporterLumenStatus {

    private static volatile TransporterLumenStatus installed;

    private final TransportOperations operations;
    private final CommunicatorRegistry communicators;
    private final TransportRecallService recalls;
    private final LongSupplier tick;

    /**
     * @param operations the transport operations
     * @param communicators the pairings
     * @param recalls who is in an emergency
     * @param tick the server tick now
     */
    public TransporterLumenStatus(TransportOperations operations, CommunicatorRegistry communicators,
            TransportRecallService recalls, LongSupplier tick) {
        this.operations = Objects.requireNonNull(operations, "operations");
        this.communicators = Objects.requireNonNull(communicators, "communicators");
        this.recalls = Objects.requireNonNull(recalls, "recalls");
        this.tick = Objects.requireNonNull(tick, "tick");
    }

    /** @param status the server's status, at start */
    public static void install(TransporterLumenStatus status) {
        installed = Objects.requireNonNull(status, "status");
    }

    /** Forgets it at shutdown. */
    public static void clear() {
        installed = null;
    }

    /** @return the server's status, empty before a server installs it */
    public static Optional<TransporterLumenStatus> installed() {
        return Optional.ofNullable(installed);
    }

    /**
     * @param ship the computer's ship
     * @return her transporter status
     */
    public JsonValue.Obj of(ShipKey ship) {
        long now = tick.getAsLong();
        List<TransporterSystem.InstallationView> views = new ArrayList<>(operations.installations()
                .installationsOf(ship));
        views.sort(Comparator.comparingLong(view -> view.installation().core().key().value()));
        List<JsonValue> installations = new ArrayList<>();
        for (TransporterSystem.InstallationView view : views) {
            TransportOperations.OperationView operation = operations.viewOf(ship,
                    view.installation().core().key(), now).orElseThrow();
            installations.add(JsonValue.object()
                    .put("class", view.installation().core().grade().name().toLowerCase(Locale.ROOT))
                    .put("state", view.state().name().toLowerCase(Locale.ROOT))
                    .put("pads_in_service", view.installation().padsInService().size())
                    .put("stage", operation.stage().map(stage -> stage.name().toLowerCase(Locale.ROOT))
                            .orElse("idle"))
                    .put("cooldown_seconds", (operation.cooldownTicks() + 19) / 20)
                    .put("lock_quality_percent", Math.round(operation.lockQuality() * 100))
                    .put("last_fault", operation.lastFault().map(fault -> fault.name().toLowerCase(Locale.ROOT))
                            .orElse("none"))
                    .build());
        }
        List<JsonValue> crew = new ArrayList<>();
        for (CommunicatorRegistry.Pairing pairing : communicators.crewOf(ship)) {
            crew.add(JsonValue.object()
                    .put("communicator", pairing.id())
                    .put("standing_consent", pairing.standingConsent())
                    .put("in_emergency", recalls.inEmergency(pairing.holder(), now))
                    .build());
        }
        return JsonValue.object()
                .put("installations", JsonValue.array(installations))
                .put("crew_communicators", JsonValue.array(crew))
                .build();
    }
}
