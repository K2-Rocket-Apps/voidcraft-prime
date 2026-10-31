package dev.voidcraft.adapter.vs.networking;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.voidcraft.adapter.vs.serialization.VsActiveChunksSerialization;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.properties.IShipActiveChunksSet;
import org.valkyrienskies.core.impl.chunk_tracking.ShipActiveChunksSet;
import org.valkyrienskies.core.impl.shadow.Fq;
import org.valkyrienskies.core.impl.shadow.Fr;
import org.valkyrienskies.core.impl.shadow.Fs;
import org.valkyrienskies.core.impl.shadow.Ft;
import org.valkyrienskies.core.impl.util.serialization.VSJacksonUtil;

/**
 * ADR-0146 against the pinned Valkyrien Skies 2.4.11 delta codec, encoder and receiver, driven the way the server ship
 * world's network pass ({@code Et.i()}) drives them: one codec shared by every ship, one encoder per ship whose memory
 * the pass reads and writes itself, and for each player in turn a buffer holding, per ship, her id and
 * {@code codec.a(encoder.b, tree, buffer)} followed by {@code encoder.b = tree}. {@code VsShipDeltaFanOutMixin}'s one
 * line is {@code baselineFor(encoder.b, tree)} in place of {@code encoder.b} in that call; {@link Server#pass} applies it
 * exactly there. The hulls grow from the real assembly plate into the Strake's measured 42 columns, as a live spawn
 * does.
 */
class ShipDeltaFanOutTest {

    static final class Holder {
        private IShipActiveChunksSet activeChunksSet = new ShipActiveChunksSet(new LongOpenHashSet());

        public Holder() {
        }
    }

    private static ObjectMapper canonical(ObjectMapper base) {
        ObjectMapper result = base.copy();
        VsActiveChunksSerialization.register(result);
        return result;
    }

    private static final ObjectMapper DELTA = canonical(VSJacksonUtil.INSTANCE.getDeltaMapper());
    private static final ObjectMapper INITIAL = canonical(VSJacksonUtil.INSTANCE.getDefaultMapper());
    private static final ObjectMapper PACKET = canonical(VSJacksonUtil.INSTANCE.getPacketMapper());

    /** The supported assembler's 7x7 seed plate at a shipyard origin: twelve columns. */
    private static Holder plate(int originX, int originZ) {
        Holder result = new Holder();
        for (int x = -3; x <= 3; x++) {
            for (int z = -3; z <= 3; z++) {
                int cx = (originX + x) >> 4;
                int cz = (originZ + z) >> 4;
                result.activeChunksSet.add(cx, cz);
                result.activeChunksSet.add(cx - 1, cz);
                result.activeChunksSet.add(cx + 1, cz);
                result.activeChunksSet.add(cx, cz - 1);
                result.activeChunksSet.add(cx, cz + 1);
            }
        }
        assertEquals(12, result.activeChunksSet.getSize());
        return result;
    }

    /** The Strake's measured 42-column footprint, offset by whole columns, in three ticks of a streamed build. */
    private static List<List<int[]>> strakeGrowth(int columnOffsetX) {
        List<int[]> all = new ArrayList<>();
        for (int x = -1_791_875; x <= -1_791_870; x++) {
            boolean edge = x == -1_791_875 || x == -1_791_870;
            int first = edge ? 768_125 : 768_124;
            int last = edge ? 768_128 : (x == -1_791_872 || x == -1_791_873 ? 768_132 : 768_131);
            for (int z = first; z <= last; z++) {
                all.add(new int[] {x + columnOffsetX, z});
            }
        }
        assertEquals(42, all.size());
        return List.of(all.subList(0, 14), all.subList(14, 30), all.subList(30, 42));
    }

    /** A copy of a ship as a create packet carries it, which is where a client's ship and receiver start. */
    private static Holder created(Holder ship) throws Exception {
        return PACKET.readValue(PACKET.writeValueAsBytes(ship), Holder.class);
    }

    /** One player's client: per ship, the engine's receiver and the ship it updates. */
    private static final class Client {
        final Map<Long, Object> receivers = new LinkedHashMap<>();
        final Map<Long, Holder> ships = new LinkedHashMap<>();
        final List<byte[]> received = new ArrayList<>();

        void create(long id, Holder ship, Fq<?> codec) throws Exception {
            Holder copy = created(ship);
            ships.put(id, copy);
            receivers.put(id, Fr.class.getDeclaredConstructor(Fq.class, Object.class)
                    .newInstance(codec, INITIAL.valueToTree(copy)));
        }

        /** The client's ship-delta handler: per entry, an id and that ship's patch, decoded and applied. */
        void receive(ByteBuf bytes) throws Exception {
            received.add(ByteBufUtil.getBytes(bytes));
            while (bytes.isReadable()) {
                long id = bytes.readLong();
                Object receiver = receivers.get(id);
                JsonNode decoded = (JsonNode) receiver.getClass().getMethod("a", ByteBuf.class)
                        .invoke(receiver, bytes);
                DELTA.readerForUpdating(ships.get(id)).readValue(decoded);
            }
        }

        int columns(long id) {
            return ships.get(id).activeChunksSet.getSize();
        }
    }

    /** The server: ships, each with its one encoder, all sharing one codec. */
    private static final class Server {
        /** The one codec, held as the pass holds it: the interface, called with the encoder's untyped memory. */
        @SuppressWarnings({"unchecked", "rawtypes"})
        final Fq<Object> codec = (Fq) new Ft(DELTA);
        final Map<Long, Holder> ships = new LinkedHashMap<>();
        final Map<Long, Object> encoders = new LinkedHashMap<>();

        long launch(long id, Holder ship) throws ReflectiveOperationException {
            ships.put(id, ship);
            encoders.put(id, Fs.class.getDeclaredConstructor(Fq.class, JsonNode.class)
                    .newInstance(codec, DELTA.valueToTree(ship)));
            return id;
        }

        /** One {@code Et.i()} pass over {@code clients}, in order; {@code fanOut} null is the engine as it ships. */
        void pass(List<Client> clients, ShipDeltaFanOut fanOut) throws Exception {
            if (fanOut != null) {
                fanOut.begin();
            }
            for (Client client : clients) {
                ByteBuf bytes = Unpooled.buffer();
                try {
                    for (Map.Entry<Long, Holder> ship : ships.entrySet()) {
                        if (!client.ships.containsKey(ship.getKey())) {
                            continue;
                        }
                        Object encoder = encoders.get(ship.getKey());
                        bytes.writeLong(ship.getKey());
                        JsonNode tree = DELTA.valueToTree(ship.getValue());
                        Object remembered = Fs.class.getField("b").get(encoder);
                        Object from = fanOut == null ? remembered : fanOut.baselineFor(remembered, tree);
                        codec.a(from, tree, bytes);
                        Fs.class.getField("b").set(encoder, tree);
                    }
                    client.receive(bytes);
                } finally {
                    bytes.release();
                }
            }
            if (fanOut != null) {
                fanOut.end();
            }
        }

        void grow(long id, List<int[]> columns) {
            for (int[] column : columns) {
                ships.get(id).activeChunksSet.add(column[0], column[1]);
            }
        }

        int columns(long id) {
            return ships.get(id).activeChunksSet.getSize();
        }
    }

    private static final int STRAKE_X = -28_669_952;
    private static final int STRAKE_Z = 12_290_047;

    @Test
    void thePinnedPassLeavesTheSecondPlayerWithoutTheColumnsTheHullGrewInto() throws Exception {
        Server server = new Server();
        long strake = server.launch(5, plate(STRAKE_X, STRAKE_Z));
        Client first = new Client();
        Client second = new Client();
        first.create(strake, server.ships.get(strake), server.codec);
        second.create(strake, server.ships.get(strake), server.codec);
        for (List<int[]> tick : strakeGrowth(0)) {
            server.grow(strake, tick);
            server.pass(List.of(first, second), null);
        }
        server.pass(List.of(first, second), null);
        assertTrue(server.columns(strake) > 12, "the hull grew past her plate");
        assertEquals(server.columns(strake), first.columns(strake), "the first player is sent every change");
        assertNotEquals(server.columns(strake), second.columns(strake),
                "the second player is diffed from the first player's tree and never holds her whole");
    }

    @Test
    void withTheFanOutEveryPlayerIsSentTheSameDeltaAndHoldsEveryShipWhole() throws Exception {
        Server server = new Server();
        long endeavourLike = server.launch(4, plate(STRAKE_X, STRAKE_Z));
        long strake = server.launch(5, plate(STRAKE_X + 4_096, STRAKE_Z));
        List<Client> clients = List.of(new Client(), new Client(), new Client());
        for (Client client : clients) {
            client.create(endeavourLike, server.ships.get(endeavourLike), server.codec);
            client.create(strake, server.ships.get(strake), server.codec);
        }
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        List<List<int[]>> first = strakeGrowth(0);
        List<List<int[]>> second = strakeGrowth(256);
        for (int tick = 0; tick < 3; tick++) {
            server.grow(endeavourLike, first.get(tick));
            server.grow(strake, second.get(2 - tick));
            server.pass(clients, fanOut);
        }
        server.pass(clients, fanOut);
        for (Client client : clients) {
            for (long id : List.of(endeavourLike, strake)) {
                assertEquals(server.columns(id), client.columns(id));
                assertEquals(DELTA.valueToTree(server.ships.get(id)), DELTA.valueToTree(client.ships.get(id)));
            }
        }
        for (int i = 0; i < clients.get(0).received.size(); i++) {
            assertArrayEquals(clients.get(0).received.get(i), clients.get(1).received.get(i));
            assertArrayEquals(clients.get(0).received.get(i), clients.get(2).received.get(i));
        }
        assertEquals(0, fanOut.held(), "a finished pass holds no tree");
    }

    @Test
    void onePlayerIsSentExactlyTheBytesTheEngineSendsAlone() throws Exception {
        Server engine = new Server();
        Server fixed = new Server();
        long a = engine.launch(5, plate(STRAKE_X, STRAKE_Z));
        fixed.launch(5, plate(STRAKE_X, STRAKE_Z));
        Client alone = new Client();
        Client aloneFixed = new Client();
        alone.create(a, engine.ships.get(a), engine.codec);
        aloneFixed.create(a, fixed.ships.get(a), fixed.codec);
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        for (List<int[]> tick : strakeGrowth(0)) {
            engine.grow(a, tick);
            fixed.grow(a, tick);
            engine.pass(List.of(alone), null);
            fixed.pass(List.of(aloneFixed), fanOut);
        }
        assertEquals(alone.received.size(), aloneFixed.received.size());
        for (int i = 0; i < alone.received.size(); i++) {
            assertArrayEquals(alone.received.get(i), aloneFixed.received.get(i));
        }
    }

    @Test
    void aPlayerCreatedMidGrowthIsUpdatedFromItsCreateOn() throws Exception {
        Server server = new Server();
        long strake = server.launch(5, plate(STRAKE_X, STRAKE_Z));
        Client early = new Client();
        early.create(strake, server.ships.get(strake), server.codec);
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        List<List<int[]>> growth = strakeGrowth(0);
        server.grow(strake, growth.get(0));
        server.pass(List.of(early), fanOut);
        // The engine sends a create in the tick a player starts tracking a ship and leaves that ship out of the pass.
        server.grow(strake, growth.get(1));
        Client late = new Client();
        late.create(strake, server.ships.get(strake), server.codec);
        server.pass(List.of(early), fanOut);
        server.grow(strake, growth.get(2));
        server.pass(List.of(late, early), fanOut);
        server.pass(List.of(early, late), fanOut);
        assertEquals(server.columns(strake), early.columns(strake));
        assertEquals(server.columns(strake), late.columns(strake));
    }

    @Test
    void eachEncodeInAPassIsDiffedFromTheTreeItsShipsEncoderHeldWhenThePassBegan() {
        ShipDeltaFanOut fanOut = new ShipDeltaFanOut();
        Object shipAStart = new Object();
        Object shipBStart = new Object();
        Object a1 = new Object();
        Object a2 = new Object();
        Object b1 = new Object();
        Object b2 = new Object();
        fanOut.begin();
        assertSame(shipAStart, fanOut.baselineFor(shipAStart, a1), "first player, ship A: her own memory");
        assertSame(shipBStart, fanOut.baselineFor(shipBStart, b1), "first player, ship B: her own memory");
        assertSame(shipAStart, fanOut.baselineFor(a1, a2), "second player, ship A: from where the pass began");
        assertSame(shipBStart, fanOut.baselineFor(b1, b2), "second player, ship B: the same, ship by ship");
        assertSame(shipAStart, fanOut.baselineFor(a2, new Object()), "and every player after");
        fanOut.end();
        assertEquals(0, fanOut.held());
        fanOut.begin();
        assertSame(a2, fanOut.baselineFor(a2, new Object()), "the next pass starts from the encoder's memory");
        fanOut.end();
    }
}
