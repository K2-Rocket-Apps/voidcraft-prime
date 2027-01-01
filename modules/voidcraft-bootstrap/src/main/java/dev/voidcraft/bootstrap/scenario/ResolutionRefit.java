package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** The same component grade ladder as the Endeavours, applied to the Resolution's own layout. */
enum ResolutionRefit {
    ONE("", ComponentGrade.STANDARD),
    TWO("2", ComponentGrade.CAPITAL),
    THREE("3", ComponentGrade.STANDARD),
    FOUR("4", ComponentGrade.SUPERCAPITAL),
    FIVE("5", ComponentGrade.STRATEGIC);

    static final ArenaPlan ARENA = new ArenaPlan(-17, 17, -30, 30, 18);
    static final int STANDARD_CORE_CAP_WATTS = SandboxScenario.STANDARD_CORE_CAP_WATTS;

    final ShipOption option;
    final ComponentGrade grade;

    ResolutionRefit(String suffix, ComponentGrade grade) {
        this.grade = grade;
        String name = suffix.isEmpty() ? ResolutionHull.SHIP_NAME : ResolutionHull.SHIP_NAME + " " + suffix;
        option = new ShipOption("resolution" + suffix, name,
                "55 m, two decks, two reactor plants and one tie breaker; " + grade + " refit");
    }

    static Optional<ResolutionRefit> byId(String id) {
        return Arrays.stream(values()).filter(refit -> refit.option.id().equals(id)).findFirst();
    }

    /**
     * Her design as this version builds it. Supercapital and strategic plate is heavier, and most of it is aft, so 4
     * and 5 carry their aft lift rows and their dorsal engines further aft, under her centre of mass. Each engine
     * trades cells with the plate or marking it moves onto: no block is added or lost, and the buses stay.
     */
    Blueprint design() {
        Blueprint design = ResolutionHull.designBlueprint();
        switch (this) {
            case FOUR -> {
                swap(design, liftCells(ResolutionHull.LIFT), liftCells(LIFT_FOUR));
                swap(design, dorsalCells(ResolutionHull.DORSAL), dorsalCells(DORSAL_FOUR));
            }
            case FIVE -> {
                swap(design, liftCells(ResolutionHull.LIFT), liftCells(LIFT_FIVE));
                swap(design, dorsalCells(ResolutionHull.DORSAL), dorsalCells(DORSAL_FIVE));
            }
            default -> {}
        }
        return design;
    }

    /** Lift rows as {@link ResolutionHull#LIFT} writes them: the aft rows either side of the bus at z -10, not -7. */
    static final int[][] LIFT_FOUR = {{-9, 1, 3, 5}, {-8, 1, 2, 3, 4, 5}, {9, 1, 2, 3, 4}, {11, 1, 2, 3, 4}},
            LIFT_FIVE = {{-9, 1, 2, 3, 4, 5}, {-8, 1, 3, 5}, {9, 1, 2, 3, 4}, {11, 1, 2, 3, 4}};

    static final int[] DORSAL_FOUR = {-1, 1, 3}, DORSAL_FIVE = {-1, 1, 2};

    static List<BlockCell> liftCells(int[][] rows) {
        List<BlockCell> cells = new ArrayList<>();
        for (int side : new int[] {-1, 1}) {
            for (int[] row : rows) {
                for (int i = 1; i < row.length; i++) {
                    cells.add(new BlockCell(side * row[i], 1, row[0]));
                }
            }
        }
        return cells;
    }

    static List<BlockCell> dorsalCells(int[] rows) {
        List<BlockCell> cells = new ArrayList<>();
        for (int side : new int[] {-1, 1}) {
            for (int z : rows) {
                cells.add(new BlockCell(side, 10, z));
            }
        }
        return cells;
    }

    /** Moves the blocks at {@code from} to {@code to}, and what stood at {@code to} back to the cells left. */
    private static void swap(Blueprint design, List<BlockCell> from, List<BlockCell> to) {
        List<BlockCell> leaving = from.stream().filter(cell -> !to.contains(cell)).sorted(CELL_ORDER).toList();
        List<BlockCell> arriving = to.stream().filter(cell -> !from.contains(cell)).sorted(CELL_ORDER).toList();
        if (leaving.size() != arriving.size()) {
            throw new IllegalStateException("engine moves must keep the count: " + leaving + " to " + arriving);
        }
        for (int i = 0; i < leaving.size(); i++) {
            Blueprint.Placement engine = design.blocks().get(leaving.get(i));
            Blueprint.Placement other = design.blocks().get(arriving.get(i));
            if (engine == null || other == null) {
                throw new IllegalStateException("an engine moves only onto hull: " + leaving.get(i) + " to "
                        + arriving.get(i));
            }
            place(design, arriving.get(i), engine);
            place(design, leaving.get(i), other);
        }
    }

    private static final java.util.Comparator<BlockCell> CELL_ORDER = java.util.Comparator
            .comparingInt(BlockCell::x).thenComparingInt(BlockCell::y).thenComparingInt(BlockCell::z);

    private static void place(Blueprint design, BlockCell cell, Blueprint.Placement placement) {
        placement.facing().ifPresentOrElse(facing -> design.set(cell, placement.type(), facing),
                () -> design.set(cell, placement.type()));
    }

    Blueprint blueprint() {
        Blueprint design = design();
        Blueprint result = EndeavourRefit.refit(design, grade);
        design.rooms().forEach(result::name);
        if (this == ONE) {
            matchOriginalLightEquipment(design, result);
        }
        if (!grade.aboveCapital()) {
            for (BlockCell core : ResolutionHull.CORES) {
                result.set(core, EndeavourHull.CAPITAL_CORE);
            }
            // A class up under each plant's cores, in the lower deck's floor and the main deck's: the plain trunk
            // alone cannot carry a capital Resolution's guns, coils and scanners, and its tie trips under them.
            for (int z = -13; z <= -4; z++) {
                result.set(new BlockCell(0, 1, z), PowerTypes.CONDUIT_SUPERCAPITAL_BLOCK);
                result.set(new BlockCell(0, 5, z), PowerTypes.CONDUIT_SUPERCAPITAL_BLOCK);
            }
        }
        var catalog = OriginalHulls.catalog();
        for (var reserved : ResolutionHull.reservedCells()) {
            // Once registered, the design's planned block stays, refitted with the rest of the hull.
            if (catalog.find(reserved.planned()).isPresent()) {
                continue;
            }
            if (reserved.air()) {
                result.clear(reserved.cell());
            } else {
                result.set(reserved.cell(), ScenarioHulls.PLATING);
            }
        }
        return result;
    }

    private static void matchOriginalLightEquipment(Blueprint design, Blueprint result) {
        var source = EndeavourHull.blueprint();
        EndeavourRefit.FAMILIES.forEach((standard, grades) -> {
            if (!grades.contains(ComponentGrade.LIGHT)) {
                return;
            }
            BlockTypeId light = GradedBlocks.variant(standard, ComponentGrade.LIGHT);
            if (source.blocks().values().stream().noneMatch(p -> p.type().equals(light))) {
                return;
            }
            design.blocks().forEach((cell, placement) -> {
                if (GradedBlocks.isVariantOf(placement.type(), standard, grades)) {
                    placement.facing().ifPresentOrElse(facing -> result.set(cell, light, facing),
                            () -> result.set(cell, light));
                }
            });
        });
    }

    ScenarioBuild.Fitted fitted() {
        return ScenarioBuild.fitted(List.of(StationRoles.HELM, StationRoles.ENGINEERING, StationRoles.TACTICAL),
                PowerTypes.GENERATOR, 8, PowerTypes.BREAKER, 1, PowerTypes.STORAGE, 2);
    }

    SandboxScenario.Keeper keeper() {
        return new SandboxScenario.Keeper(option.name(), List.of(new SandboxScenario.AirlockSite(
                "lower deck airlock", new BlockCell(-4, 1, 5), ResolutionRefit::zone)));
    }

    private static SandboxScenario.Zone zone(ModelPoint point) {
        if (point.z() < 3 || point.z() >= 6 || point.y() < 0 || point.y() >= 4) {
            return SandboxScenario.Zone.ELSEWHERE;
        }
        if (point.x() >= -9 && point.x() < -5) {
            return SandboxScenario.Zone.OUTSIDE;
        }
        if (point.x() >= -5 && point.x() < -3) {
            return SandboxScenario.Zone.LOCK;
        }
        return point.x() >= -3 && point.x() <= 1 ? SandboxScenario.Zone.INSIDE : SandboxScenario.Zone.ELSEWHERE;
    }

    List<ScenarioStep> build(CrewedShip ship, int dx, int dz, Blueprint blueprint,
            ScenarioBuild.Fitted fitted, boolean pad) {
        // Each version's labels are its own, so a spawn's steps name which Resolution they build.
        String label = option.id();
        List<ScenarioStep> steps = new ArrayList<>();
        if (pad) {
            steps.add(ScenarioBuild.pad(ScenarioLifecycle.SETUP, label + "-pad", run -> {
                BlockCell centre = run.context().requireSite().cell(dx, 0, dz);
                return BlockRegion.between(centre.offset(-15, 0, -28), centre.offset(15, 0, 28));
            }));
        }
        steps.addAll(ScenarioBuild.ship(ScenarioLifecycle.SETUP, ship.name(),
                run -> run.context().requireSite().cell(dx, 1, dz), (run, built) -> built.plateCentre(),
                (run, built) -> blueprint, fitted));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, label + "-crew", ship,
                java.util.EnumSet.of(CombatSteps.Station.ENGINEERING, CombatSteps.Station.HELM)));
        steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, label + "-cores", ship, STANDARD_CORE_CAP_WATTS));
        steps.add(SandboxScenario.fullPowerVertical(label + "-vertical", ship));
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, label + "-free", "release the setup stations", run -> {
            var context = run.context();
            context.crew().release(ship.engineer(), context.now());
            context.crew().release(ship.pilot(), context.now());
            ship.engineer = null;
            ship.pilot = null;
        }));
        return steps;
    }
}
