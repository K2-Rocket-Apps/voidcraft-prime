package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ship.ShipCheckpointPort;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.persistence.combat.CombatStatusCheckpointCodec;
import dev.voidcraft.persistence.combat.UnsupportedCombatStatusSchemaException;
import dev.voidcraft.persistence.component.ComponentCheckpointCodec;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.component.UnsupportedComponentSchemaException;
import dev.voidcraft.persistence.power.PowerCheckpointCodec;
import dev.voidcraft.persistence.power.ReactorCheckpointCodec;
import dev.voidcraft.persistence.power.UnsupportedPowerSchemaException;
import dev.voidcraft.persistence.shield.ShieldCheckpointCodec;
import dev.voidcraft.persistence.shield.UnsupportedShieldSchemaException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/**
 * Read-only validation before restoring any participant. Proves retained data is decodable and supported, never
 * live/storage ownership or the absence of other persisted systems. That separate admission proof is mandatory.
 */
final class PlanetCheckpointBundle {
    static final List<String> PARTICIPANTS = List.of(
            "identity", "components", "power", "power-alloc", "shields", "combat-status", "reactor");
    private final ComponentCheckpointCodec components;
    private final ComponentTypeCatalog catalog;
    private final ShipCheckpointPort identity;
    private final PowerCheckpointCodec power = new PowerCheckpointCodec();
    private final ShieldCheckpointCodec shields = new ShieldCheckpointCodec();
    private final CombatStatusCheckpointCodec combat = new CombatStatusCheckpointCodec();
    private final ReactorCheckpointCodec reactor = new ReactorCheckpointCodec();

    /** Construct on the game thread after schema registration; the worker never consults the live catalog. */
    PlanetCheckpointBundle(ComponentTypeCatalog catalog, ShipCheckpointPort identity) {
        this.catalog = Objects.requireNonNull(catalog, "catalog").frozenCopy();
        components = new ComponentCheckpointCodec(new ComponentCodec(this.catalog));
        this.identity = Objects.requireNonNull(identity, "identity");
    }

    /** Construct before submission; every value handed to the worker is owned and immutable. */
    record Bundle(ShipHandle handle, String adapterBinding, List<Checkpoint> checkpoints) {
        Bundle {
            Objects.requireNonNull(handle, "handle"); Objects.requireNonNull(adapterBinding, "adapterBinding");
            if (checkpoints.size() > PlanetTransfer.MAX_CHECKPOINTS) {
                throw new IllegalArgumentException("too many checkpoint participants");
            }
            checkpoints = List.copyOf(checkpoints);
        }
    }
    record Validation(Fault fault, String participant) { }

    @CalledOn(ThreadRole.WORKER)
    Validation validate(Bundle bundle) {
        Objects.requireNonNull(bundle, "bundle");
        if (bundle.handle().ship().reserved()) { return refused(Fault.CONFLICT, "bundle"); }
        long bytes = 0;
        var byName = new LinkedHashMap<String, Checkpoint>();
        for (var checkpoint : bundle.checkpoints()) {
            bytes += checkpoint.payload().size();
            if (bytes > PlanetTransfer.MAX_BUNDLE_BYTES) { return refused(Fault.CAPACITY, "bundle"); }
            String name = checkpoint.participant();
            if (!PARTICIPANTS.contains(name)) { return refused(Fault.UNRESOLVED, name); }
            if (byName.putIfAbsent(name, checkpoint) != null || checkpoint.generation() <= 0
                    || checkpoint.generation() > bundle.handle().epoch().value()
                    || !name.equals("identity")
                    && !checkpoint.provenance().equals(name + "/" + bundle.handle().ship().value())) {
                return refused(Fault.CONFLICT, name);
            }
        }
        for (String name : PARTICIPANTS) {
            if (!byName.containsKey(name)) { return refused(Fault.CONFLICT, name); }
        }
        for (String name : PARTICIPANTS) {
            var checkpoint = byName.get(name);
            var ship = bundle.handle().ship();
            try {
                switch (name) {
                    case "identity" -> {
                        var fault = identity.validateRetained(checkpoint, bundle.handle(), bundle.adapterBinding());
                        if (fault != Fault.NONE) { return refused(fault, name); }
                    }
                    case "components" -> {
                        var snapshot = components.decode(checkpoint.payload()).ship();
                        if (!snapshot.ship().equals(ship)) {
                            return refused(Fault.CONFLICT, name);
                        }
                        for (var record : snapshot.records()) {
                            var descriptor = catalog.find(record.typeId()).orElse(null);
                            if (descriptor == null || !descriptor.supportedGrades().contains(record.grade())
                                    || descriptor.extensionRequired() && record.extension().isEmpty()) {
                                return refused(Fault.CONFLICT, name);
                            }
                            if (record.extension().isPresent() && (descriptor.extensionCodec().isEmpty()
                                    || record.extension().orElseThrow().schemaVersion()
                                            != descriptor.extensionCodec().orElseThrow().schemaVersion())) {
                                return refused(Fault.CONFLICT, name);
                            }
                        }
                    }
                    case "power" -> power.graph(checkpoint, ship);
                    case "power-alloc" -> power.allocation(checkpoint, ship);
                    case "shields" -> shields.decode(checkpoint, ship);
                    case "combat-status" -> combat.decode(checkpoint, ship);
                    case "reactor" -> {
                        // Power snapshots omit session-stable connectivity IDs. Applying these counters to freshly
                        // minted networks would silently change their meaning; this prototype refuses that state.
                        if (!reactor.decode(checkpoint, ship).unprotectedTicks().isEmpty()) {
                            return refused(Fault.UNRESOLVED, name);
                        }
                    }
                    default -> throw new IllegalStateException("unhandled checkpoint participant " + name);
                }
            } catch (UnsupportedComponentSchemaException | UnsupportedPowerSchemaException
                    | UnsupportedShieldSchemaException | UnsupportedCombatStatusSchemaException newer) {
                return refused(Fault.UNSUPPORTED_SCHEMA, name);
            } catch (RuntimeException invalid) {
                return refused(Fault.CONFLICT, name);
            }
        }
        return new Validation(Fault.NONE, "");
    }

    private static Validation refused(Fault fault, String participant) { return new Validation(fault, participant); }
}
