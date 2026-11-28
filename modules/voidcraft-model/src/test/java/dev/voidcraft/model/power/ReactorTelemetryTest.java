package dev.voidcraft.model.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The reactor telemetry Engineering reads: {@link ReactorMath#coolingCapacity} names the very term
 * {@link ReactorMath#tick} removes heat against, and {@link ReactorStatus} divides by the profile
 * the tick ran — the one a generator's <em>class</em> selects — rather than a capacity-only lookup.
 *
 * <p>Every number is read from the shipped tuning, never copied, so a rebalance that changes a class
 * moves these with it. The one exception is the worked examples in the display tests' names, which
 * state today's balance and are asserted from the tuning in the test body.
 */
class ReactorTelemetryTest {

    private static final ReactorTuning TUNING = ReactorTuning.defaults();
    private static final PowerNodeId NODE = new PowerNodeId(1L);

    private static int declaredFor(ComponentGrade grade) {
        return PowerBlockRatings.reactorCoreWatts(grade);
    }

    private static ReactorStatus status(
            ComponentGrade grade, ReactorState state, int utilized, int heatIn, int heatRemoved, int capacity) {
        int declared = declaredFor(grade);
        ReactorProfile profile = TUNING.profileFor(declared, grade);
        return new ReactorStatus(NODE, state, declared, utilized, utilized, heatIn, heatRemoved, 0,
                ThermalAlarmLevel.NOMINAL, ReactorAlarmCause.NONE, profile, capacity);
    }

    @Test
    @DisplayName("cooling capacity is exactly what a tick removes when there is more heat than it can take")
    void capacityIsTheTermATickRemovesAgainst() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            int declared = declaredFor(grade);
            ReactorProfile profile = TUNING.profileFor(declared, grade);
            // Stored heat far above any capacity, so the tick removes the whole capacity.
            ReactorState hot = new ReactorState(
                    ReactorMode.RUNNING, declared, ReactorState.TARGET_AUTO,
                    profile.warningHeat() - 1, profile.coolantMax(), 0, 0, 0);
            ReactorTick tick = ReactorMath.tick(hot, profile, declared, declared, false);
            assertEquals(ReactorMath.coolingCapacity(hot, profile), tick.heatRemoved(), grade.toString());
            assertEquals(profile.coolingRemovalPerTick(), ReactorMath.coolingCapacity(hot, profile), grade.toString());
        }
    }

    @Test
    @DisplayName("capacity falls with cooling damage, drops to the passive floor with no coolant, and never below it")
    void capacityTracksCoolantAndDamage() {
        ReactorProfile profile = TUNING.lightCore();
        ReactorState intact = ReactorState.initialRunning(declaredFor(ComponentGrade.LIGHT), profile);
        assertEquals(profile.coolingRemovalPerTick(), ReactorMath.coolingCapacity(intact, profile));

        ReactorState half = intact.withCoolingDamage(500);
        assertEquals(profile.coolingRemovalPerTick() / 2, ReactorMath.coolingCapacity(half, profile));

        ReactorState severed = intact.withCoolingDamage(1000);
        assertEquals(profile.passiveRemovalPerTick(), ReactorMath.coolingCapacity(severed, profile),
                "fully damaged cooling still has its passive floor");

        ReactorState dry = new ReactorState(
                ReactorMode.RUNNING, 0, ReactorState.TARGET_AUTO, 0, 0, 0, 0, 0);
        assertEquals(profile.passiveRemovalPerTick(), ReactorMath.coolingCapacity(dry, profile),
                "with no coolant only passive removal applies");
    }

    @Test
    @DisplayName("heat and coolant percentages use the profile of the reactor's class, not of its capacity alone")
    void percentagesUseTheClassProfile() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            int declared = declaredFor(grade);
            ReactorProfile own = TUNING.profileFor(declared, grade);
            ReactorState half = new ReactorState(
                    ReactorMode.RUNNING, declared, ReactorState.TARGET_AUTO,
                    own.damageHeat() / 2, own.coolantMax() / 2, 0, 0, 0);
            ReactorStatus status = status(grade, half, declared, 0, 0, own.coolingRemovalPerTick());

            assertSame(own, status.profile());
            assertEquals(500, status.heatPermille(2_000), grade + " is half way to its own damage heat");
            assertEquals(500, status.coolantPermille(), grade + " holds half its own loop");
        }
    }

    @Test
    @DisplayName("the capacity-only lookup this replaces is wrong for light and capital cores, and right for standard")
    void capacityOnlyLookupWasWrongForLightAndCapital() {
        int light = declaredFor(ComponentGrade.LIGHT);
        int capital = declaredFor(ComponentGrade.CAPITAL);
        int standard = declaredFor(ComponentGrade.STANDARD);
        assertTrue(TUNING.profileFor(light) != TUNING.profileFor(light, ComponentGrade.LIGHT));
        assertTrue(TUNING.profileFor(capital) != TUNING.profileFor(capital, ComponentGrade.CAPITAL));
        assertSame(TUNING.profileFor(standard), TUNING.profileFor(standard, ComponentGrade.STANDARD));

        // A capital core at half its damage heat, read against the capacity-only (warp-core) profile.
        ReactorProfile own = TUNING.capitalCore();
        ReactorProfile wrong = TUNING.profileFor(capital);
        ReactorState half = new ReactorState(
                ReactorMode.RUNNING, capital, ReactorState.TARGET_AUTO, own.damageHeat() / 2,
                own.coolantMax() / 2, 0, 0, 0);
        long wrongHeat = (long) half.heat() * 1_000 / wrong.damageHeat();
        long wrongCoolant = Math.min(1_000L, (long) half.coolant() * 1_000 / wrong.coolantMax());
        assertTrue(wrongHeat > 500, "the old lookup over-read capital heat: " + wrongHeat);
        assertEquals(1_000L, wrongCoolant, "and pinned a half-empty capital loop at full");
        ReactorStatus right = status(ComponentGrade.CAPITAL, half, capital, 0, 0, own.coolingRemovalPerTick());
        assertEquals(500, right.heatPermille(2_000));
        assertEquals(500, right.coolantPermille());
    }

    @Test
    @DisplayName("warning and critical sit on the same permille scale as stored heat, per class")
    void thresholdsAreOnTheStoredHeatScale() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            ReactorProfile own = TUNING.profileFor(declaredFor(grade), grade);
            ReactorStatus status = status(grade, ReactorState.initialRunning(declaredFor(grade), own),
                    0, 0, 0, own.coolingRemovalPerTick());
            // In long: a strategic core's 4,800,000 warning heat times 1,000 does not fit an int (ADR-0174).
            assertEquals((int) ((long) own.warningHeat() * 1_000 / own.damageHeat()), status.warningHeatPermille());
            assertEquals((int) ((long) own.criticalHeat() * 1_000 / own.damageHeat()), status.criticalHeatPermille());
            assertTrue(status.warningHeatPermille() < status.criticalHeatPermille());
            assertTrue(status.criticalHeatPermille() < 1_000);
        }
    }

    @Test
    @DisplayName("heat percentage is bounded by the cap the caller asks for, and coolant never exceeds full")
    void percentagesAreBounded() {
        ReactorProfile own = TUNING.lightCore();
        ReactorState scorching = new ReactorState(
                ReactorMode.SCRAMMED, 0, ReactorState.TARGET_AUTO, own.damageHeat() * 5, own.coolantMax(),
                0, 0, 0);
        ReactorStatus status = status(ComponentGrade.LIGHT, scorching, 0, 0, 0, 0);
        assertEquals(1_000, status.heatPermille(1_000));
        assertEquals(2_000, status.heatPermille(2_000));
        assertEquals(1_000, status.coolantPermille());
    }

    @Test
    @DisplayName("cooling headroom is capacity less heat made, and goes negative when cooling cannot keep up")
    void headroomIsCapacityLessHeatMade() {
        ReactorProfile light = TUNING.lightCore();
        int declared = declaredFor(ComponentGrade.LIGHT);
        long made = (long) declared * light.heatPerHundredWatts() / 100 + light.idleHeatPerTick();
        ReactorStatus spare = status(ComponentGrade.LIGHT, ReactorState.initialRunning(declared, light),
                declared, (int) made, (int) made, light.coolingRemovalPerTick());
        assertEquals(light.coolingRemovalPerTick() - made, spare.coolingHeadroom());
        assertTrue(spare.coolingHeadroom() > 0, "a light core sheds all it makes with room to spare");

        ReactorStatus short_ = status(ComponentGrade.LIGHT, ReactorState.initialRunning(declared, light),
                declared, 500, 240, 240);
        assertEquals(-260, short_.coolingHeadroom());
    }

    @Test
    @DisplayName("a status refuses a negative cooling capacity and a missing profile")
    void statusValidatesTheNewFields() {
        ReactorProfile light = TUNING.lightCore();
        ReactorState state = ReactorState.initialRunning(declaredFor(ComponentGrade.LIGHT), light);
        assertThrows(IllegalArgumentException.class, () -> new ReactorStatus(
                NODE, state, 384, 0, 0, 0, 0, 0, ThermalAlarmLevel.NOMINAL, ReactorAlarmCause.NONE, light, -1));
        assertThrows(NullPointerException.class, () -> new ReactorStatus(
                NODE, state, 384, 0, 0, 0, 0, 0, ThermalAlarmLevel.NOMINAL, ReactorAlarmCause.NONE, null, 0));
    }
}
