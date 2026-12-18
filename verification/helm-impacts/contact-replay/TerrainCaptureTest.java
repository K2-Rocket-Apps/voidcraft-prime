package dev.voidcraft.adapter.vs.contact;

import java.util.ArrayList;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

final class TerrainCaptureTest {
    private static void emptySections() {
        var calls = new AtomicInteger();
        var sampled = new ArrayList<Integer>();
        var loaded = new AtomicBoolean(true);
        var source = new TerrainCapture.Source() {
            public boolean resident(int x, int z) { return loaded.get(); }
            public boolean emptySection(int x, int y, int z) {
                if (!loaded.get()) throw new AssertionError("queried unavailable section");
                calls.incrementAndGet();
                return y < -16 || y >= 0;
            }
            public ContactMaterial.Cell read(int x, int y, int z) {
                sampled.add(y);
                return ReplayMaterials.recorded(1, x, y, z, "Block{minecraft:stone}");
            }
        };
        var capture = new TerrainCapture(-2, -19, 0, -1, 3, 1, 9);
        var budget = new AtomicInteger(1);
        if (capture.advance(9, source, () -> budget.getAndDecrement() > 0) || !sampled.isEmpty())
            throw new AssertionError("read cells inside verified air");
        loaded.set(false);
        if (capture.advance(9, source, () -> true) || !sampled.isEmpty())
            throw new AssertionError("skipped unloaded section");
        loaded.set(true);
        if (!capture.advance(9, source, () -> true) || calls.get() != 3 || sampled.size() != 16)
            throw new AssertionError("unexpected number of section reads");
        var result = capture.take(9);
        for (int i = 0; i < 16; i++)
            if (sampled.get(i) != i - 16 || result.get(i).y() != i - 16)
                throw new AssertionError("lost negative Y boundary");
    }

    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("invalid survey accepted");
    }

    public static void main(String[] args) throws Exception {
        emptySections();
        // ridge104: the integrated client initializes the adapter classes
        // before the server thread can own the first terrain measurement.
        var init = new FutureTask<>(() -> new TerrainCapture(-17, 48, -1, -15, 51, 1, 7));
        new Thread(init).start();
        var capture = init.get();
        var resident = new AtomicBoolean();
        var budget = new AtomicInteger(2);
        var seen = new ArrayList<String>();
        var source = new TerrainCapture.Source() {
            public boolean resident(int x, int z) {
                return x != -16 || resident.get();
            }

            public ContactMaterial.Cell read(int x, int y, int z) {
                seen.add(x + "/" + y + "/" + z);
                return y == 49 ? null : ReplayMaterials.recorded(1, x,y,z, "Block{minecraft:stone}");
            }
        };
        if (capture.advance(7, source, () -> budget.getAndDecrement() > 0) || seen.size() != 2)
            throw new AssertionError("did not yield inside column");
        rejects(() -> capture.take(7));
        if (capture.advance(7, source, () -> true) || seen.size() != 3)
            throw new AssertionError("missing chunk counted as air");
        resident.set(true);
        var foreign = new FutureTask<>(() -> {
            rejects(() -> capture.advance(7, source, () -> true));
            return true;
        });
        new Thread(foreign).start();
        foreign.get();
        if (!capture.advance(7, source, () -> true)) throw new AssertionError("failed to resume");
        var cells = capture.take(7);
        var expected = new ArrayList<String>();
        for (int z = -1; z < 1; z++)
            for (int x = -17; x < -15; x++)
                for (int y = 48; y < 51; y++) expected.add(x + "/" + y + "/" + z);
        if (!seen.equals(expected) || cells.size() != 8 || !(cells instanceof TerrainBuild.Stock))
            throw new AssertionError("lost, copied or repeated cells");
        rejects(() -> capture.take(7));
        var changed = new TerrainCapture(0,0,0,1,1,1,7);
        if (!changed.advance(7, source, () -> true)) throw new AssertionError("missing cell");
        rejects(() -> changed.take(8));
        rejects(() -> changed.take(7));
        var stale = new TerrainCapture(0,0,0,1,1,1,7);
        rejects(() -> stale.advance(8, source, () -> true));
        rejects(() -> stale.advance(7, source, () -> true));
        rejects(() -> stale.take(7));
    }
}
