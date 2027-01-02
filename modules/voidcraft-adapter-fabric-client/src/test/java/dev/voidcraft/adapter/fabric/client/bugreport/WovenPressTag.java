package dev.voidcraft.adapter.fabric.client.bugreport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.internal.UnsafeAllocator;
import dev.voidcraft.adapter.fabric.bugreport.BugRecorderNetworking;
import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityPosePacket;
import dev.voidcraft.client.bugreport.BugRecording;
import dev.voidcraft.client.bugreport.RecordedEvent;
import dev.voidcraft.contract.bugreport.BugRecorderCodec;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.fabricmc.fabric.impl.networking.AbstractChanneledNetworkAddon;
import net.fabricmc.fabric.impl.networking.client.ClientPlayNetworkAddon;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundCustomPayloadPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * The questions {@link ConsolePressTagRegistrationTest} asks. Fabric's class loader loads this class, so
 * {@code ClientPacketListener} has every mod's mixins in it.
 *
 * <p>No client runs. The packet listener, the client and its player are the real classes, made without their
 * constructors and given only what a send reads; the connection under the listener keeps what leaves, in the order it
 * leaves. The server runs a player's packets on its own thread in the order they arrive, a recorder tag as much as a
 * click, and a press takes the last tag that arrived before it ({@code ServerBugTraceTest}): so the last tag to leave
 * ahead of each click must be the one the recorder noted the click under.
 */
public final class WovenPressTag {

    static {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    /** The ship the held player stands on, as both ends name her. */
    private static final long SHIP = 7L;

    private WovenPressTag() {
    }

    /** A held player's click is the packet a report of their feet goes just ahead of. */
    public static void aPressBehindAReportKeepsItsOwnTag() throws ReflectiveOperationException {
        Door door = Door.open();
        door.press(37);
        assertTrue(door.reportsBefore(0),
                "a report of the held player's feet left ahead of the click: " + door.described());
        door.assertJoined();
    }

    /** At most one report a client tick, so a second click in the same tick leaves with no report ahead of it. */
    public static void aPressWithNoReportKeepsItsOwnTag() throws ReflectiveOperationException {
        Door door = Door.open();
        door.press(32);
        door.press(33);
        assertTrue(door.reportsBefore(0), "the first click had its report: " + door.described());
        assertFalse(door.reportsBefore(1), "no second report in the tick: " + door.described());
        door.assertJoined();
    }

    /** The client's packet door, a held player recording, and what left through it. */
    private static final class Door {

        private final List<Packet<?>> wire;
        private final ClientPacketListener listener;

        private Door(List<Packet<?>> wire, ClientPacketListener listener) {
            this.wire = wire;
            this.listener = listener;
        }

        static Door open() throws ReflectiveOperationException {
            List<Packet<?>> wire = new ArrayList<>();
            Wire connection = blank(Wire.class);
            connection.sent = wire;
            ClientPacketListener listener = blank(ClientPacketListener.class);
            set(ClientPacketListener.class, listener, "connection", connection);
            ClientPlayNetworkAddon addon = blank(ClientPlayNetworkAddon.class);
            set(AbstractChanneledNetworkAddon.class, addon, "sendableChannelsView",
                    Set.of(BugRecorderNetworking.CONTROL, CrewGravityPosePacket.CHANNEL));
            fieldOf(ClientPacketListener.class, ClientPlayNetworkAddon.class).set(listener, addon);

            Minecraft client = blank(Minecraft.class);
            set(Minecraft.class, client, "gameThread", Thread.currentThread());
            LocalPlayer player = blank(LocalPlayer.class);
            set(LocalPlayer.class, player, "connection", listener);
            set(Entity.class, player, "position", new Vec3(0.5, 130.0, 0.5));
            client.player = player;
            set(Minecraft.class, null, "instance", client);

            set(CrewGravityClient.class, null, "active", true);
            set(CrewGravityClient.class, null, "serverHeld", true);
            set(CrewGravityClient.class, null, "ship", SHIP);
            set(CrewGravityClient.class, null, "serverShip", SHIP);
            Object reports = get(CrewGravityClient.class, "POSE_REPORTS");
            reports.getClass().getMethod("reset").invoke(reports);

            set(BugRecorderClient.class, null, "current", new BugRecording("woven", "NORMAL", 0L));
            set(BugRecorderClient.class, null, "nextAction", 0L);
            set(BugRecorderClient.class, null, "recording", true);
            return new Door(wire, listener);
        }

        /** A console key pressed on the open menu: the packet vanilla's game mode sends for it. */
        void press(int button) {
            listener.send(new ServerboundContainerButtonClickPacket(1, button));
        }

        /** Whether a report of the feet left ahead of the click with this index. */
        boolean reportsBefore(int click) {
            return reportsBetween(click - 1, click);
        }

        /** Whether a report of the feet left after one click and before a later one (-1: from the start). */
        boolean reportsBetween(int after, int before) {
            int clicks = -1;
            for (Packet<?> packet : wire) {
                if (packet instanceof ServerboundContainerButtonClickPacket) {
                    clicks++;
                    if (clicks == before) {
                        return false;
                    }
                } else if (clicks == after && channel(packet, CrewGravityPosePacket.CHANNEL.toString())) {
                    return true;
                }
            }
            return false;
        }

        /** The last tag ahead of each click is the action the client recorded the click as. */
        void assertJoined() throws ReflectiveOperationException {
            List<Long> tagged = new ArrayList<>();
            long lastTag = 0L;
            for (Packet<?> packet : wire) {
                if (channel(packet, BugRecorderNetworking.CONTROL.toString())) {
                    BugRecorderCodec.Control control = tagOf(packet);
                    if (control.op() == BugRecorderCodec.Op.ACTION) {
                        lastTag = control.value();
                    }
                } else if (packet instanceof ServerboundContainerButtonClickPacket) {
                    tagged.add(lastTag);
                }
            }
            BugRecording recording = (BugRecording) get(BugRecorderClient.class, "current");
            List<Long> recorded = recording.events().stream()
                    .filter(event -> event.kind().equals(RecordedEvent.Kinds.BUTTON))
                    .map(RecordedEvent::actionId).toList();
            assertFalse(recorded.isEmpty(), "the recorder noted the presses");
            assertEquals(recorded, tagged, "each click the client recorded, behind its own tag: " + described());
        }

        /** What left, in order: each tag with its action, each report, each click with its button. */
        String described() {
            List<String> left = new ArrayList<>();
            for (Packet<?> packet : wire) {
                if (channel(packet, BugRecorderNetworking.CONTROL.toString())) {
                    left.add("tag " + tagOf(packet).value());
                } else if (channel(packet, CrewGravityPosePacket.CHANNEL.toString())) {
                    left.add("report");
                } else if (packet instanceof ServerboundContainerButtonClickPacket click) {
                    left.add("click " + click.getButtonId());
                } else {
                    left.add(packet.getClass().getSimpleName());
                }
            }
            return String.join(", ", left);
        }

        private static BugRecorderCodec.Control tagOf(Packet<?> packet) {
            FriendlyByteBuf data = ((ServerboundCustomPayloadPacket) packet).getData();
            return BugRecorderCodec.decodeControl(
                    new FriendlyByteBuf(data.copy()).readByteArray(BugRecorderCodec.MAX_CONTROL_BYTES));
        }

        private static boolean channel(Packet<?> packet, String name) {
            return packet instanceof ServerboundCustomPayloadPacket payload
                    && payload.getIdentifier().toString().equals(name);
        }
    }

    /** A connection that keeps what it is given to send, in order. */
    public static final class Wire extends Connection {

        List<Packet<?>> sent;

        private Wire() {
            super(null);
        }

        @Override
        public void send(Packet<?> packet) {
            sent.add(packet);
        }
    }

    private static <T> T blank(Class<T> type) {
        try {
            return UnsafeAllocator.INSTANCE.newInstance(type);
        } catch (Exception e) {
            throw new AssertionError(type.getName(), e);
        }
    }

    private static void set(Class<?> owner, Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object get(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }

    /** The one field of a type that a mixin added. */
    private static Field fieldOf(Class<?> owner, Class<?> type) {
        for (Field field : owner.getDeclaredFields()) {
            if (field.getType() == type) {
                field.setAccessible(true);
                return field;
            }
        }
        throw new AssertionError("no " + type.getSimpleName() + " field on " + owner.getName());
    }
}
