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

    Blueprint blueprint() {
        Blueprint design = ResolutionHull.designBlueprint();
        Blueprint result = EndeavourRefit.refit(design, grade);
        design.rooms().forEach(result::name);
        if (this == ONE) {
            matchOriginalLightEquipment(design, result);
        }
        if (!grade.aboveCapital()) {
            for (BlockCell core : ResolutionHull.CORES) {
                result.set(core, EndeavourHull.CAPITAL_CORE);
            }
            for (int z = -13; z <= -4; z++) {
                result.set(new BlockCell(0, 1, z), PowerTypes.CONDUIT_SUPERCAPITAL_BLOCK);
            }
        }
        var catalog = OriginalHulls.catalog();
        for (var reserved : ResolutionHull.WARP_CELLS) {
            if (catalog.find(reserved.planned()).isPresent()) {
                continue; // a registered block (the drive cores, ADR-0185) stays, refitted to her class
            }
            if (reserved.air()) {
                result.clear(reserved.cell());
            } else {
                result.set(reserved.cell(), ScenarioHulls.PLATING);
            }
        }
        for (var reserved : ResolutionHull.SENSOR_CELLS) {
            if (catalog.find(reserved.planned()).isEmpty()) {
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
