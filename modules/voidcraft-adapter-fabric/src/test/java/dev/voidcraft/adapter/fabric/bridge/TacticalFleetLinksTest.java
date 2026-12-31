package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Action;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Member;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Seat;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.View;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import io.netty.buffer.Unpooled;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

class TacticalFleetLinksTest implements TacticalFleetLinks.Access {
    private final TacticalFleetLinks links = new TacticalFleetLinks();
    private final Seat first = new Seat(new ShipKey(11), new SessionKey(101, 1));
    private final Seat second = new Seat(new ShipKey(12), new SessionKey(102, 1));
    private final List<Seat> seats = List.of(first, second);
    private final ShipKey enemy = new ShipKey(13);
    private boolean lost, hostile;

    @Override
    public boolean friendly(Seat a, Seat b) {
        return !hostile;
    }

    @Override
    public long token(Seat seat, ShipKey ship) {
        if (seat.equals(second) && lost && ship.equals(enemy)) {
            return 0;
        }
        return seat.session().session() * 100 + ship.value();
    }

    @Override
    public Optional<ShipKey> hostile(Seat seat, long token) {
        return token > 0 && token == token(seat, enemy) ? Optional.of(enemy) : Optional.empty();
    }

    @Override
    public Optional<ShipKey> designated(Seat seat) {
        return Optional.of(enemy);
    }

    private int invite() {
        links.press(this, seats, first, Action.INVITE, 10112, 0, 0, 1);
        assertTrue(links.view(this, first).members().isEmpty());
        return links.view(this, second).reply();
    }

    private void pair() {
        int id = invite();
        assertEquals(Action.INVITE, links.view(this, second).pending());
        links.press(this, seats, second, Action.ACCEPT, 10211, 0, id, 2);
        assertTrue(links.view(this, first).leading());
        assertEquals(10112, links.view(this, first).members().get(0).contact());
    }

    @Test
    void invitationAloneCannotOrderAndDeclinedOrExpiredRepliesCannotBeReplayed() {
        int id = invite();
        links.press(this, seats, first, Action.FOCUS, 10112, 10113, 0, 2);
        assertEquals(Action.INVITE, links.view(this, second).pending());
        links.press(this, seats, second, Action.DECLINE, 10211, 0, id, 3);
        links.press(this, seats, second, Action.ACCEPT, 10211, 0, id, 4);
        assertTrue(links.empty());
        id = invite();
        links.press(this, seats, second, Action.ACCEPT, 10211, 0, id, 602);
        assertTrue(links.empty());
    }

    @Test
    void onlyTheConsentingReceiverCanDesignateAndOnlyWithItsOwnFreshToken() {
        pair();
        links.press(this, seats, first, Action.FOCUS, 10112, 10113, 0, 3);
        var view = links.view(this, second);
        assertEquals(10213, view.focus());
        assertEquals(0, links.press(this, seats, second, Action.ACCEPT, 10211, 10213, view.reply() + 1, 4));
        assertEquals(10213, links.press(this, seats, second, Action.ACCEPT, 10211, 10213, view.reply(), 5));
        assertEquals(0, links.press(this, seats, second, Action.ACCEPT, 10211, 10213, view.reply(), 6));
        links.press(this, seats, first, Action.FOCUS, 0, 10113, 0, 7);
        var next = links.view(this, second);
        lost = true;
        assertEquals(0, links.press(this, seats, second, Action.ACCEPT, 10211, 10213, next.reply(), 8));
        assertEquals(Action.NONE, links.view(this, second).pending());
        assertEquals(0, links.view(this, second).members().get(0).target());
    }

    @Test
    void occupancyAndFriendshipAreRequiredForEveryOrder() {
        pair();
        var replacement = new Seat(second.ship(), new SessionKey(102, 2));
        links.refresh(this, List.of(first, replacement), 3);
        assertTrue(links.empty());
        pair();
        hostile = true;
        links.press(this, seats, first, Action.FORM, 0, 0, 0, 4);
        assertTrue(links.empty());
        invite();
        assertTrue(links.empty());
    }

    @Test
    void vesselLabelStaysWithinTwelveVanillaShortsAndClearsUnusedCharacters() {
        var slots = BridgeStationBlockEntity.tacticalLabelData();
        assertEquals(12, slots.getCount());
        TacticalConsoleMenu.encodeLabel(slots, "USS Endeavour ABCDEFGHIJKLMN");
        assertEquals("USS ENDEAVOUR ABCDEFGHIJ", TacticalConsoleMenu.decodeLabel(slots));
        TacticalConsoleMenu.encodeLabel(slots, "Strake!");
        assertEquals("STRAKE!", TacticalConsoleMenu.decodeLabel(slots));
        TacticalConsoleMenu.encodeLabel(slots, "");
        assertEquals("", TacticalConsoleMenu.decodeLabel(slots));
    }

    @Test
    void evenTheLargestViewUsesOnly163BytesIncludingTheMenuAndRejectsTrailingBytes() {
        var view = new View(true, Collections.nCopies(TacticalFleetLinks.LIMIT, new Member(3, 7, Action.FORM)),
                Action.NONE, 0, 0, 0);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            TacticalFleetChannel.write(buffer, view);
            assertEquals(163, 4 + buffer.readableBytes());
            assertEquals(view, TacticalFleetChannel.read(buffer));
            TacticalFleetChannel.write(buffer, view);
            buffer.writeByte(0);
            assertThrows(IllegalArgumentException.class, () -> TacticalFleetChannel.read(buffer));
        } finally {
            buffer.release();
        }
    }
}
