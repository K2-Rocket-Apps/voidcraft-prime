package dev.voidcraft.domain.ownership;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.station.StationRole;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0160 D3: losing a station permission closes that session; losing configure alone must not.
 */
final class OwnershipSessionRevocationTest {

    @Test
    @DisplayName("transfer Owner→Captain only loses CONFIGURE_SHIP and leaves Helm open")
    void configureAloneDoesNotCloseHelm() {
        Set<ShipPermission> lost = EnumSet.of(ShipPermission.CONFIGURE_SHIP);
        assertFalse(OwnershipSessionRevocation.shouldRelease(lost, role("helm")));
        assertFalse(OwnershipSessionRevocation.shouldRelease(lost, role("captain")));
        assertFalse(OwnershipSessionRevocation.shouldRelease(lost, role("tactical")));
    }

    @Test
    @DisplayName("losing HELM closes the Helm session and not Tactical")
    void helmLossClosesHelmOnly() {
        Set<ShipPermission> lost = EnumSet.of(ShipPermission.HELM);
        assertTrue(OwnershipSessionRevocation.shouldRelease(lost, role("helm")));
        assertTrue(OwnershipSessionRevocation.shouldRelease(lost, role("conn")));
        assertFalse(OwnershipSessionRevocation.shouldRelease(lost, role("tactical")));
    }

    @Test
    @DisplayName("every voidcraft console maps to the permission the station gate already uses")
    void requiredMatchesStationGate() {
        assertEquals(ShipPermission.HELM, OwnershipSessionRevocation.required(role("helm")));
        assertEquals(ShipPermission.TACTICAL, OwnershipSessionRevocation.required(role("tactical")));
        assertEquals(ShipPermission.ENGINEERING, OwnershipSessionRevocation.required(role("engineering")));
        assertEquals(ShipPermission.SCIENCE, OwnershipSessionRevocation.required(role("science")));
        assertEquals(ShipPermission.CAPTAIN, OwnershipSessionRevocation.required(role("captain")));
        assertEquals(ShipPermission.CAPTAIN, OwnershipSessionRevocation.required(role("defense")));
        assertEquals(ShipPermission.OPERATE_TRANSPORTER,
                OwnershipSessionRevocation.required(role("transporter")));
        assertEquals(ShipPermission.REPAIR, OwnershipSessionRevocation.required(role("damage_control")));
        assertEquals(ShipPermission.ADMINISTER_CREW, OwnershipSessionRevocation.required(role("automation")));
        assertEquals(ShipPermission.SCIENCE, OwnershipSessionRevocation.required(role("viewscreen")));
        assertEquals(ShipPermission.CAPTAIN, OwnershipSessionRevocation.required(role("computer")));
    }

    @Test
    @DisplayName("removing a member closes every session because every permission is lost")
    void fullRevocationClosesAll() {
        Set<ShipPermission> lost = EnumSet.allOf(ShipPermission.class);
        assertTrue(OwnershipSessionRevocation.shouldRelease(lost, role("helm")));
        assertTrue(OwnershipSessionRevocation.shouldRelease(lost, role("tactical")));
        assertTrue(OwnershipSessionRevocation.shouldRelease(lost, role("captain")));
    }

    private static StationRole role(String path) {
        return new StationRole("voidcraft", path);
    }
}
