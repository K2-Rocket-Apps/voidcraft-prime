package dev.voidcraft.contract.systems;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What a crew member standing beside an occupied chair is shown about the ship they stand on: the own-ship glass's
 * summary (ADR-0127 Amendment 3, plan §6.5). It is a strict reduction of the Captain's {@link ShipSystemsProjection}:
 * the six shield faces, the power budget, how many reactors run and how hot the hottest is, and how many hull blocks
 * are destroyed, damaged and open to vacuum. Nothing in it says where anything is: no component, compartment,
 * breach cell or damaged block, so it discloses no interior layout. It carries nothing about another ship.
 *
 * <p>Every value is already display-quantised by the projection it is reduced from, so change-only delivery compares
 * these values and a recharging face is not a packet every tick.
 *
 * @param faces the six shield faces, in {@link ShieldRegion} order; an unfitted face is {@link Face#fitted} false
 * @param power the power budget, empty when the hull reports none
 * @param reactorsRunning how many reactors run, at most {@code reactors}
 * @param reactors how many reactors the hull has
 * @param hottestReactorPermille the hottest reactor's heat against its damage threshold, permille, which can run
 *     past 1000; 0 with none
 * @param destroyedBlocks blocks destroyed outright and owed a rebuild
 * @param damagedBlocks hull blocks holding partial integrity
 * @param breaches cells open to vacuum
 */
public record CrewStatusProjection(
        List<Face> faces,
        Optional<Power> power,
        int reactorsRunning,
        int reactors,
        int hottestReactorPermille,
        int destroyedBlocks,
        int damagedBlocks,
        int breaches) {

    public CrewStatusProjection {
        faces = List.copyOf(Objects.requireNonNull(faces, "faces"));
        Objects.requireNonNull(power, "power");
        if (faces.size() != ShieldRegion.values().length) {
            throw new IllegalArgumentException("a crew status carries all six faces, in region order");
        }
        for (int index = 0; index < faces.size(); index++) {
            if (faces.get(index).region() != ShieldRegion.values()[index]) {
                throw new IllegalArgumentException("faces must be in region order");
            }
        }
        ShipSystemsProjection.requireRange(reactors, 0, Integer.MAX_VALUE, "reactors");
        ShipSystemsProjection.requireRange(reactorsRunning, 0, reactors, "reactorsRunning");
        ShipSystemsProjection.requireRange(hottestReactorPermille, 0, ShipSystemsProjection.MAXIMUM_HEAT_PERMILLE,
                "hottestReactorPermille");
        ShipSystemsProjection.requireRange(destroyedBlocks, 0, Integer.MAX_VALUE, "destroyedBlocks");
        ShipSystemsProjection.requireRange(damagedBlocks, 0, Integer.MAX_VALUE, "damagedBlocks");
        ShipSystemsProjection.requireRange(breaches, 0, Integer.MAX_VALUE, "breaches");
    }

    /**
     * One shield face, as the own-ship glass draws it.
     *
     * @param region the face
     * @param fitted whether any emitter serves it
     * @param enabled whether it is raised
     * @param collapsed whether it has collapsed
     * @param chargePermille its charge, permille of its capacity
     */
    public record Face(ShieldRegion region, boolean fitted, boolean enabled, boolean collapsed, int chargePermille) {

        public Face {
            Objects.requireNonNull(region, "region");
            ShipSystemsProjection.requirePermille(chargePermille, "chargePermille");
        }
    }

    /**
     * The power budget, as the own-ship glass draws it.
     *
     * @param generationWatts what the plant makes now
     * @param capacityWatts the most it can make
     * @param demandWatts what is asked of it
     * @param servedWatts what is served
     * @param storedPermille storage charge, permille
     */
    public record Power(int generationWatts, int capacityWatts, int demandWatts, int servedWatts, int storedPermille) {

        public Power {
            ShipSystemsProjection.requireRange(generationWatts, 0, Integer.MAX_VALUE, "generationWatts");
            ShipSystemsProjection.requireRange(capacityWatts, 0, Integer.MAX_VALUE, "capacityWatts");
            ShipSystemsProjection.requireRange(demandWatts, 0, Integer.MAX_VALUE, "demandWatts");
            ShipSystemsProjection.requireRange(servedWatts, 0, Integer.MAX_VALUE, "servedWatts");
            ShipSystemsProjection.requirePermille(storedPermille, "storedPermille");
        }
    }

    /**
     * Reduces the Captain's projection to the crew's summary. Only counts, charges and watts cross: every list that
     * places something on the hull is dropped.
     *
     * @param systems the ship's systems projection
     * @return the crew status
     */
    public static CrewStatusProjection of(ShipSystemsProjection systems) {
        Objects.requireNonNull(systems, "systems");
        return of(systems.shields(), systems.power(), systems.reactors(), systems.omittedReactors(),
                systems.destroyedBlocks(), systems.damagedBlocks(),
                systems.breaches().size() + systems.omittedBreaches());
    }

    /**
     * Builds the crew status from the same parts the Captain's projection is built from, without building it: the
     * server's own path, so a crewmate beside a chair costs the faces, the power budget and the reactors, never the
     * component rows or the compartments.
     *
     * @param shields the faces, in any order; a missing region is unfitted
     * @param summary the power budget
     * @param reactors the reactor rows carried
     * @param omittedReactors reactors beyond them
     * @param destroyedBlocks blocks destroyed and owed a rebuild
     * @param damagedBlocks hull blocks holding partial integrity
     * @param breaches cells open to vacuum
     * @return the crew status
     */
    public static CrewStatusProjection of(List<SystemsShieldFace> shields, SystemsPowerSummary summary,
            List<SystemsReactorRow> reactors, int omittedReactors, int destroyedBlocks, int damagedBlocks,
            int breaches) {
        Map<ShieldRegion, SystemsShieldFace> byRegion = new EnumMap<>(ShieldRegion.class);
        for (SystemsShieldFace face : shields) {
            byRegion.put(face.region(), face);
        }
        List<Face> faces = new ArrayList<>(ShieldRegion.values().length);
        for (ShieldRegion region : ShieldRegion.values()) {
            SystemsShieldFace face = byRegion.get(region);
            faces.add(face == null ? new Face(region, false, false, false, 0)
                    : new Face(region, face.emitters() > 0, face.enabled(), face.collapsed(), face.chargePermille()));
        }
        Optional<Power> power = summary.available()
                ? Optional.of(new Power(summary.generationWatts(), summary.generationCapacityWatts(),
                        summary.demandWatts(), summary.servedWatts(), summary.storedPermille()))
                : Optional.empty();
        int running = 0;
        int hottest = 0;
        for (SystemsReactorRow reactor : reactors) {
            if (reactor.mode() == dev.voidcraft.model.power.ReactorMode.RUNNING) {
                running++;
            }
            hottest = Math.max(hottest, reactor.heatPermille());
        }
        return new CrewStatusProjection(faces, power, running, reactors.size() + omittedReactors, hottest,
                destroyedBlocks, damagedBlocks, breaches);
    }
}
