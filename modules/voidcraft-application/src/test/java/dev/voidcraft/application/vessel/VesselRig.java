package dev.voidcraft.application.vessel;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.adapter.fake.FakeVesselYard;
import dev.voidcraft.application.vessel.VesselSpawner.Declared;
import dev.voidcraft.domain.vessel.ArrivalHold;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.domain.vessel.SiteTickets;
import dev.voidcraft.domain.vessel.VesselBindings;
import dev.voidcraft.domain.vessel.VesselLedger;
import dev.voidcraft.domain.vessel.VesselLog;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselLedgerSnapshot;
import dev.voidcraft.model.content.VesselRecordState;
import dev.voidcraft.model.content.VesselSpawn;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Everything a spawner test needs: a fake world and yard, a ledger that keeps its durable content across a hard stop,
 * recording bindings, tickets and arrival hold, and a fuse that can stop the process before any observable effect.
 */
final class VesselRig {

    static final DimensionKey SPACE = VesselSpawner.SPACE;
    static final BlockTypeId HULL = new BlockTypeId("voidcraft", "hull_plating");
    static final BlockTypeId CONSOLE = new BlockTypeId("voidcraft", "helm_console");
    static final CelestialKey TEMPLATE = new CelestialKey("voidcraft", "tug");
    static final CelestialKey KEY = new CelestialKey("voidcraft", "cradle_skiff");
    static final int AT_X = 150_000;
    static final int AT_Y = 128;
    static final int AT_Z = 400;

    /** Thrown before the n-th observable effect, so that effect and everything after it never happens. */
    static final class Crash extends Error {
        private static final long serialVersionUID = 1L;

        Crash(String where) {
            super(where);
        }
    }

    /** The count of effects, and the one before which to stop. */
    static final class Fuse {
        private final int blowAt;
        int effects;
        final List<String> log = new ArrayList<>();

        Fuse(int blowAt) {
            this.blowAt = blowAt;
        }

        void effect(String what) {
            if (effects++ == blowAt) {
                throw new Crash(what + " (effect " + (effects - 1) + ")");
            }
            log.add(what);
        }
    }

    /**
     * A ledger whose bytes reach its durable content only {@link #WRITE_DELAY_TICKS} drains after the put, as a real
     * writer thread's do, and which loses every write still in flight when the process is killed.
     */
    static final class MemoryLedger implements VesselLedger {
        static final int WRITE_DELAY_TICKS = 2;

        private record Pending(VesselLedgerRecord record, int[] ticksLeft, Runnable onDurable, Runnable onFailed,
                boolean fails) {
        }

        private final VesselRig rig;
        VesselLedgerSnapshot durable = VesselLedgerSnapshot.empty();
        VesselLedgerSnapshot memory = VesselLedgerSnapshot.empty();
        final List<Pending> pending = new ArrayList<>();
        int puts;
        int failNext;
        String unusable;

        MemoryLedger(VesselRig rig) {
            this.rig = rig;
        }

        void crash() {
            memory = durable;
            pending.clear();
        }

        @Override
        public boolean usable() {
            return unusable == null;
        }

        @Override
        public String unusableReason() {
            return unusable == null ? "" : unusable;
        }

        @Override
        public List<VesselLedgerRecord> records() {
            return memory.records();
        }

        @Override
        public Optional<VesselLedgerRecord> record(CelestialKey key, int revision) {
            return memory.records().stream().filter(r -> r.key().equals(key) && r.revision() == revision).findFirst();
        }

        @Override
        public void put(VesselLedgerRecord record, Runnable onDurable, Runnable onFailed) {
            if (unusable != null) {
                throw new IllegalStateException("unusable");
            }
            rig.effect("ledger " + record.state() + " r" + record.revision());
            puts++;
            memory = memory.with(record);
            boolean fails = failNext > 0;
            if (fails) {
                failNext--;
            } else if (record.state() == VesselRecordState.STANDING && rig.failStanding) {
                fails = true;
            }
            pending.add(new Pending(record, new int[] {WRITE_DELAY_TICKS}, onDurable, onFailed, fails));
        }

        @Override
        public void drain() {
            List<Pending> done = new ArrayList<>();
            for (Pending write : pending) {
                if (--write.ticksLeft()[0] <= 0) {
                    done.add(write);
                }
            }
            pending.removeAll(done);
            for (Pending write : done) {
                if (write.fails()) {
                    write.onFailed().run();
                } else {
                    durable = durable.with(write.record());
                    rig.log.add("durable " + write.record().state() + " r" + write.record().revision());
                    write.onDurable().run();
                }
            }
        }
    }

    final FakeShipWorld world;
    final FakeVesselYard yard;
    final MemoryLedger ledger = new MemoryLedger(this);
    final Map<CelestialKey, ShipKey> bound = new LinkedHashMap<>();
    final List<String> log = new ArrayList<>();
    final List<String> infos = new ArrayList<>();
    final List<String> warns = new ArrayList<>();
    final List<String> tickets = new ArrayList<>();
    final Map<String, Integer> yardCalls = new HashMap<>();
    final List<Integer> assembleTicks = new ArrayList<>();
    final List<Integer> mutationsPerCommit = new ArrayList<>();
    boolean refuseBind;
    boolean failStanding;
    int saveFails;
    Fuse fuse;
    VesselSpawner spawner;
    long now = 1_000L;

    VesselRig() {
        this.world = new FakeShipWorld();
        this.yard = new FakeVesselYard(world);
        boot();
    }

    void effect(String what) {
        if (fuse != null) {
            fuse.effect(what);
        } else {
            log.add(what);
        }
    }

    /** A fresh spawner over the same world, yard, ledger and bindings: a restart that did not crash. */
    void boot() {
        spawner = new VesselSpawner(new VesselSpawner.Deps(world.directory(), world.state(), fusedBlocks(),
                countingYard(), ledger, bindings(), (dimension, box) -> tickets.add(box.min() + ".." + box.max()),
                arrival(), () -> {
                    effect("save");
                    if (saveFails > 0) {
                        saveFails--;
                        throw new IllegalStateException("disk full");
                    }
                    yard.save();
                }, logSink()));
    }

    /** A hard stop: the engine and the ledger lose what they had not saved, then a fresh spawner boots. */
    void crash(boolean keepUnsavedShips, boolean remintKeys) {
        yard.crash(keepUnsavedShips, remintKeys);
        ledger.crash();
        fuse = null;
        boot();
    }

    private VesselLog logSink() {
        return new VesselLog() {
            @Override
            public void info(String line) {
                infos.add(line);
            }

            @Override
            public void warn(String line) {
                warns.add(line);
            }
        };
    }

    private VesselBindings bindings() {
        return new VesselBindings() {
            @Override
            public boolean bind(CelestialKey vessel, ShipKey ship) {
                if (refuseBind) {
                    return false;
                }
                if (!ship.equals(bound.get(vessel))) {
                    effect("bind " + vessel);
                }
                bound.put(vessel, ship);
                return true;
            }

            @Override
            public void unbind(CelestialKey vessel) {
                effect("unbind " + vessel);
                bound.remove(vessel);
            }

            @Override
            public Optional<ShipKey> boundTo(CelestialKey vessel) {
                return Optional.ofNullable(bound.get(vessel));
            }
        };
    }

    private ArrivalHold arrival() {
        return new ArrivalHold() {
            @Override
            public void hold(ShipKey ship) {
                effect("arrival hold");
            }

            @Override
            public void arrived(ShipKey ship) {
                effect("arrival arrived");
            }
        };
    }

    @SuppressWarnings("unchecked")
    private <T> T proxy(Class<T> type, T target, InvocationHandlerBefore before) {
        InvocationHandler handler = (proxy, method, args) -> {
            before.call(method, args);
            try {
                return method.invoke(target, args);
            } catch (InvocationTargetException failed) {
                throw failed.getCause();
            }
        };
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler);
    }

    private interface InvocationHandlerBefore {
        void call(Method method, Object[] args);
    }

    private dev.voidcraft.domain.ship.ShipBlockPort fusedBlocks() {
        return proxy(dev.voidcraft.domain.ship.ShipBlockPort.class, world.blocks(), (method, args) -> {
            if (method.getName().equals("commit")) {
                var plan = (dev.voidcraft.model.block.BlockMutationPlan) args[0];
                effect("commit " + plan.mutations().size());
            }
        });
    }

    private ShipConstructionPort countingYard() {
        return proxy(ShipConstructionPort.class, yard, (method, args) -> {
            yardCalls.merge(method.getName(), 1, Integer::sum);
            switch (method.getName()) {
                case "assemble" -> {
                    effect("assemble");
                    assembleTicks.add((int) now);
                }
                case "delete" -> effect("delete");
                default -> { }
            }
        });
    }

    // -----------------------------------------------------------------
    // Content
    // -----------------------------------------------------------------

    static VesselTemplate.Block block(int x, int y, int z, BlockTypeId type, BlockFacing facing) {
        return new VesselTemplate.Block(new BlockCell(x, y, z), type, Optional.ofNullable(facing));
    }

    /** A hull of a few dozen blocks with a console, and one plate cell emptied. */
    static VesselTemplate tug() {
        List<VesselTemplate.Block> blocks = new ArrayList<>();
        for (int x = -2; x <= 2; x++) {
            for (int z = -4; z <= 4; z++) {
                blocks.add(block(x, 1, z, HULL, null));
            }
        }
        blocks.add(block(0, 2, 3, CONSOLE, BlockFacing.NORTH));
        return new VesselTemplate(TEMPLATE, "Tug", blocks, List.of(new BlockCell(3, 0, 3)));
    }

    /** A solid box of the given extent, which is how a hull of thousands of blocks is made. */
    static VesselTemplate solid(int dx, int dy, int dz) {
        List<VesselTemplate.Block> blocks = new ArrayList<>();
        for (int x = 0; x < dx; x++) {
            for (int y = 1; y <= dy; y++) {
                for (int z = 0; z < dz; z++) {
                    blocks.add(block(x - dx / 2, y, z - dz / 2, HULL, null));
                }
            }
        }
        return new VesselTemplate(TEMPLATE, "Big", blocks, List.of());
    }

    static Declared declared(CelestialKey key, VesselTemplate template, int revision, int x, int z, BlockFacing bow) {
        return new Declared(key, new VesselSpawn(template.key(), revision, x, AT_Y, z, bow), template);
    }

    static Declared skiff() {
        return declared(KEY, tug(), 1, AT_X, AT_Z, BlockFacing.WEST);
    }

    void declare(Declared... declared) {
        spawner.catalogChanged(List.of(declared), 2_048);
    }

    // -----------------------------------------------------------------
    // Time
    // -----------------------------------------------------------------

    /** One server tick: the engine's reconciliation, then P3, then P8. */
    void tick() {
        yard.reconcile();
        spawner.tick(now);
        spawner.commit(now);
        now++;
    }

    void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            tick();
        }
    }

    /** Runs until the vessel stands, at most {@code limit} ticks. */
    void runUntilStanding(CelestialKey key, int limit) {
        for (int i = 0; i < limit; i++) {
            tick();
            Optional<VesselView> view = spawner.view(key);
            if (view.isPresent() && view.get().state().equals("STANDING")) {
                return;
            }
        }
        throw new AssertionError(key + " did not stand within " + limit + " ticks: " + spawner.status());
    }

    // -----------------------------------------------------------------
    // Reading the world
    // -----------------------------------------------------------------

    List<ShipKey> shipsLabelled(String label) {
        return yard.shipsLabelled(label).ships();
    }

    /** The shipyard cell of the plate centre of a ship, the way the spawner derives it from the frame. */
    BlockCell plateCell(ShipKey ship, int x, int y, int z) {
        ShipFrame frame = world.frameOf(ship);
        ModelPoint at = frame.toModel(new WorldPoint(x + 0.5, y + 0.5, z + 0.5));
        return new BlockCell((int) Math.round(at.x() - 0.5), (int) Math.round(at.y() - 0.5),
                (int) Math.round(at.z() - 0.5));
    }

    int blockCount(ShipKey ship) {
        return world.placedBlocks(ship).size();
    }

    BlockRegion box(int x0, int y0, int z0, int x1, int y1, int z1) {
        return BlockRegion.between(new BlockCell(x0, y0, z0), new BlockCell(x1, y1, z1));
    }

    VesselLedgerRecord recordOf(CelestialKey key, int revision) {
        return Objects.requireNonNull(ledger.record(key, revision).orElse(null), "no record for " + key);
    }

    boolean standing(CelestialKey key, int revision) {
        return ledger.record(key, revision).map(r -> r.state() == VesselRecordState.STANDING).orElse(false);
    }
}
