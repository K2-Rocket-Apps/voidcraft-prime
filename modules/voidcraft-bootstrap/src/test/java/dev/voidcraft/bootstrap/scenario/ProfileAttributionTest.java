package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import dev.voidcraft.contract.profile.FocusKind;
import dev.voidcraft.contract.profile.ProfileView;
import dev.voidcraft.diagnostics.profile.ShipLabels;
import dev.voidcraft.contract.profile.ProfileRequest;
import dev.voidcraft.contract.profile.ProfileWire;
import dev.voidcraft.diagnostics.profile.ProfileSession;
import dev.voidcraft.model.profile.ShipProbe;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Locale;
import dev.voidcraft.diagnostics.profile.WorkLedger;
import dev.voidcraft.model.profile.TickWork;
import java.util.concurrent.atomic.AtomicLong;

class ProfileAttributionTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-00000000f1ee");
    /** The label shape ScenarioBuild writes, so a benchmark pays for turning it into a name. */
    private static final ShipLabels LABELS = new ShipLabels() {
        @Override
        public String slug(dev.voidcraft.model.ship.ShipHandle ship) {
            return "voidcraft-scenario-1-fleet-corvette-" + ship.ship().value();
        }

        @Override
        public java.util.Collection<String> scenarios() {
            return java.util.List.of("fleet");
        }
    };

    @Test
    void flightAndDamageIncludeAllFourLiveShips() {
        ScenarioHarness harness = new ScenarioHarness();
        FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        ScenarioManager manager = new ScenarioManager(
                new ScenarioRegistry().register(new FleetScenario()), harness.systems, stage);
        harness.step(null);
        java.util.List<String> started = manager.start("fleet", new ScenarioStartRequest(
                FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f, Optional.of(PLAYER),
                OptionalInt.of(3)));
        assertEquals("Starting scenario: FLEET ACTION (3 enemy ships)", started.get(0));
        ScenarioRun run = manager.active().orElseThrow();
        harness.runUntil(manager, 6_000, () -> run.lifecycle() == ScenarioLifecycle.STAGED || run.lifecycle().ended());
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle(), run.failure() + "\n"
                + String.join("\n", stage.announcements()));

        AtomicLong timer = new AtomicLong();
        WorkLedger work = new WorkLedger(() -> timer.addAndGet(100_000L));
        harness.damage.profile(work);
        harness.propulsion.profile(work);
        harness.helm.profile(work);
        harness.flight.profile(work);
        harness.shields.profile(work);
        var lookups = new java.util.concurrent.atomic.AtomicInteger();
        harness.sensorSweep.profile(work, ship -> {
            lookups.incrementAndGet();
            return harness.world.directory().resolve(ship).value().orElse(null);
        });
        work.begin(false);
        harness.step(manager);
        assertEquals(0, lookups.get(), "No registry lookup in off or aggregate-only mode");
        work.begin(true);
        work.next(1, TickWork.PHYSICS_INGEST);
        harness.step(manager);
        work.finish(timer.get() + 100_000, -1, 0);
        assertEquals(true, lookups.get() > 0, "The crewed fleet exercised sensor attribution");
        var overview = work.overview(FocusKind.NONE, 0, LABELS);
        assertEquals(4, overview.ships().size());
        assertEquals(0, overview.moreShips());
        assertEquals(overview.shipsUs(), overview.ships().stream().mapToInt(r -> r.meanUs()).sum());
        assertEquals(overview.wallUs(), overview.minecraftUs() + overview.skiesUs() + overview.voidcraftUs()
                + overview.otherUs());
        assertEquals(true, overview.ships().stream().allMatch(r -> r.name().startsWith("Corvette ")),
                overview.ships().toString());
        for (TickWork system : java.util.List.of(TickWork.DAMAGE, TickWork.PROPULSION, TickWork.HELM,
                TickWork.SHIELDS)) {
            var ranked = work.overview(FocusKind.SYSTEM, system.ordinal(), LABELS).focus().orElseThrow();
            assertEquals(4, ranked.ships().size(), system.name());
            assertEquals(true, overview.systems().stream().anyMatch(w -> w.id() == system.ordinal()), system.name());
        }
        var ship = work.overview(FocusKind.SHIP, overview.ships().get(0).id(), LABELS).focus().orElseThrow();
        assertEquals(overview.ships().get(0).meanUs(), ship.meanUs());
        assertEquals(ScenarioLifecycle.STAGED, run.lifecycle());
        if ("1".equals(System.getenv("VOIDCRAFT_TPS_BENCH"))) {
            benchmark(harness, manager);
            assertEquals(ScenarioLifecycle.STAGED, run.lifecycle());
        }
    }

    /** Alternate modes every tick so warm-up, GC and unrelated system load are spread across the samples. */
    private static void benchmark(ScenarioHarness rig, ScenarioManager manager) {
        var bean = ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().getId();
        long startGc = gcMillis();
        var modes = new Trial[] {new Trial("baseline"), new Trial("off"), new Trial("summary"), new Trial("overview"),
            new Trial("focus")};
        for (int i = -60; i < Trial.N; i++) {
            for (int j = 0; j < modes.length; j++) {
                Trial t = modes[Math.floorMod(j + i, modes.length)];
                ProfileSession session = t.session;
                ShipProbe probe = session == null ? ShipProbe.OFF : session.work();
                rig.helm.profile(probe);
                rig.propulsion.profile(probe);
                rig.damage.profile(probe);
                rig.flight.profile(probe);
                rig.shields.profile(probe);
                rig.sensorSweep.profile(probe, ship -> rig.world.directory().resolve(ship).value().orElse(null));
                t.advance();
                long cpu = bean.getCurrentThreadCpuTime();
                long alloc = allocated(bean, thread);
                long start = System.nanoTime();
                if (session != null) {
                    session.start();
                    session.work().next(1, TickWork.PHYSICS_INGEST);
                }
                rig.step(manager);
                if (session != null) {
                    session.work().unassigned();
                    session.end(System.nanoTime() - start, -1, 0, id -> true, true, LABELS, (id, frame) -> {
                        assertEquals(false, frame.denied());
                        if (t.ask.detailed()) {
                            t.accounted += frame.overview().orElseThrow().ticks();
                        } else {
                            assertEquals(true, frame.overview().isEmpty());
                        }
                        t.bytes += ProfileWire.encode(frame).length;
                        t.sent++;
                    });
                    if ((i + 61) % 20 == 0 && t.ask != null) {
                        assertEquals(true, session.watch(PLAYER, t.ask, true, true));
                    }
                }
                if (i >= 0) {
                    t.wall[i] = System.nanoTime() - start;
                    t.alloc += allocated(bean, thread) - alloc;
                    t.cpu[i] = bean.getCurrentThreadCpuTime() - cpu;
                }
            }
        }
        for (Trial t : modes) {
            t.print();
        }
        System.out.println("TPS_PERF total GC ms " + (gcMillis() - startGc));
    }

    private static long gcMillis() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(b -> b.getCollectionTime()).sum();
    }

    private static long allocated(java.lang.management.ThreadMXBean bean, long thread) {
        return bean instanceof com.sun.management.ThreadMXBean cpu ? cpu.getThreadAllocatedBytes(thread) : 0;
    }

    private static final class Trial {
        private static final int N = 500;
        private final String name;
        private final ProfileSession session;
        private final ProfileRequest ask;
        private final long[] wall = new long[N], cpu = new long[N];
        private long alloc, bytes, sent, logical, base = System.nanoTime();
        private int accounted;

        private long now() {
            return logical + System.nanoTime() - base;
        }

        private void advance() {
            logical = Math.max(logical + 50_000_000L, now());
            base = System.nanoTime();
        }

        Trial(String name) {
            this.name = name;
            session = name.equals("baseline") ? null : new ProfileSession(this::now);
            ask = switch (name) {
                case "summary" -> ProfileRequest.of(ProfileView.SUMMARY);
                case "overview" -> ProfileRequest.of(ProfileView.OVERVIEW);
                case "focus" -> ProfileRequest.focus(FocusKind.SYSTEM, TickWork.HELM.ordinal());
                default -> null;
            };
            if (ask != null) {
                assertEquals(true, session.watch(PLAYER, ask, true, true));
            }
        }

        void print() {
            if (ask != null) {
                assertEquals(true, sent >= 25);
                if (ask.detailed()) {
                    assertEquals(60 + N, accounted + session.work().ticks());
                }
            }
            Arrays.sort(wall);
            Arrays.sort(cpu);
            System.out.printf(Locale.ROOT, "TPS_PERF %s N=%d wall(us)=%s cpu(us)=%s bytes/tick=%d wire=%d/%d%n",
                    name, N, stats(wall), stats(cpu), alloc / N, bytes, sent);
        }

        private static String stats(long[] values) {
            StringBuilder result = new StringBuilder();
            for (int q : new int[] {50, 95, 99, 100}) {
                result.append(values[(q * N + 99) / 100 - 1] / 1000).append(' ');
            }
            return result.toString();
        }
    }
}
