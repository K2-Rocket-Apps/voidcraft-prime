package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * No hull this mod builds keeps its air in with a block that lets air past (a ladder, bars, a sign). Every hull's own
 * blocks are read as the production seal table reads them, its doors shut, and the air outside is followed inward: it
 * must reach no cell that it could not reach if every such fitting were a wall.
 */
class ShippedHullsHoldAirTest {

    private static final byte OPEN = 0;
    private static final byte SEALED = 1;
    private static final byte FITTING = 2;

    static Stream<String> hulls() {
        return sources().keySet().stream();
    }

    private static Map<String, Supplier<HullSource>> sources() {
        Map<String, Supplier<HullSource>> all = new LinkedHashMap<>();
        for (CastHull hull : CastHull.values()) {
            if (hull != CastHull.TEMPEST) {
                all.put(hull.shipName(), () -> hull.blueprint().asSource());
            }
        }
        all.put("Endeavour 2", () -> EndeavourTwoHull.blueprint().asSource());
        all.put("Endeavour 3", () -> EndeavourThreeHull.blueprint().asSource());
        all.put("Endeavour 4", () -> EndeavourFourHull.blueprint().asSource());
        all.put("Endeavour 5", () -> EndeavourFiveHull.blueprint().asSource());
        all.put(HorizonHull.SHIP_NAME, () -> HorizonHull.blueprint().asSource());
        all.put(BastionHull.SHIP_NAME, () -> BastionHull.blueprint().asSource());
        all.put(ThessalyHull.SHIP_NAME, () -> ThessalyHull.blueprint().asSource());
        all.put(ConcordanceHull.SHIP_NAME, () -> ConcordanceHull.blueprint().asSource());
        all.put("USS Aeternum", () -> AeternumHull.build().hull().ship.asSource());
        all.put("Tender", () -> TenderHull.blueprint().asSource());
        all.put("shuttle", () -> ShuttleHull.blueprint().asSource());
        all.put("escape pod", () -> EscapePodHull.blueprint().asSource());
        for (HullProfile profile : HullProfile.values()) {
            all.put(profile.shipKey(), () -> new CoscoHull(profile));
        }
        return all;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hulls")
    @DisplayName("no leaky fitting is what keeps a hull's air in")
    void noFittingStandsInForPlating(String name) {
        Raster raster = new Raster(sources().get(name).get());
        assertTrue(raster.blocks > 0, "a hull with blocks");
        BitSet outsideIfFittingsSealed = raster.outside(false);
        BitSet outside = raster.outside(true);
        long inside = (long) raster.cells.length - outsideIfFittingsSealed.cardinality() - raster.count(SEALED);

        TreeSet<String> leaks = new TreeSet<>();
        for (int i = outside.nextSetBit(0); i >= 0; i = outside.nextSetBit(i + 1)) {
            if (raster.cells[i] == FITTING && raster.lets(i, outside, outsideIfFittingsSealed)) {
                leaks.add(raster.types.get(i) + " at " + raster.cellOf(i));
            }
        }
        System.out.println("AIRTIGHT " + name + ": " + raster.blocks + " blocks, " + inside + " cells inside, fittings "
                + raster.fittings + ", leaks " + leaks);
        assertEquals("[]", leaks.toString(), name + " lets her air out past these blocks");
    }

    /** One hull's blocks as the seal table reads them, in a box one cell wider than she is. */
    private static final class Raster {
        private final BlockRegion box;
        private final int sizeX;
        private final int sizeY;
        private final int sizeZ;
        private final byte[] cells;
        private final Map<Integer, String> types = new HashMap<>();
        private final Map<String, Integer> fittings = new TreeMap<>();
        private long blocks;

        Raster(HullSource hull) {
            BlockRegion b = hull.bounds();
            box = BlockRegion.between(b.min().offset(-1, -1, -1), b.max().offset(1, 1, 1));
            sizeX = box.max().x() - box.min().x() + 1;
            sizeY = box.max().y() - box.min().y() + 1;
            sizeZ = box.max().z() - box.min().z() + 1;
            cells = new byte[Math.multiplyExact(Math.multiplyExact(sizeX, sizeY), sizeZ)];
            SealCatalog seals = ProductionSealCatalog.create();
            Map<BlockTypeId, Byte> read = new HashMap<>();
            for (HullSource.SectionKey section : hull.sections()) {
                hull.fillSection(section, (x, y, z, type, facing) -> {
                    byte kind = read.computeIfAbsent(type, t -> kindOf(seals, t));
                    int i = index(x, y, z);
                    cells[i] = kind;
                    blocks++;
                    if (kind == FITTING) {
                        types.put(i, type.toString());
                        fittings.merge(type.toString(), 1, Integer::sum);
                    }
                });
            }
        }

        private static byte kindOf(SealCatalog seals, BlockTypeId type) {
            CellState state = seals.classify(new BlockSample(new BlockCell(0, 0, 0), type, true));
            if (state.equals(CellState.AIR)) {
                return FITTING;
            }
            return state.substance() == CellSubstance.VENT ? OPEN : SEALED;
        }

        int index(int x, int y, int z) {
            return ((x - box.min().x()) * sizeY + (y - box.min().y())) * sizeZ + (z - box.min().z());
        }

        BlockCell cellOf(int i) {
            return new BlockCell(i / (sizeY * sizeZ) + box.min().x(), i / sizeZ % sizeY + box.min().y(),
                    i % sizeZ + box.min().z());
        }

        long count(byte kind) {
            long n = 0;
            for (byte cell : cells) {
                n += cell == kind ? 1 : 0;
            }
            return n;
        }

        /** The cells the air outside reaches, from the corner of the box, which is always outside. */
        BitSet outside(boolean pastFittings) {
            BitSet reached = new BitSet(cells.length);
            int[] queue = new int[1 << 16];
            int head = 0;
            int tail = 1;
            reached.set(0);
            while (head != tail) {
                int at = queue[head];
                head = (head + 1) & (queue.length - 1);
                for (int next : beside(at)) {
                    if (next >= 0 && !reached.get(next)
                            && (cells[next] == OPEN || pastFittings && cells[next] == FITTING)) {
                        reached.set(next);
                        queue[tail] = next;
                        tail = (tail + 1) & (queue.length - 1);
                        if (tail == head) {
                            int[] wider = Arrays.copyOf(queue, queue.length * 2);
                            // The ring wraps at head: put the wrapped part after the rest, so it is one run again.
                            System.arraycopy(queue, 0, wider, queue.length, head);
                            tail = queue.length + head;
                            queue = wider;
                        }
                    }
                }
            }
            return reached;
        }

        /** Whether a fitting the air outside reaches has a cell beside it that only leaky fittings let it into. */
        boolean lets(int fitting, BitSet outside, BitSet outsideIfFittingsSealed) {
            for (int next : beside(fitting)) {
                if (next >= 0 && cells[next] == OPEN && outside.get(next) && !outsideIfFittingsSealed.get(next)) {
                    return true;
                }
            }
            return false;
        }

        private int[] beside(int at) {
            int z = at % sizeZ;
            int y = at / sizeZ % sizeY;
            int x = at / (sizeY * sizeZ);
            return new int[] {x > 0 ? at - sizeY * sizeZ : -1, x + 1 < sizeX ? at + sizeY * sizeZ : -1,
                y > 0 ? at - sizeZ : -1, y + 1 < sizeY ? at + sizeZ : -1, z > 0 ? at - 1 : -1,
                z + 1 < sizeZ ? at + 1 : -1};
        }
    }
}
