package dev.voidcraft.model.collision;

import dev.voidcraft.model.gravity.DamperRatings;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The server's collision configuration (Issue #660, master plan section 15.5): which gates are open, in which
 * dimensions, under which caps, and the one joule-to-EU calibration. Immutable and validated; every later collision
 * issue reads this and nothing else. Read from {@code config/voidcraft-collision.properties} by
 * {@link CollisionConfigParser}; {@code -Dvoidcraft.collision=off} overrides it.
 *
 * <p>Nothing here is replicated to a client.
 *
 * @param gates the gates that are on
 * @param dimensions the dimensions collisions are enabled in
 * @param caps the bounds later issues read
 * @param calibration the joule-to-EU rate, or empty while there is none
 * @param dampers the gravity generators' inertial dampers (Issue #682, D6)
 */
public record CollisionConfig(Set<CollisionGate> gates, Set<CollisionDimension> dimensions, CollisionCaps caps,
        Optional<CollisionCalibration> calibration, DamperRatings dampers) {

    /** The file format's version. */
    public static final int VERSION = 1;

    /**
     * The gates a server has on when its file does not say otherwise: terrain edits need explicit opt-in. D-18
     * (2026-11-14): collision damage is on for survival and normal play; a Fleet Battle narrows it off
     * ({@link #forFleetBattle()}) and an operator can switch any gate, dimension or the whole system off.
     */
    public static final Set<CollisionGate> DEFAULT_GATES = CollisionGate.IMPLEMENTED.stream()
            .filter(gate -> gate != CollisionGate.TERRAIN_DEFORMATION)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    /**
     * What a server runs with no {@code voidcraft-collision.properties}: all non-terrain defaults, both dimensions,
     * the default caps and {@link CollisionCalibration#SURVIVAL_DEFAULT}. Before 2026-12-12 every gate was off and
     * there was no calibration, so a stock jar dealt no collision damage at all.
     */
    public static final CollisionConfig DEFAULTS = new CollisionConfig(DEFAULT_GATES,
            EnumSet.allOf(CollisionDimension.class), CollisionCaps.DEFAULTS,
            Optional.of(CollisionCalibration.SURVIVAL_DEFAULT));

    /** Every gate off, both dimensions named, default caps, no calibration: the measuring baseline tests start from. */
    public static final CollisionConfig GATES_OFF = new CollisionConfig(Set.of(),
            EnumSet.allOf(CollisionDimension.class), CollisionCaps.DEFAULTS, Optional.empty());

    /** The switched-off configuration: every gate off, no dimension, no calibration. */
    public static final CollisionConfig OFF = new CollisionConfig(Set.of(), Set.of(), CollisionCaps.DEFAULTS,
            Optional.empty());

    /** A configuration with the placeholder damper ratings. */
    public CollisionConfig(Set<CollisionGate> gates, Set<CollisionDimension> dimensions, CollisionCaps caps,
            Optional<CollisionCalibration> calibration) {
        this(gates, dimensions, caps, calibration, DamperRatings.DEFAULTS);
    }

    public CollisionConfig {
        Objects.requireNonNull(caps, "caps");
        Objects.requireNonNull(dampers, "dampers");
        Objects.requireNonNull(calibration, "calibration");
        gates = copy(gates, CollisionGate.class);
        dimensions = copy(dimensions, CollisionDimension.class);
    }

    private static <E extends Enum<E>> Set<E> copy(Collection<E> source, Class<E> type) {
        Objects.requireNonNull(source, type.getSimpleName() + " set");
        return source.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(source));
    }

    /**
     * @param gate a behaviour
     * @param dimension where it would act
     * @return whether the behaviour may act there: its gate is on and the dimension is enabled
     */
    public boolean allows(CollisionGate gate, DimensionKey dimension) {
        Objects.requireNonNull(gate, "gate");
        return gates.contains(gate) && CollisionDimension.of(dimension).map(dimensions::contains).orElse(false);
    }

    /** @return whether any gate is on in any dimension, that is, whether collisions can do anything */
    public boolean anyGateOn() {
        return !gates.isEmpty() && !dimensions.isEmpty();
    }

    /**
     * What a match or scenario may do: it can narrow what the server allows, never widen it.
     *
     * @param permitted the gates the context permits
     * @return this configuration with only the gates that are on here and permitted there
     */
    public CollisionConfig narrowedTo(Set<CollisionGate> permitted) {
        Objects.requireNonNull(permitted, "permitted");
        Set<CollisionGate> kept = EnumSet.noneOf(CollisionGate.class);
        for (CollisionGate gate : gates) {
            if (permitted.contains(gate)) {
                kept.add(gate);
            }
        }
        return new CollisionConfig(kept, dimensions, caps, calibration, dampers);
    }

    /** @return this configuration for a Fleet Battle: every gate off (owner decision D-18) */
    public CollisionConfig forFleetBattle() {
        return narrowedTo(Set.of());
    }

    /** @return the converter: calibrated when a calibration is present, otherwise one that refuses */
    public MechanicalToGameEnergy energy() {
        return calibration.<MechanicalToGameEnergy>map(MechanicalToGameEnergy::calibrated)
                .orElse(MechanicalToGameEnergy.REFUSING);
    }
}
