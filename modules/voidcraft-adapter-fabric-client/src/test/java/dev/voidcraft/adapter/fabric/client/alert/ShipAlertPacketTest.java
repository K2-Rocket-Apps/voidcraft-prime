package dev.voidcraft.adapter.fabric.client.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.alert.ShipAlertPacket;
import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161's alert codec: the fullest projection the contract can hold survives the wire unchanged
 * under every scope, the widest legal encoding fits the ceiling the packet declares, and a decoder
 * refuses what the contract would refuse.
 */
class ShipAlertPacketTest {

    private static final long SHIP_ID = Long.MIN_VALUE;

    @Test
    @DisplayName("a maximum projection round-trips unchanged under every scope")
    void maximumProjectionRoundTripsUnderEveryScope() {
        List<ShipAlertEntry> named = maximumEntries();
        Set<ShipAlertKind.SubjectType> covered = EnumSet.noneOf(ShipAlertKind.SubjectType.class);
        for (ShipAlertEntry entry : named) {
            covered.add(entry.subject().map(ShipAlertSubject::type).orElse(ShipAlertKind.SubjectType.NONE));
        }
        assertEquals(EnumSet.allOf(ShipAlertKind.SubjectType.class), covered, "every subject type is exercised");
        assertEquals(ShipAlertProjection.MAX_ENTRIES, named.size());
        for (ShipAlertProjection.Scope scope : ShipAlertProjection.Scope.values()) {
            List<ShipAlertEntry> entries = scope == ShipAlertProjection.Scope.HUD
                    ? named.stream().map(ShipAlertEntry::withoutSubject).toList()
                    : named;
            ShipAlertProjection projection = new ShipAlertProjection(
                    true, Long.MAX_VALUE, scope, AlertLevel.CRITICAL, entries, Integer.MAX_VALUE);
            ShipAlertPacket.Payload sent = ShipAlertPacket.Payload.projection(SHIP_ID, projection);

            FriendlyByteBuf buf = encode(sent);
            int encodedBytes = buf.readableBytes();
            ShipAlertPacket.Payload received = ShipAlertPacket.read(buf);

            assertEquals(sent, received, scope + ": the decoded payload equals the sent one");
            assertEquals(0, buf.readableBytes(), scope + ": the decoder consumes exactly what was written");
            assertTrue(encodedBytes <= ShipAlertPacket.MAX_ENCODED_BYTES,
                    scope + ": " + encodedBytes + " B exceeds the declared ceiling");
        }
    }

    @Test
    @DisplayName("the widest legal encoding stays inside the declared per-delivery ceiling")
    void widestLegalEncodingFitsTheCeiling() {
        // A cell subject is the widest subject (a tag plus three fixed ints, where an id is at most a
        // ten-byte varlong). An event-raised entry carries its lifetime; a held one carries zero.
        List<ShipAlertEntry> widest = new ArrayList<>();
        for (int index = 0; index < ShipAlertProjection.MAX_ENTRIES; index++) {
            ShipAlertKind kind = index % 2 == 0 ? ShipAlertKind.HULL_BREACH : ShipAlertKind.FIRE;
            widest.add(new ShipAlertEntry(kind, kind.maximumLevel(),
                    Optional.of(ShipAlertSubject.cell(new BlockCell(Integer.MIN_VALUE, Integer.MAX_VALUE,
                            Integer.MIN_VALUE + index))),
                    ShipAlertEntry.MAX_COUNT, false, ShipAlertEntry.MAX_REMAINING_TICKS));
        }
        ShipAlertPacket.Payload sent = ShipAlertPacket.Payload.projection(SHIP_ID, new ShipAlertProjection(
                true, Long.MAX_VALUE, ShipAlertProjection.Scope.OVERVIEW, AlertLevel.CRITICAL, widest,
                Integer.MAX_VALUE));

        FriendlyByteBuf buf = encode(sent);
        int widestBytes = buf.readableBytes();
        int clearBytes = encode(ShipAlertPacket.Payload.clear(SHIP_ID)).readableBytes();
        System.out.println(String.format(Locale.ROOT,
                "issue-161 alert codec widestEncodedBytes=%d clearEncodedBytes=%d maxEncodedBytes=%d"
                        + " maxEntries=%d maxCount=%d maxRemainingTicks=%d",
                widestBytes, clearBytes, ShipAlertPacket.MAX_ENCODED_BYTES, ShipAlertProjection.MAX_ENTRIES,
                ShipAlertEntry.MAX_COUNT, ShipAlertEntry.MAX_REMAINING_TICKS));

        assertTrue(widestBytes <= ShipAlertPacket.MAX_ENCODED_BYTES,
                "the widest legal alert delivery is " + widestBytes + " B");
        assertEquals(sent, ShipAlertPacket.read(buf));
    }

    @Test
    @DisplayName("the entitlement-removal form round-trips as a clear")
    void clearPayloadRoundTrips() {
        ShipAlertPacket.Payload sent = ShipAlertPacket.Payload.clear(884_211L);
        FriendlyByteBuf buf = encode(sent);

        ShipAlertPacket.Payload received = ShipAlertPacket.read(buf);

        assertEquals(sent, received);
        assertTrue(received.projection().isEmpty());
        assertEquals(0, buf.readableBytes());
    }

    @Test
    @DisplayName("decoding refuses an entry count above the contract's maximum")
    void decodingRefusesTooManyEntries() {
        FriendlyByteBuf buf = header(ShipAlertProjection.Scope.STATION.ordinal());
        buf.writeVarInt(0);
        buf.writeByte(ShipAlertProjection.MAX_ENTRIES + 1);

        assertThrows(IllegalArgumentException.class, () -> ShipAlertPacket.read(buf));
    }

    @Test
    @DisplayName("decoding refuses an enum ordinal the vocabulary does not have")
    void decodingRefusesUnknownOrdinals() {
        FriendlyByteBuf badScope = header(ShipAlertProjection.Scope.values().length);
        badScope.writeVarInt(0);
        badScope.writeByte(0);
        assertThrows(IllegalArgumentException.class, () -> ShipAlertPacket.read(badScope));

        FriendlyByteBuf badKind = header(ShipAlertProjection.Scope.HUD.ordinal());
        badKind.writeVarInt(0);
        badKind.writeByte(1);
        badKind.writeByte(ShipAlertKind.values().length);
        badKind.writeByte(AlertLevel.CRITICAL.ordinal());
        badKind.writeByte(ShipAlertKind.SubjectType.NONE.ordinal());
        badKind.writeVarInt(1);
        badKind.writeBoolean(true);
        badKind.writeVarInt(0);
        assertThrows(IllegalArgumentException.class, () -> ShipAlertPacket.read(badKind));

        FriendlyByteBuf badSubject = header(ShipAlertProjection.Scope.STATION.ordinal());
        badSubject.writeVarInt(0);
        badSubject.writeByte(1);
        badSubject.writeByte(ShipAlertKind.HULL_BREACH.ordinal());
        badSubject.writeByte(AlertLevel.CRITICAL.ordinal());
        badSubject.writeByte(ShipAlertKind.SubjectType.values().length);
        assertThrows(IllegalArgumentException.class, () -> ShipAlertPacket.read(badSubject));
    }

    @Test
    @DisplayName("the contract refuses a HUD-scope projection that names a subject")
    void hudScopeWithASubjectIsRefused() {
        ShipAlertEntry named = new ShipAlertEntry(ShipAlertKind.SHIELDS_HIT, AlertLevel.CAUTION,
                Optional.of(ShipAlertSubject.region(ShieldRegion.FORWARD)), 3, false, 60);

        assertThrows(IllegalArgumentException.class, () -> new ShipAlertProjection(
                true, 1L, ShipAlertProjection.Scope.HUD, AlertLevel.CRITICAL, List.of(named), 0));
    }

    /** Eight entries covering every subject type, extreme values, held and event-raised. */
    private static List<ShipAlertEntry> maximumEntries() {
        int ttl = ShipAlertEntry.MAX_REMAINING_TICKS;
        int max = ShipAlertEntry.MAX_COUNT;
        return List.of(
                entry(ShipAlertKind.HULL_BREACH, ShipAlertSubject.cell(
                        new BlockCell(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE)), max, false, ttl),
                entry(ShipAlertKind.TORPEDO_INCOMING, null, max, false, ttl),
                entry(ShipAlertKind.SHIELDS_COLLAPSED, ShipAlertSubject.region(ShieldRegion.VENTRAL), max, true, 0),
                entry(ShipAlertKind.DECOMPRESSION,
                        ShipAlertSubject.connection(new ConnectionId(Long.MAX_VALUE)), max, true, 0),
                entry(ShipAlertKind.REACTOR_WARNING,
                        ShipAlertSubject.reactor(new PowerNodeId(Long.MAX_VALUE)), max, true, 0),
                entry(ShipAlertKind.FIRE, ShipAlertSubject.cell(
                        new BlockCell(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE)), 1, true, 0),
                entry(ShipAlertKind.PROPULSION_OFFLINE,
                        ShipAlertSubject.component(new ComponentKey(Long.MAX_VALUE)), max, true, 0),
                entry(ShipAlertKind.POWER_OVERLOAD,
                        ShipAlertSubject.network(new PowerNetworkId(Long.MAX_VALUE)), max, true, 0));
    }

    private static ShipAlertEntry entry(
            ShipAlertKind kind, ShipAlertSubject subject, int count, boolean held, int remaining) {
        return new ShipAlertEntry(kind, kind.maximumLevel(), Optional.ofNullable(subject), count, held, remaining);
    }

    private static FriendlyByteBuf encode(ShipAlertPacket.Payload payload) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        ShipAlertPacket.write(buf, payload);
        return buf;
    }

    /** A present projection's header up to, but not including, the rolled-up counter. */
    private static FriendlyByteBuf header(int scopeOrdinal) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        buf.writeLong(SHIP_ID);
        buf.writeBoolean(true);
        buf.writeVarLong(1L);
        buf.writeByte(scopeOrdinal);
        buf.writeByte(AlertLevel.CRITICAL.ordinal());
        return buf;
    }
}
