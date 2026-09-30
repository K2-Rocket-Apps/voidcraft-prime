package dev.voidcraft.model.automation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0087's pure rules: which contacts may be chosen, how they rank, and how a weapon mix fights. */
class EngagementRulesTest {

    @Test
    @DisplayName("hostile rules choose only a hostile; weapons free anything but a friend; neither the unknown")
    void rulesOfEngagement() {
        assertTrue(EngagementRules.HOSTILE.allows(Optional.of(IffRelation.HOSTILE)));
        for (IffRelation relation
                : new IffRelation[] {IffRelation.SUSPECT, IffRelation.NEUTRAL, IffRelation.FRIENDLY}) {
            assertFalse(EngagementRules.HOSTILE.allows(Optional.of(relation)), relation.name());
        }
        assertTrue(EngagementRules.WEAPONS_FREE.allows(Optional.of(IffRelation.NEUTRAL)));
        assertTrue(EngagementRules.WEAPONS_FREE.allows(Optional.of(IffRelation.SUSPECT)));
        assertFalse(EngagementRules.WEAPONS_FREE.allows(Optional.of(IffRelation.FRIENDLY)), "never a friend");
        assertFalse(EngagementRules.HOSTILE.allows(Optional.empty()), "an unclassified contact is nobody's target");
        assertFalse(EngagementRules.WEAPONS_FREE.allows(Optional.empty()));
    }

    @Test
    @DisplayName("the score is the documented sum: threat, range, damage and bearing")
    void theScoreIsTheDocumentedSum() {
        TargetScore near = TargetScore.of(new TargetScore.Inputs(
                IffRelation.HOSTILE, true, 2, 100.0, false, OptionalDouble.empty(), 0.0));
        assertEquals(400 + 100 + 40, near.threat());
        assertEquals(270, near.proximity(), "300 x (1 - 100/1000)");
        assertEquals(0, near.damage());
        assertEquals(100, near.bearing());
        assertEquals(near.threat() + near.proximity() + near.damage() + near.bearing(), near.total());

        TargetScore battered = TargetScore.of(new TargetScore.Inputs(
                IffRelation.HOSTILE, true, 2, 100.0, true, OptionalDouble.empty(), 0.0));
        assertEquals(150, battered.damage(), "shields seen down");
        TargetScore half = TargetScore.of(new TargetScore.Inputs(
                IffRelation.HOSTILE, true, 2, 100.0, false, OptionalDouble.of(0.5), 0.0));
        assertEquals(75, half.damage(), "half its shields gone");
        TargetScore astern = TargetScore.of(new TargetScore.Inputs(
                IffRelation.HOSTILE, true, 2, 100.0, false, OptionalDouble.empty(), 180.0));
        assertEquals(0, astern.bearing(), "the wrong way round");
        TargetScore distant = TargetScore.of(new TargetScore.Inputs(
                IffRelation.HOSTILE, false, 0, 5_000.0, false, OptionalDouble.empty(), 90.0));
        assertEquals(0, distant.proximity(), "beyond the horizon the range term is nothing");
        assertEquals(50, distant.bearing());
        TargetScore neutral = TargetScore.of(new TargetScore.Inputs(
                IffRelation.NEUTRAL, true, 4, 100.0, false, OptionalDouble.empty(), 0.0));
        assertTrue(near.total() > neutral.total(), "a hostile outranks a neutral at the same range");
        assertTrue(battered.total() > near.total(), "and a hurt one outranks a whole one");
    }

    @Test
    @DisplayName("arrays turn a broadside, tubes and spinal mounts the bow, and the range fits the shortest reach")
    void doctrineFollowsTheWeaponMix() {
        EngagementDoctrine arrays = EngagementDoctrine.of(Map.of(
                new WeaponBank(BankFamily.PHASER, BankSector.PORT), 4,
                new WeaponBank(BankFamily.PHASER, BankSector.BOW), 4), OptionalInt.of(128));
        assertEquals(BankSector.PORT, arrays.sector(), "a tie between bow and beam arrays goes to the broadside");
        assertEquals(90.0, arrays.aspectDegrees());
        assertEquals(0.6 * 128, arrays.standoffMetres(), 1e-9);
        assertEquals(8, arrays.energyMounts());

        EngagementDoctrine starboard = EngagementDoctrine.of(Map.of(
                new WeaponBank(BankFamily.PHASER, BankSector.STARBOARD), 6,
                new WeaponBank(BankFamily.PHASER, BankSector.PORT), 2), OptionalInt.of(96));
        assertEquals(-90.0, starboard.aspectDegrees(), "the heavier beam");

        EngagementDoctrine spinal = EngagementDoctrine.of(Map.of(
                new WeaponBank(BankFamily.SPINAL, BankSector.BOW), 1,
                new WeaponBank(BankFamily.PHASER, BankSector.PORT), 2), OptionalInt.of(128));
        assertEquals(BankSector.BOW, spinal.sector(), "a spinal mount counts double, and more on the bow");

        EngagementDoctrine torpedoBoat = EngagementDoctrine.of(Map.of(
                new WeaponBank(BankFamily.LAUNCHER, BankSector.BOW), 2), OptionalInt.empty());
        assertEquals(BankSector.BOW, torpedoBoat.sector());
        assertEquals(0, torpedoBoat.energyMounts());
        assertTrue(torpedoBoat.standoffMetres() > EngagementDoctrine.torpedoMinimumMetres(),
                "a torpedo boat stands off past the arming run: " + torpedoBoat.standoffMetres());

        EngagementDoctrine stern = EngagementDoctrine.of(Map.of(
                new WeaponBank(BankFamily.BEAM, BankSector.AFT), 3,
                new WeaponBank(BankFamily.PHASER, BankSector.DORSAL), 9), OptionalInt.of(20));
        assertEquals(BankSector.AFT, stern.sector(), "dorsal mounts bear whichever way she faces, and do not vote");
        assertEquals(180.0, stern.aspectDegrees());
        assertEquals(EngagementDoctrine.MIN_STANDOFF_METRES, stern.standoffMetres(), "never closer than 25 m");

        assertEquals(0.0, arrays.offBearingDegrees(90.0), 1e-9);
        assertEquals(180.0, arrays.offBearingDegrees(-90.0), 1e-9);
        assertEquals(20.0, arrays.offBearingDegrees(110.0), 1e-9);
    }

    @Test
    @DisplayName("an autopilot the automation engaged ends it by name, unless it turned it off itself")
    void autopilotReleases() {
        assertEquals(Optional.of(EngagementEnd.ALL_STOP), EngagementEnd.ofAutopilotRelease(AutopilotRelease.ALL_STOP));
        assertEquals(Optional.of(EngagementEnd.EMERGENCY_STOP),
                EngagementEnd.ofAutopilotRelease(AutopilotRelease.EMERGENCY_STOP));
        assertEquals(Optional.of(EngagementEnd.MANUAL_HELM),
                EngagementEnd.ofAutopilotRelease(AutopilotRelease.MANUAL_INPUT));
        assertEquals(Optional.empty(), EngagementEnd.ofAutopilotRelease(AutopilotRelease.COMMANDED_OFF));
        assertTrue(EngagementEnd.STATION_CREWED.refusedStart());
        assertFalse(EngagementEnd.DISENGAGED.refusedStart());
    }
}
