package dev.voidcraft.client.schematic;

import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Air;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What got worse between two of the ship's projections, and where: the places the Master Systems
 * Display lights up on the hologram the moment a new projection shows them — a shockwave where a
 * breach opened, where a mount was destroyed, where a core scrammed, across the shield face that
 * just took a hit.
 *
 * <p>It compares two projections the server sent and nothing else, so every flash is an
 * authoritative change: the display never flashes on a guess, and a ship that is merely hurt, not
 * getting worse, is quiet. Improvements do not flash; they simply ease back to their colour.
 */
public final class SystemsDisplayChanges {

    /** The most flashes one pair of projections raises; a catastrophe does not become a strobe. */
    public static final int MAX_FLASHES = 24;

    /** A face losing this much charge between projections has been hit, in permille. */
    public static final int FACE_HIT_PERMILLE = 60;

    /** A hull block losing this much integrity between projections has been hit, in permille. */
    public static final int BLOCK_HIT_PERMILLE = 50;

    private SystemsDisplayChanges() {
    }

    /**
     * One place that just got worse.
     *
     * @param x where, ship-local, when it is a place: x
     * @param y y
     * @param z z
     * @param face the shield face, when it is a face instead
     * @param state how bad the change is
     */
    public record Flash(double x, double y, double z, Optional<ShieldRegion> face, ConsoleState state) {

        public Flash {
            Objects.requireNonNull(face, "face");
            Objects.requireNonNull(state, "state");
        }
    }

    /**
     * The places that got worse.
     *
     * @param before the projection the display showed
     * @param after the one that replaced it
     * @return the flashes, worst first, at most {@link #MAX_FLASHES}
     */
    public static List<Flash> between(ShipSystemsProjection before, ShipSystemsProjection after) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        List<Flash> critical = new ArrayList<>();
        List<Flash> warning = new ArrayList<>();

        // A cell missing from a list the server cut short may simply have been past the cut: only a
        // complete earlier list says a cell it lacks was really whole or sealed.
        Set<BlockCell> breached = new HashSet<>(before.breaches());
        boolean breachesComplete = before.omittedBreaches() == 0;
        for (BlockCell cell : after.breaches()) {
            if (breachesComplete && !breached.contains(cell)) {
                critical.add(at(cell, ConsoleState.CRITICAL));
            }
        }

        Map<ShieldRegion, SystemsShieldFace> faces = new HashMap<>();
        for (SystemsShieldFace face : before.shields()) {
            faces.put(face.region(), face);
        }
        for (SystemsShieldFace face : after.shields()) {
            SystemsShieldFace was = faces.get(face.region());
            if (was == null) {
                continue;
            }
            if (face.collapsed() && !was.collapsed()) {
                critical.add(new Flash(Double.NaN, Double.NaN, Double.NaN, Optional.of(face.region()),
                        ConsoleState.CRITICAL));
            } else if (!face.collapsed() && was.chargePermille() - face.chargePermille() >= FACE_HIT_PERMILLE) {
                warning.add(new Flash(Double.NaN, Double.NaN, Double.NaN, Optional.of(face.region()),
                        ConsoleState.WARNING));
            }
        }

        Map<BlockCell, SystemsReactorRow> reactors = new HashMap<>();
        for (SystemsReactorRow reactor : before.reactors()) {
            reactors.put(reactor.cell(), reactor);
        }
        for (SystemsReactorRow reactor : after.reactors()) {
            SystemsReactorRow was = reactors.get(reactor.cell());
            if (was != null && reactor.mode() == ReactorMode.SCRAMMED && was.mode() != ReactorMode.SCRAMMED) {
                critical.add(at(reactor.cell(), ConsoleState.CRITICAL));
            }
        }

        Map<String, Condition> conditions = new HashMap<>();
        for (SystemsComponentRow row : before.components()) {
            conditions.put(identity(before, row), SystemsDisplayPresentation.conditionOf(row));
        }
        for (SystemsComponentRow row : after.components()) {
            Condition was = conditions.get(identity(after, row));
            Condition now = SystemsDisplayPresentation.conditionOf(row);
            if (was != null && now.rank() > was.rank()) {
                (now == Condition.DESTROYED ? critical : warning).add(at(row.cell(),
                        now == Condition.DESTROYED ? ConsoleState.CRITICAL : ConsoleState.WARNING));
            }
        }

        Map<BlockCell, Integer> integrity = new HashMap<>();
        for (SystemsHullDamage hit : before.damage()) {
            integrity.put(hit.cell(), hit.integrityPermille());
        }
        boolean damageComplete = before.damage().size() == before.damagedBlocks();
        for (SystemsHullDamage hit : after.damage()) {
            Integer was = integrity.get(hit.cell());
            if (was == null && damageComplete) {
                was = ShipSystemsProjection.FULL_PERMILLE;
            }
            if (was != null && was - hit.integrityPermille() >= BLOCK_HIT_PERMILLE) {
                warning.add(at(hit.cell(), ConsoleState.WARNING));
            }
        }

        Map<Long, Air> air = new HashMap<>();
        for (SystemsCompartmentRow room : before.compartments()) {
            air.put(room.id(), SystemsDisplayPresentation.airOf(room));
        }
        for (SystemsCompartmentRow room : after.compartments()) {
            Air was = air.get(room.id());
            Air now = SystemsDisplayPresentation.airOf(room);
            if (was != null && now.ordinal() > was.ordinal() && room.bounds().isPresent()) {
                BlockRegion box = room.bounds().get();
                ConsoleState state = SystemsDisplayPresentation.airState(now);
                (state == ConsoleState.CRITICAL ? critical : warning).add(new Flash(
                        (box.min().x() + box.max().x() + 1) / 2.0, (box.min().y() + box.max().y() + 1) / 2.0,
                        (box.min().z() + box.max().z() + 1) / 2.0, Optional.empty(), state));
            }
        }

        List<Flash> flashes = new ArrayList<>(critical);
        flashes.addAll(warning);
        return List.copyOf(flashes.subList(0, Math.min(MAX_FLASHES, flashes.size())));
    }

    /** A component is the same one across projections when its type and cell are. */
    private static String identity(ShipSystemsProjection projection, SystemsComponentRow row) {
        BlockCell cell = row.cell();
        return projection.typeOf(row) + '@' + cell.x() + ',' + cell.y() + ',' + cell.z();
    }

    private static Flash at(BlockCell cell, ConsoleState state) {
        return new Flash(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5, Optional.empty(), state);
    }
}
