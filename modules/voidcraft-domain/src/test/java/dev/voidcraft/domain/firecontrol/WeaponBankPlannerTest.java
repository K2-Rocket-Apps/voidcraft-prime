package dev.voidcraft.domain.firecontrol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
    @DisplayName("a phaser array bears within its class arc: 60, 75 and 90 degrees either side of its facing")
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
    @DisplayName("touching arrays facing one way are a strip: it fires once, from the segment nearest the target")
    void aStripFiresOnceFromItsNearestSegment() {
        WeaponBankPlanner.Candidate west = phaserAt(new BlockCell(-1, 0, 0), BOW, true);
        WeaponBankPlanner.Candidate middle = phaserAt(new BlockCell(0, 0, 0), BOW, true);
        WeaponBankPlanner.Candidate east = phaserAt(new BlockCell(1, 1, 0), BOW, true);
        Optional<ModelPoint> eastward = Optional.of(new ModelPoint(60.5, 0.5, 80.5));
        WeaponBankPlanner.Plan plan = plan(List.of(west, middle, east), eastward, AimMode.DESIGNATION);
        assertEquals(List.of(east.key()), plan.shots().stream().map(shot -> shot.candidate().key()).toList(),
                "one beam, from the segment nearest the target");
        assertTrue(plan.refusals().isEmpty(), "the rest of the strip holds its charge; nothing is refused");
        assertEquals(1, plan.traces());

        // Its nearest segment's line meets the hull: the next segment along fires instead.
        WeaponBankPlanner.Plan blocked = WeaponBankPlanner.plan(List.of(west, middle, east), eastward,
                AimMode.DESIGNATION, (candidate, aim) -> candidate == east ? OwnHullLine.Verdict.OWN_HULL
                        : OwnHullLine.Verdict.CLEAR);
        assertEquals(List.of(middle.key()), blocked.shots().stream().map(shot -> shot.candidate().key()).toList());
        assertEquals(2, blocked.traces());

        // Nothing bears: the strip is refused once, not once a segment.
        WeaponBankPlanner.Plan astern = plan(List.of(west, middle, east), targetAt(180), AimMode.DESIGNATION);
        assertEquals(List.of(FireRefusal.NOT_BEARING), reasons(astern));
    }

    @Test
    @DisplayName("a cooling segment is passed over, and a strip with none clear says why its best segment could not")
    void aStripFiresFromWhicheverSegmentIsReady() {
        WeaponTuning tuning = WeaponTuning.phaserArrayDefaults();
        WeaponBankPlanner.Candidate cooling = phaserAt(new BlockCell(4, 0, 0), BOW,
                new WeaponState(tuning.capacitorCapacity(), 0, 5, ThermalAlarmLevel.NOMINAL));
        WeaponBankPlanner.Candidate ready = phaserAt(new BlockCell(3, 0, 0), BOW, true);
        Optional<ModelPoint> ahead = Optional.of(new ModelPoint(40.5, 0.5, 80.5));
        assertEquals(List.of(ready.key()), plan(List.of(ready, cooling), ahead, AimMode.DESIGNATION).shots().stream()
                .map(shot -> shot.candidate().key()).toList(), "the cooling segment is nearer, the ready one fires");

        WeaponBankPlanner.Plan walled = WeaponBankPlanner.plan(List.of(ready, cooling), ahead, AimMode.DESIGNATION,
                (candidate, aim) -> OwnHullLine.Verdict.OWN_HULL);
        assertEquals(List.of(FireRefusal.OWN_HULL_IN_LINE), reasons(walled));
    }

    @Test
    @DisplayName("arrays facing different ways, or not touching, are separate strips; boresight fires every segment")
    void stripsAreTouchingAndAlike() {
        WeaponBankPlanner.Candidate bow = phaserAt(new BlockCell(10, 0, 0), BOW, true);
        WeaponBankPlanner.Candidate dorsal = phaserAt(new BlockCell(11, 0, 0), new ModelVector(0, 1, 0), true);
        WeaponBankPlanner.Candidate apart = phaserAt(new BlockCell(13, 0, 0), BOW, true);
        assertTrue(WeaponBankPlanner.strips(List.of(bow, dorsal, apart)).isEmpty());
        Optional<ModelPoint> high = Optional.of(new ModelPoint(11.5, 60.5, 60.5));
        assertEquals(3, plan(List.of(bow, dorsal, apart), high, AimMode.DESIGNATION).shots().size());

        WeaponBankPlanner.Candidate next = phaserAt(new BlockCell(14, 0, 0), BOW, true);
        assertEquals(2, WeaponBankPlanner.strips(List.of(apart, next)).size(), "each member is keyed");
        assertEquals(2, plan(List.of(apart, next), Optional.empty(), AimMode.BORESIGHT).shots().size());
    }

    @Test
    @DisplayName("one command traces at most MAXIMUM_FAN_OUT lines; the mounts after that are held, in order")
    void fanOut() {
        List<WeaponBankPlanner.Candidate> many = new ArrayList<>();
        for (int index = 0; index < WeaponBankPlanner.MAXIMUM_FAN_OUT + 6; index++) {
            many.add(new WeaponBankPlanner.Candidate(new ComponentKey(1000 + index), FireMount.WEAPON, index + 1,
                    new WeaponBank(BankFamily.PHASER, BankSector.BOW), new ModelPoint(index, 0, 0), BOW, 45_000,
                    128.0, Optional.empty()));
        }
        WeaponBankPlanner.Plan plan = plan(many, targetAt(0), AimMode.BORESIGHT);
        assertEquals(WeaponBankPlanner.MAXIMUM_FAN_OUT, plan.shots().size());
        assertEquals(WeaponBankPlanner.MAXIMUM_FAN_OUT, plan.traces());
        assertEquals(6, plan.refusals().size());
        assertTrue(plan.refusals().stream().allMatch(refusal -> refusal.reason() == FireRefusal.FAN_OUT_LIMIT));
        assertEquals(new ComponentKey(1000 + WeaponBankPlanner.MAXIMUM_FAN_OUT),
                plan.refusals().get(0).candidate().key());
    }

    @Test
    @DisplayName("EVERY_HOSTILE: mounts on the target fire at it, the rest at another hostile they bear on, once each")
    void everyHostileFiresTheLeftoverMountsAtTheNextTarget() {
        ModelVector aft = new ModelVector(0, 0, -1);
        WeaponBankPlanner.Candidate bow = phaserAt(new BlockCell(20, 0, 0), BOW, true);
        WeaponBankPlanner.Candidate stern = phaserAt(new BlockCell(22, 0, 0), aft, true);
        WeaponBankPlanner.Candidate stripA = phaserAt(new BlockCell(24, 0, 0), aft, true);
        WeaponBankPlanner.Candidate stripB = phaserAt(new BlockCell(25, 0, 0), aft, true);
        WeaponBankPlanner.Candidate tube = launcher(BOW, 4);
        List<WeaponBankPlanner.Candidate> all = List.of(bow, stern, stripA, stripB, tube);
        ModelPoint ahead = targetAt(0).orElseThrow();
        ModelPoint astern = targetAt(180).orElseThrow();

        // Before: one target, and everything that does not bear on it is refused.
        WeaponBankPlanner.Plan one = plan(all, Optional.of(ahead), AimMode.DESIGNATION);
        assertEquals(List.of(bow.key(), tube.key()), keys(one));
        assertEquals(List.of(FireRefusal.NOT_BEARING, FireRefusal.NOT_BEARING), reasons(one),
                "the stern gun and strip");

        // Now: the stern gun and the stern strip, once, fire at the hostile astern.
        WeaponBankPlanner.Plan each = WeaponBankPlanner.planAtEach(all, List.of(ahead, astern), CLEAR);
        assertEquals(List.of(bow.key(), tube.key(), stern.key(), stripA.key()), keys(each));
        assertTrue(each.refusals().isEmpty(), "nothing left unfired: " + reasons(each));
        ModelVector toAstern = astern.minus(stern.muzzle());
        assertEquals(0.0, WeaponBankPlanner.angleMilliDegrees(each.shots().get(2).aim(), toAstern), 1.0,
                "laid on the hostile astern");

        // With no other hostile, it is a designation press.
        WeaponBankPlanner.Plan alone = WeaponBankPlanner.planAtEach(all, List.of(ahead), CLEAR);
        assertEquals(keys(one), keys(alone));
        assertEquals(reasons(one), reasons(alone));
        // With nothing designated, nothing fires.
        assertTrue(WeaponBankPlanner.planAtEach(all, List.of(), CLEAR).shots().isEmpty());
    }

    @Test
    @DisplayName("EVERY_HOSTILE: a tube fires only at the designation, and a mount that cannot fire is not retried")
    void everyHostileKeepsTubesOnTheDesignationAndSkipsWhatCannotFire() {
        ModelVector aft = new ModelVector(0, 0, -1);
        WeaponTuning tuning = WeaponTuning.phaserArrayDefaults();
        WeaponBankPlanner.Candidate aftTube = launcher(aft, 4);
        WeaponBankPlanner.Candidate cooling = phaserAt(new BlockCell(40, 0, 0), BOW,
                new WeaponState(tuning.capacitorCapacity(), 0, 5, ThermalAlarmLevel.NOMINAL));
        ModelPoint ahead = targetAt(0).orElseThrow();
        ModelPoint astern = targetAt(180).orElseThrow();
        WeaponBankPlanner.Plan each = WeaponBankPlanner.planAtEach(List.of(aftTube, cooling), List.of(ahead, astern),
                CLEAR);
        assertTrue(each.shots().isEmpty(), "the aft tube does not launch at the hostile astern without a lock on it");
        assertEquals(List.of(FireRefusal.NOT_BEARING, FireRefusal.COOLDOWN), reasons(each));
        assertEquals(0, each.traces());
        assertThrows(IllegalArgumentException.class,
                () -> plan(List.of(cooling), Optional.of(ahead), AimMode.EVERY_HOSTILE));
    }

    @Test
    @DisplayName("EVERY_HOSTILE: its targets share one fan-out, so a press still traces at most MAXIMUM_FAN_OUT lines")
    void everyHostileSharesTheFanOut() {
        List<WeaponBankPlanner.Candidate> many = new ArrayList<>();
        for (int index = 0; index < WeaponBankPlanner.MAXIMUM_FAN_OUT; index++) {
            ModelVector facing = index % 2 == 0 ? BOW : new ModelVector(0, 0, -1);
            many.add(new WeaponBankPlanner.Candidate(new ComponentKey(2000 + index), FireMount.WEAPON, index + 1,
                    new WeaponBank(BankFamily.BEAM, BankSector.BOW), new ModelPoint(index * 3, 0, 0), facing, 45_000,
                    128.0, Optional.empty()));
        }
        WeaponBankPlanner.Plan each = WeaponBankPlanner.planAtEach(many,
                List.of(new ModelPoint(0.5, 0.5, 400.5), new ModelPoint(0.5, 0.5, -400.5)), CLEAR);
        assertTrue(each.traces() <= WeaponBankPlanner.MAXIMUM_FAN_OUT, "traces: " + each.traces());
        assertTrue(each.shots().size() > WeaponBankPlanner.MAXIMUM_FAN_OUT / 2,
                "both ways fired: " + each.shots().size());
    }

    @Test
    @DisplayName("ADR-0106: two mounts that both bear on two targets fire one at each, not both at the designation")
    void twoMountsThatBearOnBothSplitBetweenThem() {
        WeaponBankPlanner.Candidate first = beamAt(0, BOW);
        WeaponBankPlanner.Candidate second = beamAt(1, BOW);
        WeaponBankPlanner.Plan each = WeaponBankPlanner.planAtEach(List.of(first, second),
                List.of(targetAt(-10).orElseThrow(), targetAt(10).orElseThrow()), CLEAR);
        assertEquals(2, each.shots().size(), reasons(each).toString());
        assertEquals(java.util.Set.of(0, 1),
                each.shots().stream().map(WeaponBankPlanner.Shot::target).collect(java.util.stream.Collectors.toSet()),
                "one gun on each target");
    }

    @Test
    @DisplayName("ADR-0106: fifteen guns that bear on five targets put three on each, every target under fire")
    void fifteenGunsSpreadEvenlyOverFiveTargets() {
        List<WeaponBankPlanner.Candidate> guns = new ArrayList<>();
        for (int index = 0; index < 15; index++) {
            guns.add(beamAt(index, BOW));
        }
        List<ModelPoint> five = List.of(targetAt(0).orElseThrow(), targetAt(-30).orElseThrow(),
                targetAt(30).orElseThrow(), targetAt(-60).orElseThrow(), targetAt(60).orElseThrow());
        WeaponBankPlanner.Plan each = WeaponBankPlanner.planAtEach(guns, five, CLEAR);
        assertEquals(15, each.shots().size(), reasons(each).toString());
        int[] onEach = new int[five.size()];
        for (WeaponBankPlanner.Shot shot : each.shots()) {
            onEach[shot.target()]++;
            ModelVector toTarget = five.get(shot.target()).minus(shot.candidate().muzzle());
            assertEquals(0.0, WeaponBankPlanner.angleMilliDegrees(shot.aim(), toTarget), 1.0,
                    "laid on the target it was given");
        }
        assertEquals(List.of(3, 3, 3, 3, 3), java.util.Arrays.stream(onEach).boxed().toList());
    }

    @Test
    @DisplayName("ADR-0106: a gun that bears on only one target takes it, so the guns that bear on all cover the rest")
    void aGunWithOneChoiceTakesItFirst() {
        // The narrow gun bears only on the target 40 degrees to port; the wide one bears on both.
        WeaponBankPlanner.Candidate wide = beamAt(0, BOW);
        WeaponBankPlanner.Candidate narrow = new WeaponBankPlanner.Candidate(new ComponentKey(3999), FireMount.WEAPON,
                2, new WeaponBank(BankFamily.BEAM, BankSector.BOW), new ModelPoint(3.5, 0.5, 0.5),
                new ModelVector(Math.sin(Math.toRadians(40)), 0, Math.cos(Math.toRadians(40))), 10_000, 1000.0,
                Optional.empty());
        WeaponBankPlanner.Plan each = WeaponBankPlanner.planAtEach(List.of(wide, narrow),
                List.of(targetAt(40).orElseThrow(), targetAt(-20).orElseThrow()), CLEAR);
        assertEquals(2, each.shots().size(), reasons(each).toString());
        for (WeaponBankPlanner.Shot shot : each.shots()) {
            assertEquals(shot.candidate() == narrow ? 0 : 1, shot.target(), "narrow on its one, wide on the other");
        }
    }

    @Test
    @DisplayName("ADR-0106: with a lock on each, the port tube launches at the port target and the starboard tube at"
            + " the starboard one")
    void eachSidesTubeLaunchesAtTheLockedTargetOnItsSide() {
        WeaponBankPlanner.Candidate portTube = launcher(new ModelVector(1, 0, 0), 4);
        WeaponBankPlanner.Candidate starboardTube = launcher(new ModelVector(-1, 0, 0), 4);
        WeaponBankPlanner.Aim port = WeaponBankPlanner.Aim.unmeasured(targetAt(90).orElseThrow());
        WeaponBankPlanner.Aim starboard = WeaponBankPlanner.Aim.unmeasured(targetAt(-90).orElseThrow());
        WeaponBankPlanner.Plan locked = WeaponBankPlanner.planSpread(List.of(portTube, starboardTube),
                List.of(new WeaponBankPlanner.SpreadTarget(port, true),
                        new WeaponBankPlanner.SpreadTarget(starboard, true)), CLEAR);
        assertEquals(2, locked.shots().size(), reasons(locked).toString());
        for (WeaponBankPlanner.Shot shot : locked.shots()) {
            assertEquals(shot.candidate() == portTube ? 0 : 1, shot.target());
        }
        // Without a lock on the starboard target, that tube holds: a round steers by a lock.
        WeaponBankPlanner.Plan unlocked = WeaponBankPlanner.planSpread(List.of(portTube, starboardTube),
                List.of(new WeaponBankPlanner.SpreadTarget(port, true),
                        new WeaponBankPlanner.SpreadTarget(starboard, false)), CLEAR);
        assertEquals(List.of(portTube.key()), keys(unlocked));
        assertEquals(List.of(FireRefusal.NOT_BEARING), reasons(unlocked));
    }

    @Test
    @DisplayName("ADR-0106: tubes spread over the locked targets they bear on, as the guns do")
    void tubesSpreadOverLockedTargets() {
        List<WeaponBankPlanner.Candidate> tubes = new ArrayList<>();
        for (int index = 0; index < 4; index++) {
            tubes.add(launcher(BOW, 4));
        }
        List<WeaponBankPlanner.SpreadTarget> two = List.of(
                new WeaponBankPlanner.SpreadTarget(WeaponBankPlanner.Aim.unmeasured(targetAt(-15).orElseThrow()), true),
                new WeaponBankPlanner.SpreadTarget(WeaponBankPlanner.Aim.unmeasured(targetAt(15).orElseThrow()), true));
        WeaponBankPlanner.Plan salvo = WeaponBankPlanner.planSpread(tubes, two, CLEAR);
        assertEquals(4, salvo.shots().size());
        assertEquals(2, salvo.shots().stream().filter(shot -> shot.target() == 0).count(), "two at each");
    }

    @Test
    @DisplayName("ADR-0106: one gun that bears on three targets takes each in turn over three presses, not the"
            + " designation every time")
    void aLoneGunTakesEachTargetInTurn() {
        WeaponBankPlanner.Candidate gun = beamAt(0, BOW);
        List<WeaponBankPlanner.SpreadTarget> three = List.of(
                new WeaponBankPlanner.SpreadTarget(WeaponBankPlanner.Aim.unmeasured(targetAt(0).orElseThrow()), true),
                new WeaponBankPlanner.SpreadTarget(WeaponBankPlanner.Aim.unmeasured(targetAt(20).orElseThrow()), false),
                new WeaponBankPlanner.SpreadTarget(WeaponBankPlanner.Aim.unmeasured(targetAt(-20).orElseThrow()),
                        false));
        List<Integer> taken = new ArrayList<>();
        for (long press = 0; press < 3; press++) {
            taken.add(WeaponBankPlanner.planSpread(List.of(gun), three, CLEAR, press).shots().get(0).target());
        }
        assertEquals(List.of(0, 1, 2), taken);
    }

    private WeaponBankPlanner.Candidate beamAt(int index, ModelVector facing) {
        // A wide-arc beam mount: no phaser strips, so each is one gun, and 1 km of reach.
        return new WeaponBankPlanner.Candidate(new ComponentKey(3000 + index), FireMount.WEAPON, index + 1,
                new WeaponBank(BankFamily.BEAM, BankSector.BOW), new ModelPoint(0.5 + index * 3, 0.5, 0.5), facing,
                89_000, 1000.0, Optional.empty());
    }

    private static List<ComponentKey> keys(WeaponBankPlanner.Plan plan) {
        return plan.shots().stream().map(shot -> shot.candidate().key()).toList();
    }

    @Test
    @DisplayName("ADR-0095: a mount that bears but cannot reach the target's nearest skin is refused OUT OF RANGE")
    void aMountOutOfReachIsRefusedAndFreeForTheNextHostile() {
        WeaponBankPlanner.Candidate lone = phaserAt(new BlockCell(40, 0, 0), BOW, true);
        assertEquals(128.0, lone.rangeMetres(), 1e-9, "a standard array reaches 128 m");
        ModelPoint far = new ModelPoint(40.5, 0.5, 200.5);
        // A small hull 200 m off: its skin is 190 m off, beyond the array's reach.
        WeaponBankPlanner.Plan beyond = WeaponBankPlanner.planAt(List.of(lone),
                Optional.of(new WeaponBankPlanner.Aim(far, 10.0)), AimMode.DESIGNATION, CLEAR);
        assertTrue(beyond.shots().isEmpty());
        assertEquals(List.of(FireRefusal.OUT_OF_RANGE), reasons(beyond));
        assertEquals(0, beyond.traces(), "no line is traced for a shot that could not reach");
        // A capital hull whose centre is as far but whose skin reaches to within 128 m: it fires.
        WeaponBankPlanner.Plan skin = WeaponBankPlanner.planAt(List.of(lone),
                Optional.of(new WeaponBankPlanner.Aim(far, 80.0)), AimMode.DESIGNATION, CLEAR);
        assertEquals(List.of(lone.key()), keys(skin));
        // Unmeasured, as every caller before ADR-0095: it fires.
        assertEquals(List.of(lone.key()), keys(plan(List.of(lone), Optional.of(far), AimMode.DESIGNATION)));

        // A strip whose nearest segment is out of reach is refused once, OUT OF RANGE.
        WeaponBankPlanner.Candidate west = phaserAt(new BlockCell(50, 0, 0), BOW, true);
        WeaponBankPlanner.Candidate east = phaserAt(new BlockCell(51, 0, 0), BOW, true);
        WeaponBankPlanner.Plan strip = WeaponBankPlanner.planAt(List.of(west, east),
                Optional.of(new WeaponBankPlanner.Aim(new ModelPoint(51.5, 0.5, 300.5), 10.0)), AimMode.DESIGNATION,
                CLEAR);
        assertEquals(List.of(FireRefusal.OUT_OF_RANGE), reasons(strip));

        // EVERY_HOSTILE: out of reach of the designation, it fires at the next hostile it reaches.
        ModelPoint near = new ModelPoint(40.5, 0.5, 60.5);
        WeaponBankPlanner.Plan each = WeaponBankPlanner.planAtEachAim(List.of(lone),
                List.of(new WeaponBankPlanner.Aim(far, 10.0), new WeaponBankPlanner.Aim(near, 10.0)), CLEAR);
        assertEquals(List.of(lone.key()), keys(each));
        assertTrue(each.refusals().isEmpty(), reasons(each).toString());
        assertEquals(0.0, WeaponBankPlanner.angleMilliDegrees(each.shots().get(0).aim(), near.minus(lone.muzzle())),
                1.0, "laid on the hostile it reaches");
    }

    @Test
    @DisplayName("ADR-0095 D7: a turret whose bore crosses a capital hull's box lays on it there, not on its centre")
    void aTurretLaysOnTheHullItBearsOn() {
        // A beam turret with its 5-degree arc and 128 m reach, level, and a Cosco-sized box whose centre stands
        // 85 m above her bore and 340 m ahead: 14 degrees up, outside the arc, but her bore runs into the box's
        // stern 78 m ahead.
        WeaponBankPlanner.Candidate turret = weapon(WeaponTypes.BEAM_MOUNT, WeaponKind.BEAM, ComponentGrade.STANDARD,
                BOW, ready(WeaponTuning.beamDefaults()), new BlockCell(60, 0, 0));
        ModelPoint centre = new ModelPoint(60.5, 60.5, 340.5);
        WeaponBankPlanner.Box cosco = new WeaponBankPlanner.Box(centre, new ModelVector(133, 78, 262),
                new ModelVector(1, 0, 0), new ModelVector(0, 1, 0), new ModelVector(0, 0, 1));
        WeaponBankPlanner.Plan atCentre = WeaponBankPlanner.planAt(List.of(turret),
                Optional.of(new WeaponBankPlanner.Aim(centre, 262.0)), AimMode.DESIGNATION, CLEAR);
        assertEquals(List.of(FireRefusal.NOT_BEARING), reasons(atCentre), "laid on her centre, it cannot bear");
        WeaponBankPlanner.Plan onHull = WeaponBankPlanner.planAt(List.of(turret),
                Optional.of(new WeaponBankPlanner.Aim(centre, 262.0, Optional.of(cosco))), AimMode.DESIGNATION,
                CLEAR);
        assertEquals(List.of(turret.key()), keys(onHull), "laid on the box where her bore meets it, it fires");
        assertTrue(WeaponBankPlanner.angleMilliDegrees(onHull.shots().get(0).aim(), BOW) < 5_000,
                "within its arc: " + WeaponBankPlanner.angleMilliDegrees(onHull.shots().get(0).aim(), BOW));
        ModelPoint laid = cosco.layOn(turret.muzzle(), BOW, turret.rangeMetres());
        assertEquals(340.5 - 262.0, laid.z(), 1e-6, "on the box's stern face, where the bore meets it");
        assertEquals(turret.muzzle().y(), laid.y(), 1e-6, "along the bore itself");

        // A bore that passes under the box lays on its underside within reach, not under its far-off centre.
        ModelPoint under = cosco.layOn(new ModelPoint(60.5, -20.5, 0.5), BOW, 128.0);
        assertEquals(60.5 - 78.0, under.y(), 1e-6, "on the underside");
        assertTrue(under.z() <= 0.9 * 128.0 + 0.5, "within its reach: " + under);
        // Beyond reach altogether, the entry point is out of range and the mount is refused.
        WeaponBankPlanner.Box far = new WeaponBankPlanner.Box(new ModelPoint(60.5, 0.5, 900.5),
                new ModelVector(10, 10, 10), new ModelVector(1, 0, 0), new ModelVector(0, 1, 0),
                new ModelVector(0, 0, 1));
        assertEquals(List.of(FireRefusal.OUT_OF_RANGE), reasons(WeaponBankPlanner.planAt(List.of(turret),
                Optional.of(new WeaponBankPlanner.Aim(far.centre(), 10.0, Optional.of(far))), AimMode.DESIGNATION,
                CLEAR)));
    }

    @Test
    @DisplayName("ADR-0095 D9: the mounts facing the target most squarely are traced first; answers keep slot order")
    void theMountsFacingTheTargetSquarelyAreTracedFirst() {
        // More arrays than one press may trace, the first in slot order facing across the target and every
        // one of those meeting its own hull; the last few face it squarely.
        List<WeaponBankPlanner.Candidate> all = new ArrayList<>();
        ModelVector across = new ModelVector(1, 0, 1);
        for (int index = 0; index < WeaponBankPlanner.MAXIMUM_FAN_OUT; index++) {
            all.add(phaserAt(new BlockCell(100 + 2 * index, 0, 0), across, true));
        }
        List<WeaponBankPlanner.Candidate> square = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            square.add(phaserAt(new BlockCell(100 + 2 * index, 10, 0), BOW, true));
        }
        all.addAll(square);
        java.util.Set<WeaponBankPlanner.Candidate> blocked =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        blocked.addAll(all.subList(0, WeaponBankPlanner.MAXIMUM_FAN_OUT));
        WeaponBankPlanner.Plan plan = WeaponBankPlanner.plan(all,
                Optional.of(new ModelPoint(150.5, 5.5, 2000.5)), AimMode.DESIGNATION,
                (candidate, aim) -> blocked.contains(candidate) ? OwnHullLine.Verdict.OWN_HULL
                        : OwnHullLine.Verdict.CLEAR);
        assertEquals(square.stream().map(WeaponBankPlanner.Candidate::key).toList(), keys(plan),
                "the squarely facing arrays fire, however late their slots");
        assertEquals(WeaponBankPlanner.MAXIMUM_FAN_OUT, plan.traces());
        assertEquals(3, plan.refusals().stream().filter(r -> r.reason() == FireRefusal.FAN_OUT_LIMIT).count(),
                "the three worst-facing arrays are the ones held");
        List<Integer> slots = plan.refusals().stream().map(r -> all.indexOf(r.candidate())).toList();
        assertEquals(slots.stream().sorted().toList(), slots, "the answers are in slot order");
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

    private WeaponBankPlanner.Candidate phaserAt(BlockCell cell, ModelVector facing, boolean ready) {
        return phaserAt(cell, facing, ready(WeaponTuning.phaserArrayDefaults()));
    }

    private WeaponBankPlanner.Candidate phaserAt(BlockCell cell, ModelVector facing, WeaponState state) {
        return weapon(WeaponTypes.PHASER_ARRAY, WeaponKind.PHASER_ARRAY, ComponentGrade.STANDARD, facing, state, cell);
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
                // Served its launch power by the last allocation (Issue #239).
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL, true))),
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
