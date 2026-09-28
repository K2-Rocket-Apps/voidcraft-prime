package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.weapon.OwnHullLine;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #272 (ADR-0071): the pure bank-fire planner — arcs, sectors, readiness, fan-out and the interlock. */
class WeaponBankPlannerTest {

    private static final ShipKey SHIP = new ShipKey(1);
    private static final ModelVector BOW = new ModelVector(0, 0, 1);
    private static final WeaponBankPlanner.LineOfFire CLEAR = (candidate, aim) -> OwnHullLine.Verdict.CLEAR;

    private final ComponentRegistry registry = registry();
    private long tick = 1L;

    private static ComponentRegistry registry() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        WeaponTypes.registerInto(catalog);
        LauncherTypes.registerInto(catalog);
        return new ComponentRegistry(catalog);
    }

    /** A target {@code degrees} off the bow in the horizontal plane, a hundred metres out, from the origin. */
    private static Optional<ModelPoint> targetAt(double degrees) {
        double radians = Math.toRadians(degrees);
        return Optional.of(new ModelPoint(0.5 + 100 * Math.sin(radians), 0.5, 0.5 + 100 * Math.cos(radians)));
    }

    @Test
    @DisplayName("a phaser array bears within its class arc: 30, 45 and 60 degrees either side of its facing")
    void arcsByClass() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            int arc = WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, grade).arcToleranceMilliDegrees() / 1000;
            WeaponBankPlanner.Candidate array = readyPhaser(grade, BOW);
            assertEquals(1, plan(List.of(array), targetAt(arc - 2), AimMode.DESIGNATION).shots().size(),
                    grade + " bears " + (arc - 2) + " degrees off");
            WeaponBankPlanner.Plan outside = plan(List.of(array), targetAt(arc + 2), AimMode.DESIGNATION);
            assertEquals(List.of(FireRefusal.NOT_BEARING), reasons(outside), grade + " does not bear " + (arc + 2));
        }
    }

    @Test
    @DisplayName("a bearing array is laid on the target; a spinal fires along its axis; a turret within 5 degrees")
    void aimsFollowTheMount() {
        WeaponBankPlanner.Candidate array = readyPhaser(ComponentGrade.STANDARD, BOW);
        WeaponBankPlanner.Shot shot = plan(List.of(array), targetAt(20), AimMode.DESIGNATION).shots().get(0);
        ModelVector expected = targetAt(20).orElseThrow().minus(array.muzzle());
        assertEquals(0.0, WeaponBankPlanner.angleMilliDegrees(expected, shot.aim()), 1.0e-6);

        WeaponBankPlanner.Candidate spinal = weapon(WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL,
                ComponentGrade.STANDARD, BOW, ready(WeaponTuning.spinalDefaults()), new BlockCell(0, 0, 0));
        assertEquals(BOW, plan(List.of(spinal), Optional.of(new ModelPoint(0.5, 0.5, 90)), AimMode.DESIGNATION)
                .shots().get(0).aim(), "on its axis, a spinal fires along it");
        assertEquals(List.of(FireRefusal.NOT_BEARING),
                reasons(plan(List.of(spinal), targetAt(3), AimMode.DESIGNATION)), "a spinal has no arc");

        WeaponBankPlanner.Candidate turret = weapon(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, ComponentGrade.STANDARD,
                BOW, ready(WeaponTuning.beamDefaults()), new BlockCell(0, 0, 0));
        assertEquals(1, plan(List.of(turret), targetAt(4), AimMode.DESIGNATION).shots().size());
        assertEquals(List.of(FireRefusal.NOT_BEARING),
                reasons(plan(List.of(turret), targetAt(8), AimMode.DESIGNATION)));
    }

    @Test
    @DisplayName("a mount's sector is its forward's dominant axis, and its bank is (family, sector)")
    void banksComeFromTheRecord() {
        WeaponBankPlanner.Candidate port = readyPhaser(ComponentGrade.STANDARD, new ModelVector(1, 0, 0.2));
        assertEquals(new WeaponBank(BankFamily.PHASER, BankSector.PORT), port.bank());
        WeaponBankPlanner.Candidate ventral = readyPhaser(ComponentGrade.LIGHT, new ModelVector(0, -1, 0));
        assertEquals(new WeaponBank(BankFamily.PHASER, BankSector.VENTRAL), ventral.bank());
    }

    @Test
    @DisplayName("readiness comes first: offline, cycling, overheated and empty are refused by their own names")
    void readinessIsTheFirePathsOwn() {
        WeaponTuning tuning = WeaponTuning.phaserArrayDefaults();
        WeaponBankPlanner.Candidate offline = phaser(ComponentGrade.STANDARD, BOW, ready(tuning), false);
        WeaponBankPlanner.Candidate cycling = phaser(ComponentGrade.STANDARD, BOW,
                new WeaponState(tuning.capacitorCapacity(), 0, 5, ThermalAlarmLevel.NOMINAL), true);
        WeaponBankPlanner.Candidate hot = phaser(ComponentGrade.STANDARD, BOW,
                new WeaponState(tuning.capacitorCapacity(), tuning.trippingHeat(), 0, ThermalAlarmLevel.CRITICAL),
                true);
        WeaponBankPlanner.Candidate empty = phaser(ComponentGrade.STANDARD, BOW,
                new WeaponState(0, 0, 0, ThermalAlarmLevel.NOMINAL), true);
        WeaponBankPlanner.Plan plan = plan(List.of(offline, cycling, hot, empty), targetAt(0), AimMode.DESIGNATION);
        assertTrue(plan.shots().isEmpty());
        assertEquals(List.of(FireRefusal.INOPERATIVE, FireRefusal.COOLDOWN, FireRefusal.OVERHEATED,
                FireRefusal.NO_CHARGE), reasons(plan));
        assertEquals(0, plan.traces(), "a mount that cannot fire anyway is never traced");
    }

    @Test
    @DisplayName("nothing designated: DESIGNATION fires nothing; BORESIGHT fires every ready mount along its facing")
    void aimModes() {
        WeaponBankPlanner.Candidate array = readyPhaser(ComponentGrade.STANDARD, BOW);
        assertEquals(List.of(FireRefusal.NO_DESIGNATION),
                reasons(plan(List.of(array), Optional.empty(), AimMode.DESIGNATION)));
        WeaponBankPlanner.Shot blind = plan(List.of(array), Optional.empty(), AimMode.BORESIGHT).shots().get(0);
        assertEquals(BOW, blind.aim());
        WeaponBankPlanner.Shot aft = plan(List.of(array), targetAt(180), AimMode.BORESIGHT).shots().get(0);
        assertEquals(BOW, aft.aim(), "boresight ignores where the target is");
    }

    @Test
    @DisplayName("designation-or-boresight: a seat with a target fires at it; one without fires along the facing")
    void designationOrBoresight() {
        WeaponBankPlanner.Candidate array = readyPhaser(ComponentGrade.STANDARD, BOW);
        WeaponBankPlanner.Shot blind =
                plan(List.of(array), Optional.empty(), AimMode.DESIGNATION_OR_BORESIGHT).shots().get(0);
        assertEquals(BOW, blind.aim(), "no target: the bank fires along its facing");
        WeaponBankPlanner.Shot laid =
                plan(List.of(array), targetAt(20), AimMode.DESIGNATION_OR_BORESIGHT).shots().get(0);
        assertTrue(WeaponBankPlanner.angleMilliDegrees(BOW, laid.aim()) > 19_000, "a target: laid on it");
        assertEquals(List.of(FireRefusal.NOT_BEARING),
                reasons(plan(List.of(array), targetAt(170), AimMode.DESIGNATION_OR_BORESIGHT)),
                "a target out of arc is not bearing, never fired past");
        assertEquals(AimMode.BORESIGHT, AimMode.DESIGNATION_OR_BORESIGHT.resolve(false));
        assertEquals(AimMode.DESIGNATION, AimMode.DESIGNATION_OR_BORESIGHT.resolve(true));
        assertEquals(AimMode.BORESIGHT, AimMode.BORESIGHT.resolve(true));
    }

    @Test
    @DisplayName("a tube bears within 45 degrees of its facing and always needs a target to launch")
    void tubes() {
        WeaponBankPlanner.Candidate tube = launcher(BOW, 4);
        assertEquals(1, plan(List.of(tube), targetAt(40), AimMode.DESIGNATION).shots().size());
        assertEquals(BOW, plan(List.of(tube), targetAt(40), AimMode.DESIGNATION).shots().get(0).aim(),
                "the round leaves along the tube and steers from there");
        assertEquals(List.of(FireRefusal.NOT_BEARING), reasons(plan(List.of(tube), targetAt(50), AimMode.DESIGNATION)));
        assertEquals(List.of(FireRefusal.NO_DESIGNATION),
                reasons(plan(List.of(tube), Optional.empty(), AimMode.BORESIGHT)));
        assertEquals(List.of(FireRefusal.MAGAZINE_EMPTY),
                reasons(plan(List.of(launcher(BOW, 0)), targetAt(0), AimMode.DESIGNATION)));
    }

    @Test
    @DisplayName("a line that meets its own hull is refused OWN_HULL_IN_LINE, and one that cannot be read is too")
    void theInterlock() {
        WeaponBankPlanner.Candidate blocked = readyPhaser(ComponentGrade.STANDARD, BOW);
        WeaponBankPlanner.Candidate unread = readyPhaser(ComponentGrade.STANDARD, BOW);
        WeaponBankPlanner.Candidate clear = readyPhaser(ComponentGrade.STANDARD, BOW);
        WeaponBankPlanner.Plan plan = WeaponBankPlanner.plan(List.of(blocked, unread, clear), targetAt(0),
                AimMode.DESIGNATION, (candidate, aim) -> candidate == blocked ? OwnHullLine.Verdict.OWN_HULL
                        : candidate == unread ? OwnHullLine.Verdict.UNREADABLE : OwnHullLine.Verdict.CLEAR);
        assertEquals(List.of(clear.key()), plan.shots().stream().map(shot -> shot.candidate().key()).toList());
        assertEquals(List.of(FireRefusal.OWN_HULL_IN_LINE, FireRefusal.OWN_HULL_IN_LINE), reasons(plan));
        assertEquals(3, plan.traces());
    }

    @Test
    @DisplayName("one command traces at most 64 lines; the mounts after that are held, in the order named")
    void fanOut() {
        List<WeaponBankPlanner.Candidate> many = new ArrayList<>();
        for (int index = 0; index < 70; index++) {
            many.add(new WeaponBankPlanner.Candidate(new ComponentKey(1000 + index), FireMount.WEAPON, index + 1,
                    new WeaponBank(BankFamily.PHASER, BankSector.BOW), new ModelPoint(index, 0, 0), BOW, 45_000,
                    128.0, Optional.empty()));
        }
        WeaponBankPlanner.Plan plan = plan(many, targetAt(0), AimMode.BORESIGHT);
        assertEquals(WeaponBankPlanner.MAXIMUM_FAN_OUT, plan.shots().size());
        assertEquals(WeaponBankPlanner.MAXIMUM_FAN_OUT, plan.traces());
        assertEquals(6, plan.refusals().size());
        assertTrue(plan.refusals().stream().allMatch(refusal -> refusal.reason() == FireRefusal.FAN_OUT_LIMIT));
        assertEquals(new ComponentKey(1064), plan.refusals().get(0).candidate().key());
    }

    // ------------------------------------------------------------------------------ fixture

    private static WeaponBankPlanner.Plan plan(
            List<WeaponBankPlanner.Candidate> candidates, Optional<ModelPoint> target, AimMode aim) {
        return WeaponBankPlanner.plan(candidates, target, aim, CLEAR);
    }

    private static List<FireRefusal> reasons(WeaponBankPlanner.Plan plan) {
        return plan.refusals().stream().map(WeaponBankPlanner.Refusal::reason).toList();
    }

    private static WeaponState ready(WeaponTuning tuning) {
        return new WeaponState(tuning.capacitorCapacity(), 0, 0, ThermalAlarmLevel.NOMINAL);
    }

    private WeaponBankPlanner.Candidate readyPhaser(ComponentGrade grade, ModelVector facing) {
        return phaser(grade, facing, ready(WeaponTuning.forKind(WeaponKind.PHASER_ARRAY, grade)), true);
    }

    private WeaponBankPlanner.Candidate phaser(
            ComponentGrade grade, ModelVector facing, WeaponState charged, boolean operational) {
        ComponentRecord record = registry.registerGraded(SHIP, WeaponTypes.PHASER_ARRAY, grade,
                new ComponentPlacement(new BlockCell(0, 0, 0), facing), grade.freshHealth(),
                operational ? ComponentOperatingState.OPERATIONAL : ComponentOperatingState.INOPERATIVE,
                Optional.of(new WeaponExtension(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, 500, charged)),
                ComponentCause.FIXTURE, new TickStamp(tick++)).orElseThrow();
        return WeaponBankPlanner.weapon(record, WeaponBankIndex.bankOf(record).orElseThrow(), 1);
    }

    private WeaponBankPlanner.Candidate weapon(
            dev.voidcraft.model.component.ComponentTypeId type, WeaponKind kind, ComponentGrade grade,
            ModelVector facing, WeaponState state, BlockCell cell) {
        ComponentRecord record = registry.registerGraded(SHIP, type, grade, new ComponentPlacement(cell, facing),
                grade.freshHealth(), ComponentOperatingState.OPERATIONAL,
                Optional.of(new WeaponExtension(type, kind, 500, state)), ComponentCause.FIXTURE,
                new TickStamp(tick++)).orElseThrow();
        return WeaponBankPlanner.weapon(record, WeaponBankIndex.bankOf(record).orElseThrow(), 1);
    }

    private WeaponBankPlanner.Candidate launcher(ModelVector facing, int rounds) {
        ComponentRecord tube = registry.register(SHIP, LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(new BlockCell(0, 0, 0), facing), ComponentGrade.STANDARD.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        LauncherState.initial())),
                ComponentCause.FIXTURE, new TickStamp(tick++)).orElseThrow();
        ComponentRecord magazine = registry.register(SHIP, LauncherTypes.MAGAZINE,
                new ComponentPlacement(new BlockCell(1, 0, 0), facing), ComponentGrade.STANDARD.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.of(tube.key()),
                        MunitionKind.TORPEDO, new MagazineState(rounds, 0, MunitionKind.TORPEDO))),
                ComponentCause.FIXTURE, new TickStamp(tick++)).orElseThrow();
        return WeaponBankPlanner.launcher(tube, Optional.of(magazine), WeaponBankIndex.bankOf(tube).orElseThrow(), 1);
    }
}
