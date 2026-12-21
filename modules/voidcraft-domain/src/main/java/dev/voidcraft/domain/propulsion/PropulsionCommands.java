package dev.voidcraft.domain.propulsion;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentFault;
import dev.voidcraft.model.component.ComponentFaultCode;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.PropulsionFault;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import dev.voidcraft.model.propulsion.PropulsionResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Origin gate in front of {@link PropulsionSystem} and the actuator extensions.
 *
 * <p>A CLIENT origin cannot demand acceleration, enable or disable an actuator, or change power
 * availability. The refusal happens here, before the system or the registry is reached, so no
 * client-shaped value participates in any authoritative path.
 */
@CalledOn(ThreadRole.GAME)
public final class PropulsionCommands {

    private final PropulsionSystem system;
    private final ComponentRegistry components;

    /**
     * @param system the authoritative propulsion state
     * @param components the registry actuator extensions live in
     */
    public PropulsionCommands(PropulsionSystem system, ComponentRegistry components) {
        this.system = Objects.requireNonNull(system, "system");
        this.components = Objects.requireNonNull(components, "components");
    }

    /**
     * Demands acceleration for a ship if {@code origin} is allowed to.
     *
     * @param origin where the command came from
     * @param ship the incarnation
     * @param request the demanded accelerations
     * @return the stored request, or {@code UNAUTHORIZED_ORIGIN}
     */
    @CalledIn({TickPhase.P3_INGEST_COMMANDS, TickPhase.P6_SOLVE_SYSTEMS})
    public PropulsionResult<AccelerationRequest> requestAcceleration(
            PropulsionCommandOrigin origin, ShipHandle ship, AccelerationRequest request) {
        return requestAcceleration(origin, ship, request, Optional.empty());
    }

    /** Station identity is resolved by the server from the token used for this demand. */
    @CalledIn({TickPhase.P3_INGEST_COMMANDS, TickPhase.P6_SOLVE_SYSTEMS})
    public PropulsionResult<AccelerationRequest> requestAcceleration(
            PropulsionCommandOrigin origin, ShipHandle ship, AccelerationRequest request, Optional<BlockCell> control) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(request, "request");
        if (origin == PropulsionCommandOrigin.CLIENT) {
            return PropulsionResult.unavailable(
                    PropulsionFault.of(PropulsionFaultCode.UNAUTHORIZED_ORIGIN, ship));
        }
        return system.requestAcceleration(ship, request, control);
    }

    /**
     * Changes one actuator's control state if {@code origin} is allowed to.
     *
     * @param origin where the command came from
     * @param key the actuator
     * @param ship the owning ship
     * @param state the new control state
     * @param tick the committing tick
     * @return the updated record, or a named fault
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ComponentResult<ComponentRecord> setControlState(
            PropulsionCommandOrigin origin,
            ComponentKey key,
            ShipKey ship,
            ActuatorControlState state,
            TickStamp tick) {
        Objects.requireNonNull(state, "state");
        return mutateExtension(origin, key, ship, tick, extension -> extension.withControlState(state));
    }

    /**
     * Changes one actuator's available power fraction if {@code origin} is allowed to.
     *
     * <p>Issue #16's P5 allocator writes this fraction from served watts. This command remains
     * the server-side override a test or admin uses to starve or restore an actuator, and it is
     * deliberately <b>not</b> a lock: on any ship whose allocator is running, the next P5 solve
     * overwrites whatever is written here with what the actuator's network actually served, one
     * tick later. Starving an actuator for longer than a tick means cutting its supply — opening a
     * breaker, damaging the node, disabling the actuator — not holding this field down.
     *
     * @param origin where the command came from
     * @param key the actuator
     * @param ship the owning ship
     * @param fraction the available fraction, in [0, 1]
     * @param tick the committing tick
     * @return the updated record, or a named fault
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public ComponentResult<ComponentRecord> setPowerFraction(
            PropulsionCommandOrigin origin,
            ComponentKey key,
            ShipKey ship,
            double fraction,
            TickStamp tick) {
        return mutateExtension(origin, key, ship, tick, extension -> extension.withPowerFraction(fraction));
    }

    private ComponentResult<ComponentRecord> mutateExtension(
            PropulsionCommandOrigin origin,
            ComponentKey key,
            ShipKey ship,
            TickStamp tick,
            UnaryOperator<ThrusterExtension> change) {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        if (origin == PropulsionCommandOrigin.CLIENT) {
            return ComponentResult.unavailable(ComponentFault.of(
                    ComponentFaultCode.UNAUTHORIZED_ORIGIN, key, ship));
        }
        ComponentResult<ComponentRecord> found = components.get(key, ship);
        if (!found.isAvailable()) {
            return found;
        }
        ComponentRecord record = found.orElseThrow();
        if (record.extension().isEmpty()
                || !(record.extension().get() instanceof ThrusterExtension extension)) {
            return ComponentResult.unavailable(ComponentFault.of(
                    ComponentFaultCode.UNSUPPORTED_EXTENSION, key, ship));
        }
        return components.update(
                record.key(),
                ship,
                record.revision(),
                record.health(),
                record.operatingState(),
                Optional.of(change.apply(extension)),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
    }
}
