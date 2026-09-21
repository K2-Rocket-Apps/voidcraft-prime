package dev.voidcraft.bootstrap.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.damage.HullImpactPacket;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.damage.HullImpactFeedbackTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.replication.damage.HullImpactSummary;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The pure parts of {@link HullImpactBroadcastHook}: how committed magnitude becomes the coarse
 * wire intensity, and — the issue's own "observer gating holds" acceptance criterion — that the
 * payload sent to a merely-in-range player can never carry a struck system, whatever the summary
 * knows. Split out for the same reason {@code ShieldImpactBroadcastHook.payloadFor} is: {@code send}
 * needs a live adapter and a running server, this does not.
 */
class HullImpactBroadcastHookTest {

    private static final HullImpactFeedbackTuning TUNING = HullImpactFeedbackTuning.defaults();

    private static HullImpactSummary summaryWithSystem() {
        return new HullImpactSummary(
                new ShipKey(1L), 1L, new BlockCell(5, 0, 0), new BlockCell(5, 0, 0).centreInModel(),
                ShieldRegion.STARBOARD, 6, 3,
                Optional.of(new ComponentTypeId("voidcraft", "reactor")));
    }

    @Test
    @DisplayName("the visual payload never carries a system, even when the summary has one")
    void visualPayloadNeverCarriesASystem() {
        HullImpactPacket.Payload visual =
                HullImpactBroadcastHook.visualPayload(42L, summaryWithSystem(), 100);

        assertFalse(visual.hasSystem(),
                "an unauthorized observer must receive no privileged detail");
        assertEquals("", visual.systemNamespace());
        assertEquals("", visual.systemPath());
    }

    @Test
    @DisplayName("the visual and station payloads otherwise agree: same ship, region, position, intensity")
    void visualAndStationPayloadsAgreeOnEverythingElse() {
        HullImpactSummary summary = summaryWithSystem();
        HullImpactPacket.Payload visual = HullImpactBroadcastHook.visualPayload(42L, summary, 100);
        HullImpactPacket.Payload station = HullImpactBroadcastHook.stationPayload(
                42L, summary, 100, summary.affectedSystem().orElseThrow());

        assertEquals(visual.shipId(), station.shipId());
        assertEquals(visual.regionOrdinal(), station.regionOrdinal());
        assertEquals(visual.intensity(), station.intensity());
        assertEquals(visual.localX(), station.localX());
        assertEquals(visual.localY(), station.localY());
        assertEquals(visual.localZ(), station.localZ());
    }

    @Test
    @DisplayName("the station payload names exactly the summary's affected system")
    void stationPayloadNamesTheAffectedSystem() {
        HullImpactPacket.Payload station = HullImpactBroadcastHook.stationPayload(
                42L, summaryWithSystem(), 100, new ComponentTypeId("voidcraft", "reactor"));

        assertTrue(station.hasSystem());
        assertEquals("voidcraft", station.systemNamespace());
        assertEquals("reactor", station.systemPath());
    }

    @Test
    @DisplayName("zero mutation units is zero intensity")
    void zeroIsZero() {
        assertEquals(0, HullImpactBroadcastHook.intensityOf(0, TUNING));
    }

    @Test
    @DisplayName("full-intensity mutation units reach the top of the byte range")
    void fullIntensityReachesTheTop() {
        assertEquals(255, HullImpactBroadcastHook.intensityOf(TUNING.fullIntensityMutationUnits(), TUNING));
    }

    @Test
    @DisplayName("intensity never exceeds the byte range, however large the committed magnitude")
    void neverExceedsTheByteRange() {
        assertEquals(255, HullImpactBroadcastHook.intensityOf(
                TUNING.fullIntensityMutationUnits() * 50, TUNING));
        assertEquals(255, HullImpactBroadcastHook.intensityOf(Integer.MAX_VALUE, TUNING));
    }

    @Test
    @DisplayName("intensity scales monotonically with committed mutation units")
    void scalesMonotonically() {
        int previous = -1;
        for (int units = 0; units <= TUNING.fullIntensityMutationUnits(); units++) {
            int intensity = HullImpactBroadcastHook.intensityOf(units, TUNING);
            org.junit.jupiter.api.Assertions.assertTrue(intensity >= previous,
                    "intensity must never drop as committed magnitude rises");
            previous = intensity;
        }
    }

    @Test
    @DisplayName("half the full-intensity threshold lands near the middle of the byte range")
    void halfThresholdIsNearTheMiddle() {
        int half = TUNING.fullIntensityMutationUnits() / 2;
        int intensity = HullImpactBroadcastHook.intensityOf(half, TUNING);
        org.junit.jupiter.api.Assertions.assertTrue(intensity > 0 && intensity < 255);
    }
}
