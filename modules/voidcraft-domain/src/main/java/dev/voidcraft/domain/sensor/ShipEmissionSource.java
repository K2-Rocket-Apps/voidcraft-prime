package dev.voidcraft.domain.sensor;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * How loudly a ship is advertising itself, assembled from what it is actually doing.
 *
 * <p>Each term reads a subsystem that already holds the answer: shields from the live bank,
 * generation from the physical power nodes, speed from the kinematics the sweep already measured,
 * and illumination from the ship's own commanded sensor modes. Nothing here is a stat somebody
 * assigned to a hull, which is what makes running quiet a decision a crew makes rather than a
 * property they have.
 *
 * <p>The illumination term is the one that closes the loop, and it is the reason
 * {@link SensorMode#PASSIVE} is worth its cost: a ship that is sweeping actively is easier for
 * everyone else to find, so the crew that wants an analysis has to accept being seen taking it.
 */
public final class ShipEmissionSource {

    /** The speed, in metres per second, at which the speed term saturates. */
    public static final double SPEED_SCALE_METRES_PER_SECOND = 80.0;

    /** The declared generation, in capacity units, at which the reactor term saturates. */
    public static final long GENERATION_SCALE = 50_000L;

    private final ComponentRegistry registry;
    private final ShieldSnapshotSource shields;
    private StealthSignature stealth = StealthSignature.NONE;
    private WarpSignature warp = WarpSignature.NONE;

    /**
     * @param registry the authoritative component registry
     * @param shields read-only access to shield banks
     */
    public ShipEmissionSource(ComponentRegistry registry, ShieldSnapshotSource shields) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    /**
     * What one ship is doing that a sensor can hear.
     *
     * @param ship the ship
     * @param velocity its world velocity, which the caller has already read
     * @return its emission profile
     */
    public EmissionProfile profileOf(ShipKey ship, WorldVector velocity) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(velocity, "velocity");
        return new EmissionProfile(
                shieldsRaised(ship),
                generationPermille(ship),
                speedPermille(velocity),
                illuminationPermille(ship),
                Math.max(0, Math.min(1000, stealth.polarizationPermille(ship))),
                Math.max(0, Math.min(1000, stealth.recentFirePermille(ship))),
                Math.max(0, Math.min(1000, warp.fieldPermille(ship))));
    }

    /**
     * Reads ADR-0148's hull fields too: a polarized hull is louder, and so is a ship that just fired. A
     * composition-root activity; without it neither term is heard.
     *
     * @param signature the hull field system's signature
     */
    public void useStealthSignature(StealthSignature signature) {
        this.stealth = Objects.requireNonNull(signature, "signature");
    }

    /**
     * Reads ADR-0186's forming warp fields too: a ship charging her drive is louder the fuller her field. A
     * composition-root activity; without it no field is heard.
     *
     * @param signature the warp drive's signature
     */
    public void useWarpSignature(WarpSignature signature) {
        this.warp = Objects.requireNonNull(signature, "signature");
    }

    private boolean shieldsRaised(ShipKey ship) {
        return shields.snapshotOf(ship)
                .map(snapshot -> snapshot.regions().values().stream()
                        .anyMatch(ShipEmissionSource::isRaised))
                .orElse(false);
    }

    private static boolean isRaised(ShieldRegionState state) {
        return state.enabled() && !state.collapsed() && state.charge() > 0.0;
    }

    private int generationPermille(ShipKey ship) {
        long generation = 0L;
        for (ComponentRecord node : registry.byCapability(ship, PowerTypes.POWER_CONNECTABLE)) {
            if (!node.typeId().equals(PowerTypes.GENERATOR)) {
                continue;
            }
            Optional<ComponentExtension> extension = node.extension();
            if (extension.isPresent() && extension.get() instanceof PowerLinkExtension link) {
                generation += link.declaredCapacity();
            }
        }
        return (int) Math.min(1000L, generation * 1000L / GENERATION_SCALE);
    }

    private static int speedPermille(WorldVector velocity) {
        double speed = velocity.length();
        if (!Double.isFinite(speed) || speed <= 0.0) {
            return 0;
        }
        return (int) Math.min(1000L, Math.round(speed / SPEED_SCALE_METRES_PER_SECOND * 1000.0));
    }

    /**
     * How hard the ship's own sensors are illuminating, read from each mode's heat factor.
     *
     * <p>Heat is the right quantity because it has the same cause: an array is hot because it is
     * radiating power, and the power it radiates is exactly what another ship's receiver hears.
     * Giving {@link SensorMode} a second, independent "loudness" column would be two numbers for
     * one physical fact, free to drift apart the first time somebody retuned only one of them.
     *
     * <p>The loudest array sets the figure, not the average. One dish at {@link SensorMode#FOCUSED}
     * is a bright emission whether or not five others are silent, and averaging would let a crew
     * hide a survey sweep behind a stack of passive receivers. The result is clamped because
     * {@code FOCUSED} runs above the nominal heat factor and emission saturates at "as loud as a
     * ship gets".
     */
    private int illuminationPermille(ShipKey ship) {
        List<ComponentRecord> arrays = registry.byCapability(ship, SensorTypes.SENSOR_ARRAY);
        int loudest = 0;
        for (ComponentRecord array : arrays) {
            if (array.operatingState() == ComponentOperatingState.DESTROYED
                    || array.operatingState() == ComponentOperatingState.INOPERATIVE) {
                // A wrecked dish radiates nothing, whatever mode it was left in. Counting it would
                // make a ship loudest at the moment its sensors were shot off.
                continue;
            }
            Optional<ComponentExtension> extension = array.extension();
            if (extension.isPresent() && extension.get() instanceof SensorExtension sensor) {
                loudest = Math.max(loudest, sensor.mode().heatPermille());
            }
        }
        return Math.min(1000, loudest);
    }
}
