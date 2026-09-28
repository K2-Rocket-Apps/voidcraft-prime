package dev.voidcraft.domain.launcher;

import dev.voidcraft.domain.component.ComponentListener;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Assigns each placed magazine the nearest operational launcher mount on its own ship, since a
 * magazine's discovery rule cannot know one at placement time.
 *
 * <p><b>Why this exists, and why it is not part of discovery.</b> {@code
 * LauncherDiscoveryRules}' magazine rule authors every magazine unassociated
 * ({@code MagazineExtension.feedsLauncher() == Optional.empty()}): a discovery rule is a pure
 * function of one {@code BlockSample} with no access to a ship's other components, the same limit
 * {@code ShieldDiscoveryRules}' own javadoc documents for region association. This class is the
 * {@code ShieldSystem}-shaped answer to that limit: it implements {@link ComponentListener}
 * exactly as {@code ShieldSystem} does, marking a ship's magazines dirty on a physically-placed
 * launcher mount or magazine's registration, removal, or ownership transfer, and {@link #reconcile}
 * — called once per ship per tick from the same P6 pass {@link LauncherSystem#solve} runs in —
 * clears that dirty bit by re-deriving every dirty ship's magazine associations from its current
 * component set.
 *
 * <p><b>The association rule itself (ADR-0049):</b> nothing in the merged ADR-0036 code names one
 * — {@code LauncherSystem.requestLaunch} treats {@code feedsLauncher} as already-decided data,
 * never computing adjacency or compartment membership. This class assigns each magazine that has
 * no live, operational launcher — an empty {@code feedsLauncher}, or one pointing at a component
 * that no longer exists or is not OPERATIONAL/DEGRADED — to the <b>nearest OPERATIONAL/DEGRADED
 * launcher mount on the same ship by ship-local cell distance</b>, ties broken by the lower cell in
 * x, then y, then z order (deterministic, mirroring the tie-break precedent named on {@code
 * ShieldRegion}). A magazine already feeding a live, operational launcher is left alone even if a
 * nearer one now exists, so a crew's deliberate rewiring (through whatever command a later issue
 * adds) is never silently overridden by placing one more launcher nearby. A ship with no
 * operational launcher mount leaves every magazine unassociated; {@link
 * LauncherSystem#requestLaunch} already refuses a launch with no magazine feeding it, so an
 * unassociated magazine simply cannot supply ammunition yet, exactly the negative case the issue's
 * required tests name.
 *
 * <p><b>Classes (Issue #271, ADR-0070).</b> A magazine feeds only a launcher of its own class: a
 * light magazine a light rack, a capital magazine a capital tube. The nearest-launcher rule above
 * runs over same-class launchers only, and an existing association to a launcher of another class
 * is not kept. Between two standard components the rule is unchanged, so every standard ship
 * associates exactly as it did before classes existed.
 *
 * <p>A magazine or launcher registered any other way than physical discovery — {@code
 * ComponentOrigin#EXPLICIT}, the fixture rig's own path — is ignored by the listener exactly as
 * {@code ShieldSystem} ignores an explicitly-registered emitter: the fixture rig already wires
 * {@code feedsLauncher} itself, and reassigning it here would override that deliberate choice.
 */
@CalledOn(ThreadRole.GAME)
public final class LauncherMagazineAssociationSystem implements ComponentListener {

    private final ComponentRegistry components;
    private final Set<ShipKey> dirty = new LinkedHashSet<>();

    public LauncherMagazineAssociationSystem(ComponentRegistry components) {
        this.components = Objects.requireNonNull(components, "components");
    }

    @Override
    public void onComponentEvent(ComponentEvent event) {
        Objects.requireNonNull(event, "event");
        if (event instanceof ComponentEvent.Registered registered) {
            markIfRelevant(registered.record());
        } else if (event instanceof ComponentEvent.Removed removed) {
            markIfRelevant(removed.record());
        } else if (event instanceof ComponentEvent.OwnershipTransferred transferred) {
            markIfRelevant(transferred.before());
            markIfRelevant(transferred.after());
        }
        // Updated: a launcher/magazine health or operating-state change can turn a previously live
        // association stale (a launcher destroyed mid-fight), which reconcile already re-checks
        // for every dirty ship's magazines every tick it runs — but only while that ship stays
        // dirty from a Registered/Removed/OwnershipTransferred event. Reconciling on every Updated
        // too would mark a ship dirty forever the first time it takes any component damage at all,
        // which defeats the point of a dirty set. A launcher going OPERATIONAL -> DESTROYED without
        // any further placement/removal on that ship is therefore not re-detected by this system
        // alone; LauncherSystem.requestLaunch's own INOPERATIVE check on the fed launcher already
        // refuses the launch either way, so nothing here is unsafe, only unreassigned until the
        // next placement/removal event on that ship.
    }

    private void markIfRelevant(ComponentRecord record) {
        if (record.origin() != ComponentOrigin.PHYSICAL) {
            return;
        }
        if (record.typeId().equals(LauncherTypes.MAGAZINE) || record.typeId().equals(LauncherTypes.LAUNCHER_MOUNT)) {
            dirty.add(record.ship());
        }
    }

    /**
     * Re-derives every dirty magazine's launcher association on this ship, if this ship is dirty.
     *
     * @param ship the ship to reconcile
     * @param tick the committing tick
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void reconcile(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        if (!dirty.remove(ship.ship())) {
            return;
        }
        List<ComponentRecord> launchers = operationalLaunchers(ship.ship());
        for (ComponentRecord magazine : components.byCapability(ship.ship(), LauncherTypes.MAGAZINE_CAPABILITY)) {
            reconcileOne(ship.ship(), magazine, launchers, tick);
        }
    }

    private void reconcileOne(
            ShipKey ship, ComponentRecord magazine, List<ComponentRecord> launchers, TickStamp tick) {
        MagazineExtension extension = (MagazineExtension) magazine.extension().orElseThrow(
                () -> new IllegalStateException("magazine " + magazine.key() + " has no extension"));
        if (extension.feedsLauncher().isPresent()
                && isOperational(extension.feedsLauncher().orElseThrow())
                && sameClass(magazine, extension.feedsLauncher().orElseThrow())) {
            return;
        }
        Optional<ComponentKey> nearest = nearestLauncher(magazine, launchers.stream()
                .filter(launcher -> compatible(magazine, launcher))
                .toList());
        if (nearest.equals(extension.feedsLauncher())) {
            return;
        }
        components.update(
                magazine.key(), ship, magazine.revision(), magazine.health(), magazine.operatingState(),
                Optional.of(extension.withFeedsLauncher(nearest)), ComponentCause.EXPLICIT_MUTATION, tick);
    }

    private boolean isOperational(ComponentKey launcher) {
        // No ship key needed for the fault path: get(key) alone is enough to tell a stale reference
        // apart from a live one, and reconcileOne already knows this magazine's own ship from its
        // caller if a ship-scoped lookup were ever required.
        return components.get(launcher).isAvailable()
                && isOperationalState(components.get(launcher).orElseThrow().operatingState());
    }

    /**
     * Whether a magazine may feed a launcher: equal classes whenever either side is not standard,
     * which is equal classes, full stop — two standard components are equal too.
     *
     * @param magazine the magazine
     * @param launcher a candidate launcher
     * @return true when they are the same class
     */
    public static boolean compatible(ComponentRecord magazine, ComponentRecord launcher) {
        return magazine.grade() == launcher.grade();
    }

    private boolean sameClass(ComponentRecord magazine, ComponentKey launcher) {
        return components.get(launcher).value()
                .map(record -> compatible(magazine, record))
                .orElse(false);
    }

    private static boolean isOperationalState(ComponentOperatingState state) {
        return state == ComponentOperatingState.OPERATIONAL || state == ComponentOperatingState.DEGRADED;
    }

    private List<ComponentRecord> operationalLaunchers(ShipKey ship) {
        return components.byCapability(ship, LauncherTypes.LAUNCHER_CAPABILITY).stream()
                .filter(record -> isOperationalState(record.operatingState()))
                .toList();
    }

    private static Optional<ComponentKey> nearestLauncher(ComponentRecord magazine, List<ComponentRecord> launchers) {
        ComponentRecord best = null;
        long bestDistanceSquared = Long.MAX_VALUE;
        BlockCell magazineCell = magazine.placement().cell();
        for (ComponentRecord launcher : launchers) {
            long distanceSquared = distanceSquared(magazineCell, launcher.placement().cell());
            if (best == null
                    || distanceSquared < bestDistanceSquared
                    || (distanceSquared == bestDistanceSquared && CELL_ORDER.compare(
                            launcher.placement().cell(), best.placement().cell()) < 0)) {
                best = launcher;
                bestDistanceSquared = distanceSquared;
            }
        }
        return Optional.ofNullable(best).map(ComponentRecord::key);
    }

    private static long distanceSquared(BlockCell a, BlockCell b) {
        long dx = a.x() - b.x();
        long dy = a.y() - b.y();
        long dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private static final Comparator<BlockCell> CELL_ORDER =
            Comparator.comparingInt(BlockCell::x)
                    .thenComparingInt(BlockCell::y)
                    .thenComparingInt(BlockCell::z);
}
