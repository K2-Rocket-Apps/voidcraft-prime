package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tactical.holo.HoloPage;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class TacticalLensTest {
    @Test
    void sizeUsesOnlyTheDisclosedBandAndLeavesTheTopBucketOpen() {
        assertEquals("96-127 M", TacticalLens.sizeBand(3, 16));
        assertEquals("0-127 M", TacticalLens.sizeBand(0, 4));
        assertEquals("480+ M", TacticalLens.sizeBand(15, 16));
        assertEquals("", TacticalLens.sizeBand(0, 0));
        assertEquals("", TacticalLens.sizeBand(-1, 4));
        assertEquals("", TacticalLens.sizeBand(4, 4));
    }

    @Test
    void onlyTheOpaqueBridgePagesCoverThePlayersOwnTerrain() {
        for (var page : HoloPage.values()) {
            assertEquals(page != HoloPage.VIEW, TacticalLens.coversTerrain(page, true, false, false));
            assertEquals(false, TacticalLens.coversTerrain(page, false, false, false));
            assertEquals(false, TacticalLens.coversTerrain(page, true, true, false));
            assertEquals(false, TacticalLens.coversTerrain(page, true, false, true));
        }
    }

    @Test
    void hullMeterReportsOnlyTheDisclosedRange() {
        assertEquals("0-6%", BridgeTactical.percentBand(0, 16));
        assertEquals("18-24%", BridgeTactical.percentBand(3, 16));
        assertEquals("25-31%", BridgeTactical.percentBand(4, 16));
        assertEquals("93-100%", BridgeTactical.percentBand(15, 16));
    }

    @Test
    void insetSweepsAgainstTheFullLensAndRisesByThirtyFourPercentOfRange() {
        var contact = new Vector3d(0, 0, 340);
        var up = new Vector3d(0, 1, 0);
        for (double seconds : new double[] {0, Math.PI * 2, Math.PI * 6}) {
            double angle = .35 * Math.sin(seconds * .25);
            var ray = TacticalLens.offset(contact, up, 60, 180, TacticalLens.insetYaw(seconds),
                    TacticalLens.INSET_PITCH).sub(contact);
            assertEquals(angle, Math.atan2(ray.x, -ray.z), 1e-8);
            assertEquals(.34, ray.y / Math.hypot(ray.x, ray.z), 1e-8);
        }
    }

    @Test
    void cameraElevationIsRelativeToTheDeckEvenForContactsAboveAndBelow() {
        var up = new Vector3d(0, 1, 0);
        for (double height : new double[] {-45, 45}) {
            var contact = new Vector3d(0, height, 220);
            var ray = TacticalLens.offset(contact, up, 42, 145, .21, .30).sub(contact).normalize();
            assertEquals(.30, Math.asin(ray.y), 1e-8);
            assertEquals(.21, Math.atan2(-ray.x, -ray.z), 1e-8);
        }
    }

    @Test
    void theTrackAnglesAreMeasuredAtTheContact() {
        var contact = new Vector3d(0, 0, 340);
        var up = new Vector3d(0, 1, 0);
        for (double yaw : new double[] {-.2, 0, .2}) {
            var offset = TacticalLens.offset(contact, up, 60, 150, yaw, .30);
            assertTrue(offset.length() <= 150.000001);
            var seenFrom = offset.sub(contact).normalize();
            assertEquals(.30, Math.asin(seenFrom.y), 1e-8);
            assertEquals(yaw, Math.atan2(-seenFrom.x, -seenFrom.z), 1e-8);
            assertEquals(340, contact.z);
        }
    }

    @Test
    void distantAndCloseContactsStayOnOurOwnChaseOrbit() {
        for (int metres : new int[] {25, 350, 3200}) {
            for (double pitch : new double[] {0, -.8, .3, 1.5}) {
                for (double yaw : new double[] {0, .48, -3.1, 17}) {
                    var contact = new Vector3d(metres, metres * .1, 0);
                    var eye = TacticalLens.offset(contact, new Vector3d(0, 1, 0), 45, 88, yaw, pitch);
                    assertTrue(eye.length() >= 44.999999 && eye.length() <= 88.000001);
                    assertTrue(eye.distance(contact) > 1);
                }
            }
        }
    }
}
