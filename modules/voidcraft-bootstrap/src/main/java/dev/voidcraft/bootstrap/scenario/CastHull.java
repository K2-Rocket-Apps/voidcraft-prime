package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.station.StationRoles;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * The hulls a scenario can cast in its roles (ADR-0138): each one's choice as the cast picker shows it, the name it
 * goes by in a run, its stock blocks and fitting, and how a run builds it at an offset from the arena origin.
 *
 * <p>Every build is one this codebase already makes: the sandbox's Endeavour and Strake with their setup engineer, the
 * Halcyon's own, and {@link ScenarioBuild#ship} for the purpose-built hulls. A scenario that needs a hull to carry
 * more for a role (tractor emitters, a core to feed them) passes a refit of {@link #blueprint()}; what the refit is
 * stays in the scenario that needs it.
 */
enum CastHull {

    /** {@link TowScenario#tug()}: three tractor emitters, Helm, Tactical and Engineering. */
    TUG(new ShipOption("tug", TowScenario.TUG,
            "tow's purpose-built tug, 15 m: three standard tractor emitters (astern, ahead, to port), two reactor"
                    + " cores, two main engines"), TowScenario.TUG),
    /** {@link TowScenario#drone()}: a dead block of stone. */
    DRONE(new ShipOption("drone", TowScenario.DRONE,
            "a dead 3 by 2 by 3 block of stone on a plate: no power, nobody aboard"), TowScenario.DRONE),
    /** {@link TowScenario#corvette()}: one main engine and a Helm console. */
    CORVETTE(new ShipOption("corvette", TowScenario.CORVETTE,
            "light runner, 11 m: one main engine astern, two generators, a Helm console"), TowScenario.CORVETTE),
    /** {@link ScenarioHulls#bastion()}: six shield emitters on a mast. */
    BASTION(new ShipOption("bastion", TowScenario.BASTION,
            "shield-stress target, 16 m tall: six shield emitters, uncrewed"), TowScenario.BASTION),
    /** The Halcyon-class runabout (ADR-0130). */
    HALCYON(new ShipOption("halcyon", HalcyonHull.SHIP_NAME,
            "single-seat runabout, 23 m: six light shield emitters, light phasers, one Conn seat"),
            HalcyonHull.SHIP_NAME),
    /** Issue #31's six-deck cascade warship, as {@code dogfight} builds her. */
    RESOLUTE(new ShipOption("resolute", DogfightScenario.RESOLUTE,
            "dogfight's cascade warship, six decks: spinal mount, torpedo tube, two shield emitters, every crew"
                    + " console, a designed Deck 6 power run for damage control"), DogfightScenario.RESOLUTE),
    /** Issue #171's raider, laid with its mounts level with the point it fights at. */
    RAIDER(new ShipOption("raider", DogfightScenario.RAIDER,
            "dogfight's raider: spinal mount and torpedo tube laid on its enemy, four shield emitters, Tactical and"
                    + " Engineering crew"), DogfightScenario.RAIDER),
    /** The sandbox's Endeavour. */
    ENDEAVOUR(CommandShips.ENDEAVOUR, SandboxScenario.ENDEAVOUR),
    RESOLUTION(ResolutionRefit.ONE.option, ResolutionRefit.ONE.option.name()),
    RESOLUTION_2(ResolutionRefit.TWO.option, ResolutionRefit.TWO.option.name()),
    RESOLUTION_3(ResolutionRefit.THREE.option, ResolutionRefit.THREE.option.name()),
    RESOLUTION_4(ResolutionRefit.FOUR.option, ResolutionRefit.FOUR.option.name()),
    RESOLUTION_5(ResolutionRefit.FIVE.option, ResolutionRefit.FIVE.option.name()),
    /** The sandbox's USS Strake. */
    STRAKE(CommandShips.STRAKE, SandboxScenario.STRAKE),
    /**
     * The USS Tempest (Issue #337): streamed from her generated plan, as the sandbox builds her, so she has no
     * {@link #blueprint()}; a scenario that casts her builds her with {@code CoscoSandbox.build}.
     */
    TEMPEST(CommandShips.TEMPEST, dev.voidcraft.bootstrap.scenario.cosco.HullProfile.TEMPEST.shipKey());

    private final ShipOption option;
    private final String shipName;
    private BlockRegion bounds;

    CastHull(ShipOption option, String shipName) {
        this.option = option;
        this.shipName = shipName;
    }

    /** @return the choice as the cast picker shows it */
    ShipOption option() {
        return option;
    }

    /** @return the name a run gives the hull when only one of it is cast */
    String shipName() {
        return shipName;
    }

    /**
     * @param id a ship id
     * @return the hull of that id
     */
    static Optional<CastHull> byId(String id) {
        return Arrays.stream(values()).filter(hull -> hull.option.id().equals(id)).findFirst();
    }

    /**
     * The hull a run cast in a role: what the start named, or the role's default, which is also what a run started
     * outside the manager (with no cast settled) is given.
     *
     * @param run the run
     * @param role the role's id
     * @param fallback the role's default
     * @return the hull
     */
    static CastHull cast(ScenarioRun run, String role, CastHull fallback) {
        return run.context().request().castIn(role)
                .map(id -> byId(id).orElseThrow(() -> new ScenarioException("no hull called " + id)))
                .orElse(fallback);
    }

    /**
     * @param hulls the hulls a role offers, its default first
     * @return their choices, in that order
     */
    static List<ShipOption> options(CastHull... hulls) {
        return Arrays.stream(hulls).map(CastHull::option).toList();
    }

    /** @return the stock blocks, relative to the plate centre, bow along {@code +Z} */
    Blueprint blueprint() {
        return switch (this) {
            case TUG -> TowScenario.tug();
            case DRONE -> TowScenario.drone();
            case CORVETTE -> TowScenario.corvette();
            case BASTION -> ScenarioHulls.bastion();
            case HALCYON -> HalcyonHull.blueprint();
            case ENDEAVOUR -> EndeavourHull.blueprint();
            case RESOLUTION, RESOLUTION_2, RESOLUTION_3, RESOLUTION_4, RESOLUTION_5 -> resolution().blueprint();
            case STRAKE -> StrakeHull.blueprint();
            case RESOLUTE -> ScenarioHulls.warship();
            // Laid on the hull it fights, so its mounts' height is the fight's; this is its stock lay, for its size.
            case RAIDER -> ScenarioHulls.raider(new ScenarioHulls.RaiderLayout(DogfightScenario.RAIDER_STOCK_LAUNCHER_Y,
                    0));
            case TEMPEST -> throw streamed();
        };
    }

    /** @return what discovery must author on the stock hull before it counts as built */
    ScenarioBuild.Fitted fitted() {
        return switch (this) {
            case TUG -> ScenarioBuild.fitted(
                    List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING),
                    TractorTypes.EMITTER, 3, PowerTypes.GENERATOR, 2, ThrusterTypes.MANEUVERING_THRUSTER, 6,
                    ThrusterTypes.MAIN_ENGINE, 2);
            case DRONE -> ScenarioBuild.fitted(List.of());
            case CORVETTE -> ScenarioBuild.fitted(List.of(StationRoles.HELM), ThrusterTypes.MAIN_ENGINE, 1,
                    ThrusterTypes.MANEUVERING_THRUSTER, 2, PowerTypes.GENERATOR, 2);
            case BASTION -> ScenarioBuild.fitted(List.of(), PowerTypes.GENERATOR,
                    ScenarioHulls.BASTION_GENERATORS.size(), ShieldEmitterTypes.EMITTER, 6);
            case HALCYON -> HalcyonHull.fitted();
            case RESOLUTION, RESOLUTION_2, RESOLUTION_3, RESOLUTION_4, RESOLUTION_5 -> resolution().fitted();
            case ENDEAVOUR -> SandboxScenario.fitted();
            case STRAKE -> StrakeHull.fitted();
            case RESOLUTE -> DogfightScenario.warshipFitted();
            case RAIDER -> DogfightScenario.raiderFitted();
            case TEMPEST -> throw streamed();
        };
    }

    /**
     * The cap a crew's engineer puts on the hull's standard reactor cores (#241), or none for a hull with no standard
     * core to cap.
     *
     * @return the watts, or empty
     */
    OptionalInt capWatts() {
        return switch (this) {
            case TUG -> OptionalInt.of(TowScenario.CORE_CAP_WATTS);
            case STRAKE -> OptionalInt.of(SandboxScenario.STRAKE_CORE_CAP_WATTS);
            case RESOLUTE, RAIDER -> OptionalInt.of(DogfightScenario.CORE_CAP_WATTS);
            // Her capital cores are coolable at their whole rating, as the Halcyon's light one is.
            case DRONE, CORVETTE, BASTION, HALCYON, TEMPEST, ENDEAVOUR,
                    RESOLUTION, RESOLUTION_2, RESOLUTION_3, RESOLUTION_4, RESOLUTION_5 -> OptionalInt.empty();
        };
    }

    /**
     * The cell of the hull its damage controller works nearest first: the Resolute's designed Deck 6 power run, or a
     * hull's breaker, where its trunk is.
     *
     * @return the cell, plate-relative
     */
    BlockCell repairNear() {
        return switch (this) {
            case RESOLUTE -> dev.voidcraft.bootstrap.devcommand.DevCascadeHull.CRITICAL_CONDUIT_CELL;
            case ENDEAVOUR -> EndeavourHull.BREAKER;
            case RESOLUTION, RESOLUTION_2, RESOLUTION_3, RESOLUTION_4, RESOLUTION_5 -> ResolutionHull.BREAKER;
            case STRAKE -> StrakeHull.BREAKER;
            case TUG, DRONE, CORVETTE, BASTION, HALCYON, RAIDER, TEMPEST -> new BlockCell(0, 1, 0);
        };
    }

    /** @return the stock hull's blocks' bounds, plate-relative */
    BlockRegion bounds() {
        if (bounds == null) {
            bounds = boundsOf(blueprint());
        }
        return bounds;
    }

    /**
     * How a run builds the hull.
     *
     * <p>The Endeavour and the Strake are built as the sandbox builds them, pad and setup engineer included; the
     * Halcyon as {@code ship spawn} builds her, on her own pad; and every other hull on its plate with
     * {@link ScenarioBuild#ship}, on whatever pad the scenario lays for it.
     *
     * @param ship its crew record, whose name is its name in the run
     * @param prefix put before the labels of any step that is not already its by name
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param blueprint its blocks: {@link #blueprint()} or a refit of it
     * @param fitted what discovery must author: {@link #fitted()} or the refit's
     * @param pad whether the Endeavour, the Strake and the Halcyon lay their own pads; a scenario that lays every
     *     pad itself passes false, since one pad may not be laid over another
     * @return the setup steps
     */
    List<ScenarioStep> build(CrewedShip ship, String prefix, int dx, int dz, Blueprint blueprint,
            ScenarioBuild.Fitted fitted, boolean pad) {
        return build(ship, prefix, dx, dz, blueprint, fitted, pad, BlockFacing.SOUTH);
    }

    /**
     * {@link #build(CrewedShip, String, int, int, Blueprint, ScenarioBuild.Fitted, boolean)} with the hull turned so
     * that her bow faces {@code bow} once she is assembled; the Endeavour and the Strake only, which the sandbox's
     * builds turn.
     *
     * @param ship its crew record
     * @param prefix put before the labels of any step that is not already its by name
     * @param dx blocks east of the arena origin
     * @param dz blocks south of the arena origin
     * @param blueprint its blocks
     * @param fitted what discovery must author
     * @param pad whether it lays its own pad
     * @param bow where her bow points in the world
     * @return the setup steps
     */
    List<ScenarioStep> build(CrewedShip ship, String prefix, int dx, int dz, Blueprint blueprint,
            ScenarioBuild.Fitted fitted, boolean pad, BlockFacing bow) {
        if (bow != BlockFacing.SOUTH && this != ENDEAVOUR && this != STRAKE) {
            throw new IllegalArgumentException(this + " is only built facing south");
        }
        return switch (this) {
            case ENDEAVOUR -> SandboxScenario.endeavour(ship, prefix, dx, dz, bow, pad, blueprint, fitted);
            case RESOLUTION, RESOLUTION_2, RESOLUTION_3, RESOLUTION_4, RESOLUTION_5 ->
                    resolution().build(ship, dx, dz, blueprint, fitted, pad);
            case STRAKE -> SandboxScenario.strake(ship, prefix, dx, dz, bow, pad, blueprint, fitted);
            case HALCYON -> HalcyonHull.build(ship, prefix, dx, dz, blueprint, fitted, pad);
            case TUG, DRONE, CORVETTE, BASTION -> ScenarioBuild.ship(ScenarioLifecycle.SETUP, ship.name(),
                    r -> r.context().requireSite().cell(dx, 1, dz), (r, built) -> built.plateCentre(),
                    (r, built) -> blueprint, fitted);
            case RESOLUTE -> DogfightScenario.warship(ScenarioLifecycle.SETUP, ship.name(),
                    r -> r.context().requireSite().cell(dx, 1, dz), 70);
            case RAIDER -> throw new ScenarioException(ship.name() + " is laid on the hull it fights;"
                    + " DogfightScenario.raider builds it");
            case TEMPEST -> throw streamed();
        };
    }

    private ResolutionRefit resolution() {
        return ResolutionRefit.byId(option.id()).orElseThrow();
    }

    private ScenarioException streamed() {
        return new ScenarioException(shipName + " is streamed from her plan; CoscoSandbox.build builds her");
    }

    // ------------------------------------------------------------------ refits

    /**
     * A blueprint with every shield emitter, of any class, replaced by plating: a beam is refused by a charged face
     * ({@code TARGET_SHIELDED}), so a hull cast to be held by one carries none.
     *
     * @param blueprint the blocks
     * @return a copy without shield emitters
     */
    static Blueprint unshielded(Blueprint blueprint) {
        Blueprint copy = new Blueprint();
        for (Map.Entry<BlockCell, Blueprint.Placement> each : blueprint.blocks().entrySet()) {
            Blueprint.Placement placement = each.getValue();
            if (isShieldEmitter(placement.type())) {
                copy.set(each.getKey(), ScenarioHulls.PLATING);
            } else if (placement.facing().isPresent()) {
                copy.set(each.getKey(), placement.type(), placement.facing().orElseThrow());
            } else {
                copy.set(each.getKey(), placement.type());
            }
        }
        return copy;
    }

    /**
     * @param fitted a fitting
     * @return the fitting without its shield emitters
     */
    static ScenarioBuild.Fitted withoutShields(ScenarioBuild.Fitted fitted) {
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>(fitted.components());
        components.remove(ShieldEmitterTypes.EMITTER);
        return new ScenarioBuild.Fitted(components, fitted.stations());
    }

    /**
     * @param fitted a fitting
     * @param type a component type
     * @param more how many more of it the refit adds
     * @return the fitting with them
     */
    static ScenarioBuild.Fitted plus(ScenarioBuild.Fitted fitted, ComponentTypeId type, int more) {
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>(fitted.components());
        components.merge(type, more, Integer::sum);
        return new ScenarioBuild.Fitted(components, fitted.stations());
    }

    private static boolean isShieldEmitter(BlockTypeId type) {
        BlockTypeId standard = ShieldEmitterTypes.EMITTER_BLOCK;
        return type.namespace().equals(standard.namespace())
                && (type.path().equals(standard.path()) || type.path().startsWith(standard.path() + "_"));
    }

    /**
     * Names a run gives the hulls it casts: each hull's own, and a number after the second of the same.
     *
     * @param hulls the hulls in role order
     * @return their names, in that order
     */
    static List<String> names(List<CastHull> hulls) {
        Map<CastHull, Integer> seen = new LinkedHashMap<>();
        return hulls.stream().map(hull -> {
            int count = seen.merge(hull, 1, Integer::sum);
            return count == 1 ? hull.shipName() : hull.shipName() + " " + count;
        }).toList();
    }

    static BlockRegion boundsOf(Blueprint blueprint) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : blueprint.blocks().keySet()) {
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        return BlockRegion.between(new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ));
    }

    @Override
    public String toString() {
        return option.id().toUpperCase(Locale.ROOT);
    }
}
