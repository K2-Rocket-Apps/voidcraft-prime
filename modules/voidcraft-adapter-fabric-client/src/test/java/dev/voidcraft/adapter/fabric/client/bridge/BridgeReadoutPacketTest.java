package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeReadoutPacket;
import dev.voidcraft.contract.atmosphere.DamageControlTaskProjection;
import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmImpactProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.HelmWarningProjection;
import dev.voidcraft.contract.bridge.NavTargetProjection;
import dev.voidcraft.contract.bridge.PowerNetworkDetailProjection;
import dev.voidcraft.contract.bridge.ReactorNodeProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.helm.ControlAuthorityProjection;
import dev.voidcraft.contract.helm.KinematicsProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.bridge.BridgeAlert;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorAlarmCause;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.time.TickStamp;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #110's codec: the widest readout the contract can hold still fits the ceiling it declares,
 * and every field a seat is shown survives the wire unchanged.
 */
class BridgeReadoutPacketTest {

    /** A role identifier at {@link StationRole}'s own maximum: 64 characters either side of a colon. */
    private static final StationRole WIDEST_ROLE = new StationRole("n".repeat(64), "a".repeat(64));

    /** A crew label at Minecraft's own name limit, which is this wire's cap. */
    private static final String WIDEST_NAME = "n".repeat(BridgeReadoutPacket.MAX_NAME_CHARS);

    @Test
    @DisplayName("the widest legal readout round-trips inside its own declared ceiling")
    void maximumReadoutRoundTripsInsideItsDeclaredCeiling() {
        BridgeReadoutPacket.Payload sent =
                BridgeReadoutPacket.Payload.readout(884_211L, maximumReadout());
        FriendlyByteBuf first = new FriendlyByteBuf(Unpooled.buffer());
        FriendlyByteBuf second = new FriendlyByteBuf(Unpooled.buffer());

        BridgeReadoutPacket.write(first, sent);
        BridgeReadoutPacket.write(second, sent);

        int encodedBytes = first.readableBytes();
        assertEquals(encodedBytes, second.readableBytes());
        byte[] firstWire = new byte[encodedBytes];
        byte[] secondWire = new byte[encodedBytes];
        first.getBytes(first.readerIndex(), firstWire);
        second.getBytes(second.readerIndex(), secondWire);
        assertArrayEquals(firstWire, secondWire,
                "two entitled seats must be queued the same authoritative bytes");
        assertTrue(encodedBytes <= BridgeReadoutPacket.MAX_ENCODED_BYTES,
                "the widest readout must fit the ceiling this packet declares; it was " + encodedBytes);
        assertTrue(BridgeReadoutPacket.MAX_ENCODED_BYTES < 16 * 1024,
                "and that ceiling must itself stay under the smallest per-observer tick ceiling"
                        + " any ADR-0003 tier names");
        assertEquals(
                BridgeReadoutPacket.MAX_ROLE_ID_CHARS, WIDEST_ROLE.id().length(),
                "the fixture must really be at the role cap, or this measures a narrower readout");
        assertEquals(sent, BridgeReadoutPacket.read(first));
        assertEquals(0, first.readableBytes());
        System.out.println("issue-110 network-wire maximumBytes=" + encodedBytes
                + " contractMax=" + BridgeReadoutPacket.MAX_ENCODED_BYTES);
    }

    @Test
    void everyIndependentAssistCombinationSurvivesTheReadout() {
        HelmStationProjection template = widestHelm();
        ControlAuthorityProjection source = template.authority();
        for (int flags = 0; flags < 128; flags++) {
            AssistFlags assists = new AssistFlags((flags & 1) != 0, (flags & 2) != 0, (flags & 4) != 0,
                    (flags & 8) != 0, (flags & 16) != 0, (flags & 32) != 0, (flags & 64) != 0);
            ControlAuthorityProjection authority = new ControlAuthorityProjection(source.present(), source.status(),
                    source.outcome(), source.residual(), source.saturated(), source.feasibleCount(),
                    source.excludedCount(), assists, source.tokenHeld());
            HelmStationProjection helm = new HelmStationProjection(true, template.kinematics(), authority,
                    template.degradedActuators(), template.navTarget(), template.tow());
            BridgeReadoutProjection readout = new BridgeReadoutProjection(true, 1L,
                    BridgeAlertProjection.omitted(), helm, EngineeringStationProjection.omitted(), List.of(), 0,
                    ControlLeaseProjection.omitted(), TacticalStationProjection.omitted(),
                    ScienceStationProjection.omitted(), DamageControlStationProjection.omitted());
            assertEquals(assists, roundTrip(readout).helm().authority().assists(), "assist mask " + flags);
        }
    }

    @Test
    @DisplayName("ADR-0063 D13: Tactical's view of the bubble colour crosses the wire in one byte, every colour")
    void everyBubbleColourRoundTrips() {
        for (ShieldColour colour : ShieldColour.values()) {
            BridgeReadoutProjection readout = new BridgeReadoutProjection(
                    true, 4L, new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                    HelmStationProjection.omitted(), EngineeringStationProjection.omitted(),
                    List.of(), 0, ControlLeaseProjection.omitted(),
                    TacticalStationProjection.of(widestTactical().regions(), colour),
                    ScienceStationProjection.omitted(), DamageControlStationProjection.omitted());
            assertEquals(readout, roundTrip(readout));
        }
        BridgeReadoutProjection omitted = new BridgeReadoutProjection(
                true, 5L, new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(),
                List.of(), 0, ControlLeaseProjection.omitted(), TacticalStationProjection.omitted(),
                ScienceStationProjection.omitted(), DamageControlStationProjection.omitted());
        assertEquals(Optional.empty(), roundTrip(omitted).tactical().colour(),
                "an omitted Tactical member carries no colour byte and decodes to none");
    }

    @Test
    @DisplayName("every alert source carries its own target across the wire")
    void everyAlertSourceRoundTrips() {
        List<BridgeAlert> entries = List.of(
                new BridgeAlert(AlertLevel.CAUTION, AlertSource.POWER,
                        Optional.of(new PowerNodeId(11L)), Optional.empty(), Optional.empty(),
                        "voidcraft:power.offline.scrammed"),
                new BridgeAlert(AlertLevel.WARNING, AlertSource.THERMAL,
                        Optional.of(new PowerNodeId(12L)), Optional.empty(), Optional.empty(),
                        "voidcraft:thermal.overheating"),
                new BridgeAlert(AlertLevel.WARNING, AlertSource.NETWORK_OVERLOAD,
                        Optional.empty(), Optional.of(new PowerNetworkId(13L)), Optional.empty(),
                        "voidcraft:power.network_overload"),
                new BridgeAlert(AlertLevel.CRITICAL, AlertSource.SHIELDS,
                        Optional.empty(), Optional.empty(), Optional.of(ShieldRegion.PORT),
                        "voidcraft:shields.collapse"),
                new BridgeAlert(AlertLevel.CRITICAL, AlertSource.ATMOSPHERE,
                        Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.of(new ConnectionId(14L)),
                        "voidcraft:atmosphere.decompression.breach"),
                new BridgeAlert(AlertLevel.WARNING, AlertSource.HAZARD,
                        Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
                        Optional.of(new BlockCell(-4, 2, 91)), "voidcraft:hazard.fire"));

        BridgeReadoutProjection readout = new BridgeReadoutProjection(
                true, 4L, new BridgeAlertProjection(true, AlertLevel.CRITICAL, entries),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(),
                List.of(), 0, ControlLeaseProjection.omitted(),
                TacticalStationProjection.omitted(), ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());

        assertEquals(readout, roundTrip(readout));
    }

    @Test
    @DisplayName("Issue #283: the seat's Helm target crosses the wire whether it is resolved, lost or unset")
    void helmTargetRoundTrips() {
        for (Optional<NavTargetProjection> target : List.of(Optional.<NavTargetProjection>empty(),
                Optional.of(new NavTargetProjection(7L, 840)),
                Optional.of(new NavTargetProjection(12L, NavTargetProjection.UNRESOLVED)))) {
            HelmStationProjection widest = widestHelm();
            HelmStationProjection helm = new HelmStationProjection(true, widest.kinematics(), widest.authority(),
                    widest.degradedActuators(), target);
            BridgeReadoutProjection readout = new BridgeReadoutProjection(
                    true, 3L, new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                    helm, EngineeringStationProjection.omitted(),
                    List.of(), 0, ControlLeaseProjection.omitted(),
                    TacticalStationProjection.omitted(), ScienceStationProjection.omitted(),
                    DamageControlStationProjection.omitted());
            assertEquals(target, roundTrip(readout).helm().navTarget());
        }
    }

    @Test
    @DisplayName("Issue #276: the hull's tow state crosses the wire in every state; an omitted Helm carries none")
    void towStateRoundTrips() {
        HelmStationProjection widest = widestHelm();
        for (TowState tow : TowState.values()) {
            HelmStationProjection helm = widest.with(widest.navTarget(), tow);
            BridgeReadoutProjection readout = new BridgeReadoutProjection(
                    true, 3L, new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                    helm, EngineeringStationProjection.omitted(),
                    List.of(), 0, ControlLeaseProjection.omitted(),
                    TacticalStationProjection.omitted(), ScienceStationProjection.omitted(),
                    DamageControlStationProjection.omitted());
            assertEquals(tow, roundTrip(readout).helm().tow());
        }
        assertThrows(IllegalArgumentException.class, () -> new HelmStationProjection(false, Optional.empty(),
                ControlAuthorityProjection.omitted(), List.of(), Optional.empty(), TowState.HELD),
                "an omitted Helm projection carries no tow state");
    }

    @Test
    @DisplayName("Issue #685: her hull's last impact crosses the wire on every face and layer, and its absence too")
    void helmImpactRoundTrips() {
        HelmStationProjection widest = widestHelm();
        HelmStationProjection none = new HelmStationProjection(true, widest.kinematics(), widest.authority(),
                widest.degradedActuators(), widest.navTarget(), widest.tow());
        assertEquals(Optional.empty(), roundTrip(withHelm(none)).helm().lastImpact());
        for (ShieldRegion side : ShieldRegion.values()) {
            for (HelmImpactProjection.Layer layer : HelmImpactProjection.Layer.values()) {
                HelmImpactProjection impact = new HelmImpactProjection(side.ordinal() % 2 == 0, side, layer,
                        124, 3);
                assertEquals(Optional.of(impact), roundTrip(withHelm(none.withImpact(impact))).helm().lastImpact());
            }
        }
    }

    @Test
    @DisplayName("Issue #685: her collision warning crosses the wire in every band, contact or ground, with no data")
    void helmWarningRoundTrips() {
        HelmStationProjection widest = widestHelm();
        HelmStationProjection none = new HelmStationProjection(true, widest.kinematics(), widest.authority(),
                widest.degradedActuators(), widest.navTarget(), widest.tow());
        assertEquals(Optional.empty(), roundTrip(withHelm(none)).helm().warning());
        for (HelmWarningProjection.Band band : HelmWarningProjection.Band.values()) {
            for (boolean terrain : new boolean[] {false, true}) {
                HelmWarningProjection warning = new HelmWarningProjection(band, terrain, 48, 400, !terrain);
                assertEquals(Optional.of(warning), roundTrip(withHelm(none.withWarning(warning))).helm().warning());
            }
        }
    }

    private static BridgeReadoutProjection withHelm(HelmStationProjection helm) {
        return new BridgeReadoutProjection(
                true, 3L, new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                helm, EngineeringStationProjection.omitted(),
                List.of(), 0, ControlLeaseProjection.omitted(),
                TacticalStationProjection.omitted(), ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());
    }

    @Test
    @DisplayName("an omitted member survives as an omitted member, never as a blanked one")
    void omittedMembersStayOmitted() {
        BridgeReadoutProjection readout = new BridgeReadoutProjection(
                true, 9L, new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(),
                List.of(), 0, ControlLeaseProjection.omitted(),
                TacticalStationProjection.omitted(), ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());

        BridgeReadoutProjection decoded = roundTrip(readout);

        assertEquals(readout, decoded);
        assertFalse(decoded.helm().present());
        assertFalse(decoded.engineering().present());
        assertFalse(decoded.control().present());
        assertFalse(decoded.tactical().present());
        assertFalse(decoded.science().present());
        assertFalse(decoded.damageControl().present());
    }

    @Test
    @DisplayName("a readout or a removal with bytes left over is refused, not half-read")
    void trailingBytesAreRefused() {
        FriendlyByteBuf readout = new FriendlyByteBuf(Unpooled.buffer());
        BridgeReadoutPacket.write(readout, BridgeReadoutPacket.Payload.readout(884_211L, maximumReadout()));
        readout.writeByte(0);
        assertThrows(IllegalArgumentException.class, () -> BridgeReadoutPacket.read(readout));

        FriendlyByteBuf clear = new FriendlyByteBuf(Unpooled.buffer());
        BridgeReadoutPacket.write(clear, BridgeReadoutPacket.Payload.clear(77L));
        clear.writeByte(1);
        assertThrows(IllegalArgumentException.class, () -> BridgeReadoutPacket.read(clear));
    }

    @Test
    @DisplayName("an entitlement removal round-trips with no readout at all")
    void entitlementRemovalRoundTrips() {
        BridgeReadoutPacket.Payload clear = BridgeReadoutPacket.Payload.clear(77L);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());

        BridgeReadoutPacket.write(buf, clear);

        assertEquals(clear, BridgeReadoutPacket.read(buf));
        assertEquals(9, buf.readerIndex(), "a removal is a ship id and one bit, and nothing else");
    }

    @Test
    @DisplayName("the client store applies a newer version and refuses a replayed one")
    void theClientStoreRefusesAStaleVersion() {
        try {
            BridgeReadoutClientState.reset();
            BridgeReadoutProjection first = versioned(1L);
            BridgeReadoutProjection second = versioned(2L);

            assertTrue(BridgeReadoutClientState.accept(5L, roundTrip(first)));
            assertTrue(BridgeReadoutClientState.accept(5L, roundTrip(second)));
            assertFalse(BridgeReadoutClientState.accept(5L, roundTrip(first)),
                    "a replayed delivery must not move a client's readout backwards");
            assertEquals(2L, BridgeReadoutClientState.readout(5L).orElseThrow().stateVersion());

            BridgeReadoutClientState.clear(5L);
            assertTrue(BridgeReadoutClientState.readout(5L).isEmpty());
        } finally {
            // The store is a per-JVM singleton shared with every other test in this source set.
            BridgeReadoutClientState.reset();
        }
    }

    private static BridgeReadoutProjection versioned(long version) {
        return new BridgeReadoutProjection(
                true, version, new BridgeAlertProjection(true, AlertLevel.NOMINAL, List.of()),
                HelmStationProjection.omitted(), EngineeringStationProjection.omitted(),
                List.of(), 0, ControlLeaseProjection.omitted(),
                TacticalStationProjection.omitted(), ScienceStationProjection.omitted(),
                DamageControlStationProjection.omitted());
    }

    private static BridgeReadoutProjection roundTrip(BridgeReadoutProjection readout) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        BridgeReadoutPacket.write(buf, BridgeReadoutPacket.Payload.readout(1L, readout));
        return BridgeReadoutPacket.read(buf).readout().orElseThrow();
    }

    private static BridgeReadoutProjection maximumReadout() {
        return new BridgeReadoutProjection(
                true,
                Long.MAX_VALUE,
                widestAlerts(),
                widestHelm(),
                widestEngineering(),
                widestCrew(),
                Integer.MAX_VALUE,
                new ControlLeaseProjection(
                        true, Optional.of(WIDEST_ROLE), Optional.of(ControlSharing.EXCLUSIVE),
                        true, Optional.of(WIDEST_NAME), Optional.of(Long.MAX_VALUE)),
                widestTactical(),
                widestScience(),
                widestDamageControl());
    }

    private static TacticalStationProjection widestTactical() {
        List<TacticalStationProjection.ShieldRegionRow> regions = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.add(new TacticalStationProjection.ShieldRegionRow(
                    region, 1_000_000, true, true, 1_000_000, Integer.MAX_VALUE, 1000,
                    dev.voidcraft.contract.tactical.PowerFeed.SHORT, 950));
        }
        return TacticalStationProjection.of(regions, ShieldColour.VIOLET);
    }

    private static ScienceStationProjection widestScience() {
        List<ScienceStationProjection.SensorArrayRow> arrays = new ArrayList<>();
        for (int index = 1; index <= ScienceStationProjection.MAX_ROWS; index++) {
            arrays.add(new ScienceStationProjection.SensorArrayRow(
                    new ComponentKey(index), SensorMode.FOCUSED));
        }
        return new ScienceStationProjection(true, arrays);
    }

    private static DamageControlStationProjection widestDamageControl() {
        // Every field is at its own record's declared maximum (32 characters; DamageControlTaskProjection
        // itself refuses anything wider), not this wire's more generous MAX_CAUSE_KEY_CHARS margin — a
        // task this wide is the widest one the contract can actually construct.
        String text = "t".repeat(32);
        List<String> oneEntry = List.of("s".repeat(32));
        List<DamageControlTaskProjection> tasks = new ArrayList<>();
        for (int index = 0; index < DamageControlStationProjection.MAX_TASKS; index++) {
            tasks.add(new DamageControlTaskProjection(
                    "SUPPRESS_HAZARD", index, -index, index * 3, 1.0, text,
                    oneEntry, oneEntry, oneEntry, text, text));
        }
        // ADR-0068's rows at their caps too: breaches, doors and unpowered equipment, type ids at their
        // longest.
        List<dev.voidcraft.contract.bridge.DamageControlBreachRow> breaches = new ArrayList<>();
        for (int index = 0; index < DamageControlStationProjection.MAX_BREACHES; index++) {
            breaches.add(new dev.voidcraft.contract.bridge.DamageControlBreachRow(-index, index, 70_000_000, true));
        }
        List<dev.voidcraft.contract.bridge.DamageControlBulkheadRow> doors = new ArrayList<>();
        for (int index = 0; index < DamageControlStationProjection.MAX_BULKHEADS; index++) {
            doors.add(new dev.voidcraft.contract.bridge.DamageControlBulkheadRow(index, -index, 12_345_678, false,
                    dev.voidcraft.model.atmosphere.BulkheadOutcome.PRESSURE_INTERLOCK));
        }
        List<dev.voidcraft.contract.bridge.DamageControlUnpoweredRow> dark = new ArrayList<>();
        for (int index = 0; index < DamageControlStationProjection.MAX_UNPOWERED; index++) {
            dark.add(new dev.voidcraft.contract.bridge.DamageControlUnpoweredRow(
                    "voidcraft:" + "u".repeat(
                            dev.voidcraft.contract.bridge.DamageControlUnpoweredRow.MAX_TYPE_CHARS - 10),
                    index, index, -index, dev.voidcraft.model.power.PowerShedReason.LINK_LIMITED));
        }
        return new DamageControlStationProjection(true, tasks, Integer.MAX_VALUE, breaches, Integer.MAX_VALUE, doors,
                dark, Integer.MAX_VALUE);
    }

    private static BridgeAlertProjection widestAlerts() {
        // Every entry is a hazard: its ship-local cell is the widest source target the format has,
        // so this is the alert list that costs the most bytes rather than merely the most rows.
        String causeKey = "voidcraft:hazard." + "f".repeat(BridgeReadoutPacket.MAX_CAUSE_KEY_CHARS - 17);
        List<BridgeAlert> entries = new ArrayList<>();
        for (int index = 0; index < BridgeReadoutProjection.MAX_ALERTS; index++) {
            entries.add(new BridgeAlert(
                    AlertLevel.CRITICAL, AlertSource.HAZARD, Optional.empty(), Optional.empty(),
                    Optional.empty(), Optional.empty(),
                    Optional.of(new BlockCell(index, -index, index * 7)), causeKey));
        }
        return new BridgeAlertProjection(true, AlertLevel.CRITICAL, entries);
    }

    private static HelmStationProjection widestHelm() {
        List<ComponentKey> degraded = new ArrayList<>();
        for (int index = 1; index <= HelmStationProjection.MAX_DEGRADED; index++) {
            degraded.add(new ComponentKey(index));
        }
        KinematicsProjection kinematics = new KinematicsProjection(
                new TickStamp(9_001L),
                7L,
                new WorldPoint(1.5, -2.25, 3.125),
                Rotation.IDENTITY,
                new WorldVector(12.5, -0.25, 3.0),
                new WorldVector(0.125, 0.25, -0.5));
        ControlAuthorityProjection authority = new ControlAuthorityProjection(
                true,
                HelmStatus.SATURATED,
                Optional.of(AllocationOutcome.SATURATED),
                new Wrench(new ModelVector(10.0, 20.0, 30.0), new ModelVector(-1.0, -2.0, -3.0)),
                true,
                64,
                8,
                new AssistFlags(true, true, true, true, true, true, true),
                true);
        return new HelmStationProjection(true, Optional.of(kinematics), authority, degraded,
                Optional.of(new NavTargetProjection(Long.MAX_VALUE, Integer.MAX_VALUE)), TowState.TOWING_AND_HELD,
                Optional.of(new HelmImpactProjection(true, ShieldRegion.VENTRAL, HelmImpactProjection.Layer.FIELD,
                        HelmImpactProjection.MAX_DECIS, HelmImpactProjection.MAX_CELLS)),
                Optional.of(new HelmWarningProjection(HelmWarningProjection.Band.COLLISION, true,
                        HelmWarningProjection.MAX_DECIS, HelmWarningProjection.MAX_DECIS, true)));
    }

    private static EngineeringStationProjection widestEngineering() {
        List<ReactorNodeProjection> reactors = new ArrayList<>();
        for (int index = 1; index <= EngineeringStationProjection.MAX_ROWS; index++) {
            reactors.add(new ReactorNodeProjection(
                    new PowerNodeId(index), ReactorMode.SCRAMMED, 4096, 2048, 1024, 3072,
                    1999, 1000, ThermalAlarmLevel.CRITICAL, ReactorAlarmCause.THERMAL_CRITICAL));
        }
        List<PowerNetworkDetailProjection> networks = new ArrayList<>();
        for (int index = 1; index <= EngineeringStationProjection.MAX_ROWS; index++) {
            networks.add(new PowerNetworkDetailProjection(
                    new PowerNetworkId(index), 8192, 4096, true, true, 2000));
        }
        return new EngineeringStationProjection(true, reactors, networks, Integer.MAX_VALUE);
    }

    private static List<StationSessionProjection> widestCrew() {
        List<StationSessionProjection> crew = new ArrayList<>();
        for (int index = 0; index < BridgeReadoutProjection.MAX_CREW; index++) {
            crew.add(new StationSessionProjection(
                    true, Optional.of(WIDEST_ROLE), Optional.of(SessionState.OPEN),
                    Optional.of(StationAccessMode.PHYSICAL), true, Optional.of(WIDEST_NAME)));
        }
        return crew;
    }
}
