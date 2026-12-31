package dev.voidcraft.replication.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.space.RegistryLimits;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SectorPolicy;
import dev.voidcraft.domain.space.ShipRelocationPort;
import dev.voidcraft.domain.space.SpaceTransitionPipeline;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.TransitionStage;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #37's runtime binding of ADR-0025: the one object the server ticks, which owns the
 * registry, sector residency, interest, sky projection and the transition pipeline, and which a
 * world save round-trips through {@link SpaceContents}.
 */
class SpaceSkyServiceTest {

    private static final ActorKey PILOT = new ActorKey(1);
    private static final ActorKey WATCHER = new ActorKey(2);
    private static final WorldPoint NEAR_SOL = new WorldPoint(200_000, 64, 0);
    private static final WorldPoint FAR = new WorldPoint(6_000_000, 64, 6_000_000);
    private static final WorldPoint OUTSIDE = new WorldPoint(7_500_000, 64, 0);

    private SpaceSkyService service;

    private static TickStamp at(long tick) {
        return new TickStamp(tick);
    }

    @BeforeEach
    void setUp() {
        service = SpaceSkyService.standard();
    }

    @Nested
    @DisplayName("boot")
    class Boot {

        @Test
        @DisplayName("a world with no space file is seeded with Sol: the Sun and an orbiting Earth")
        void freshWorldIsSeeded() {
            SpaceSkyService.BootReport report = service.boot(Optional.empty(), at(0));
            assertTrue(report.seeded());
            SpaceContents contents = service.contents();
            assertEquals(List.of(SolSeed.SYSTEM), contents.systems());
            assertEquals(List.of(SolSeed.SUN, SolSeed.EARTH), contents.bodies());
            assertEquals(List.of(), contents.transitions());
            assertEquals(CelestialKind.STAR, SolSeed.SUN.kind());
            assertEquals(CelestialKind.PLANET, SolSeed.EARTH.kind());
        }

        @Test
        @DisplayName("a saved world is restored as saved, and is not reseeded over")
        void savedWorldIsRestored() {
            CelestialBody mars = CelestialBody.orbiting(new CelestialKey("voidcraft", "sol/mars"),
                    CelestialKind.PLANET, SolSeed.SYSTEM.key(),
                    OrbitElements.flat(SolSeed.SYSTEM.key(), 227_939_200_000L, 45_000L, 0L), 3_389_500L);
            SpaceContents saved = new SpaceContents(
                    List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, mars), List.of());
            SpaceSkyService.BootReport report = service.boot(Optional.of(saved), at(0));
            assertFalse(report.seeded());
            assertTrue(report.load().isClean());
            assertEquals(saved, service.contents());
        }

        @Test
        @DisplayName("a body that will not resolve is quarantined and still written back")
        void quarantinedBodySurvivesTheNextSave() {
            CelestialBody orphan = CelestialBody.orbiting(new CelestialKey("voidcraft", "sol/luna"),
                    CelestialKind.MOON, SolSeed.SYSTEM.key(),
                    OrbitElements.flat(new CelestialKey("voidcraft", "sol/missing"), 384_400_000L, 2_000L, 0L),
                    1_737_000L);
            SpaceContents saved = new SpaceContents(
                    List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN, orphan), List.of());
            SpaceSkyService.BootReport report = service.boot(Optional.of(saved), at(0));
            assertEquals(List.of(orphan.key()), report.load().quarantinedKeys());
            assertTrue(service.contents().bodies().contains(orphan),
                    "the body an operator has to repair must still be in the next save");
        }

        @Test
        @DisplayName("an interrupted transfer in the file is recovered on boot and leaves the save")
        void interruptedTransferRecovers() {
            SectorLayout layout = SectorLayout.standard();
            SectorActivity residency = new SectorActivity(layout, SectorPolicy.standard());
            residency.placeShip(new ShipKey(9), new WorldPoint(1_000, 64, 1_000), at(5));
            SpaceTransitionPipeline before = new SpaceTransitionPipeline(layout, residency,
                    ShipRelocationPort.unsupported(), new BoundedCausalJournal(CausalJournalLimits.patrol()));
            SpaceTransition prepared = before.prepare(new ShipKey(9), new WorldPoint(2_000_000, 64, 0), at(5))
                    .orElseThrow();
            assertEquals(TransitionStage.PREPARED, prepared.stage());
            SpaceContents saved = new SpaceContents(
                    List.of(SolSeed.SYSTEM), List.of(SolSeed.SUN), List.of(prepared));

            SpaceSkyService.BootReport report = service.boot(Optional.of(saved), at(100));
            assertEquals(List.of(prepared.id()), report.recovery().rolledBack());
            assertEquals(List.of(), service.contents().transitions(),
                    "a rolled-back transfer is terminal and is not written back");
        }

        @Test
        @DisplayName("a system the registry refuses at load is still written back")
        void refusedSystemSurvivesTheNextSave() {
            SpaceSkyService small = new SpaceSkyService(SectorLayout.standard(), SectorPolicy.standard(),
                    LodPolicy.standard(), new RegistryLimits(1, 64, 4), SpaceSkyService.REFRESH_INTERVAL_TICKS,
                    SpaceSkyService.INTEREST_RADIUS_SECTORS, ShipRelocationPort.unsupported());
            SystemDescriptor alpha = new SystemDescriptor(new CelestialKey("voidcraft", "alpha"),
                    CelestialPoint.ORIGIN, new SectorIndex(3, 0, 0), 100_000L);
            SpaceContents saved = new SpaceContents(List.of(SolSeed.SYSTEM, alpha), List.of(SolSeed.SUN), List.of());
            SpaceSkyService.BootReport report = small.boot(Optional.of(saved), at(0));
            assertFalse(report.load().isClean());
            assertTrue(report.needsSave());
            assertEquals(List.of(SolSeed.SYSTEM, alpha), small.contents().systems());
        }

        @Test
        @DisplayName("only a seeded, repaired or recovered boot needs a save; a clean load does not")
        void cleanLoadNeedsNoSave() {
            assertTrue(service.boot(Optional.empty(), at(0)).needsSave());
            SpaceSkyService again = SpaceSkyService.standard();
            assertFalse(again.boot(Optional.of(SolSeed.contents()), at(0)).needsSave());
        }

        @Test
        @DisplayName("an interest radius the lattice cannot answer is refused where the service is built")
        void radiusIsValidated() {
            // Past the lattice's neighbourhood cap the projector answers omitted() on every call —
            // a path the once-only omission does not cover, so it would be sent twenty times a second.
            assertThrows(IllegalArgumentException.class, () -> new SpaceSkyService(SectorLayout.standard(),
                    SectorPolicy.standard(), LodPolicy.standard(), RegistryLimits.standard(),
                    SpaceSkyService.REFRESH_INTERVAL_TICKS, SectorLayout.MAX_RADIUS + 1,
                    ShipRelocationPort.unsupported()));
            assertThrows(IllegalArgumentException.class, () -> new SpaceSkyService(SectorLayout.standard(),
                    SectorPolicy.standard(), LodPolicy.standard(), RegistryLimits.standard(),
                    SpaceSkyService.REFRESH_INTERVAL_TICKS, -1, ShipRelocationPort.unsupported()));
        }

        @Test
        @DisplayName("booting twice is refused rather than merged")
        void bootOnce() {
            service.boot(Optional.empty(), at(0));
            assertThrows(IllegalStateException.class, () -> service.boot(Optional.empty(), at(1)));
        }

        @Test
        @DisplayName("nothing is served before boot")
        void notBeforeBoot() {
            assertThrows(IllegalStateException.class, () -> service.observe(PILOT, NEAR_SOL, at(0), Optional.empty()));
        }
    }

    @Nested
    @DisplayName("observers")
    class Observers {

        @BeforeEach
        void boot() {
            service.boot(Optional.empty(), at(0));
        }

        @Test
        @DisplayName("an observer near Sol is sent the Sun and Earth once, then nothing until the refresh")
        void skyIsSentAndCoalesced() {
            SkyProjection sky = service.observe(PILOT, NEAR_SOL, at(0), Optional.empty()).orElseThrow();
            assertTrue(sky.available());
            assertEquals(Set.of(SolSeed.SUN.key(), SolSeed.EARTH.key()),
                    Set.copyOf(sky.bodies().stream().map(body -> body.key()).toList()));
            assertEquals(Optional.empty(), service.observe(PILOT, NEAR_SOL, at(1), Optional.empty()));
            assertTrue(service.observe(PILOT, NEAR_SOL, at(SpaceSkyService.REFRESH_INTERVAL_TICKS), Optional.empty())
                    .isPresent());
        }

        @Test
        @DisplayName("ADR-0194: the sky names the galaxy the observer stands in, as the server's lookup says")
        void skyNamesItsGalaxy() {
            assertEquals(Optional.empty(), service.observe(PILOT, NEAR_SOL, at(0), Optional.empty()).orElseThrow()
                    .galaxy(), "no lookup: no galaxy named");
            dev.voidcraft.model.celestial.CelestialKey far = new dev.voidcraft.model.celestial.CelestialKey(
                    "voidcraft", "andromeda");
            service.useGalaxyAt((where, tick) -> where.x() > 1_000_000 ? Optional.of(far) : Optional.empty());
            assertEquals(Optional.of(far), service.observe(WATCHER, FAR, at(0), Optional.empty()).orElseThrow()
                    .galaxy());
            service.useGalaxyAt((where, tick) -> {
                throw new IllegalStateException("charts not loaded");
            });
            assertEquals(Optional.empty(), service.observe(new ActorKey(3), NEAR_SOL, at(0), Optional.empty())
                    .orElseThrow().galaxy(), "a lookup that fails names none and the sky is still sent");
        }

        @Test
        @DisplayName("an observer six sectors out is placed and told its sky is empty, not omitted")
        void farObserverSeesNothing() {
            SkyProjection sky = service.observe(WATCHER, FAR, at(0), Optional.empty()).orElseThrow();
            assertTrue(sky.available());
            assertEquals(List.of(), sky.bodies());
            assertEquals(new SectorIndex(6, 0, 6), service.sectorOfObserver(WATCHER).orElseThrow());
        }

        @Test
        @DisplayName("leaving the envelope sends one omission, not one a tick, and returning restores the sky")
        void outsideTheEnvelope() {
            service.observe(PILOT, NEAR_SOL, at(0), Optional.empty());
            SkyProjection omitted = service.observe(PILOT, OUTSIDE, at(1), Optional.empty()).orElseThrow();
            assertFalse(omitted.available());
            assertEquals(Optional.empty(), service.sectorOfObserver(PILOT),
                    "an observer outside the envelope holds no sector");
            assertEquals(Optional.empty(), service.observe(PILOT, OUTSIDE, at(2), Optional.empty()));
            assertEquals(Optional.empty(),
                    service.observe(PILOT, OUTSIDE, at(SpaceSkyService.REFRESH_INTERVAL_TICKS * 3), Optional.empty()));
            assertTrue(service.observe(PILOT, NEAR_SOL, at(SpaceSkyService.REFRESH_INTERVAL_TICKS * 3 + 1),
                    Optional.empty())
                    .orElseThrow().available());
        }

        @Test
        @DisplayName("an observer who leaves is forgotten, so a reconnect is sent a full sky at once")
        void reconnect() {
            service.observe(PILOT, NEAR_SOL, at(0), Optional.empty());
            service.leave(PILOT, at(1));
            assertEquals(0, service.observers());
            assertTrue(service.observe(PILOT, NEAR_SOL, at(2), Optional.empty()).orElseThrow().available());
        }

        @Test
        @DisplayName("leaving the dimension is answered with one omission, so the client drops its sky")
        void departureSendsAnOmission() {
            // A review found a player who left voidcraft:space kept the space sky on the client: the
            // server stopped sending and said nothing, and the client resets only on disconnect.
            service.observe(PILOT, NEAR_SOL, at(0), Optional.empty());
            SkyProjection omitted = service.depart(PILOT, at(1)).orElseThrow();
            assertFalse(omitted.available());
            assertEquals(0, service.observers());
            assertEquals(Optional.empty(), service.depart(PILOT, at(2)),
                    "an observer who is not there is not told twice");
            assertTrue(service.observe(PILOT, NEAR_SOL, at(3), Optional.empty()).orElseThrow().available(),
                    "coming back is a full sky");
        }

        @Test
        @DisplayName("crossing a sector boundary is sent within the resend gap, not at the next refresh")
        void sectorCrossing() {
            service.observe(PILOT, new WorldPoint(499_999, 64, 0), at(0), Optional.empty());
            assertTrue(service.observe(PILOT, new WorldPoint(500_001, 64, 0),
                    at(SkyProjector.MIN_RESEND_GAP_TICKS), Optional.empty()).isPresent());
            assertEquals(new SectorIndex(1, 0, 0), service.sectorOfObserver(PILOT).orElseThrow());
        }
    }

    @Nested
    @DisplayName("bandwidth")
    class Bandwidth {

        @Test
        @DisplayName("the standard policy's worst-case sky, refreshed every interval, fits S-Patrol's 8 KiB/s mean")
        void worstCaseFitsTheMeanBudget() {
            // ADR-0003 D5's smallest mean budget is 8 KiB/s per observer for all Voidcraft traffic.
            // A review found the sky alone could exceed it at a 20-tick refresh: 64 bodies at the
            // longest keys is ~9.7 KB a refresh. The interval is what bounds the mean.
            // ADR-0126 added at most MAX_PER_SKY presentations to a sky.
            int worstSky = SkyProjectionCodec.HEADER_BYTES
                    + LodPolicy.standard().maxProjectedBodies() * SkyProjectionCodec.MAX_BODY_BYTES
                    + SkyProjectionCodec.MAX_PRESENTATIONS_BYTES;
            double bytesPerSecond = worstSky * (20.0 / SpaceSkyService.REFRESH_INTERVAL_TICKS);
            assertTrue(bytesPerSecond <= 8 * 1024 * 0.6,
                    "worst-case sky mean is " + bytesPerSecond + " B/s; it must leave room for everything else");
        }
    }

    @Nested
    @DisplayName("ships and sectors")
    class Ships {

        @BeforeEach
        void boot() {
            service.boot(Optional.empty(), at(0));
        }

        @Test
        @DisplayName("tracked hulls hold their sectors active; a hull no longer present is released")
        void retainReleasesMissingHulls() {
            service.trackShip(new ShipKey(1), NEAR_SOL, at(0));
            service.trackShip(new ShipKey(2), FAR, at(0));
            assertEquals(2, service.tick(at(0)).activeSectors());
            service.retainShips(Set.of(new ShipKey(1)), at(1));
            assertEquals(2, service.tick(at(1)).activeSectors(), "the released sector waits out its grace");
            long grace = SectorPolicy.standard().dormancyGraceTicks();
            assertEquals(1, service.tick(at(1 + grace)).activeSectors());
        }

        @Test
        @DisplayName("a hull outside the envelope holds no sector rather than its last one")
        void hullOutsideTheEnvelope() {
            service.trackShip(new ShipKey(1), FAR, at(0));
            service.trackShip(new ShipKey(1), OUTSIDE, at(1));
            long grace = SectorPolicy.standard().dormancyGraceTicks();
            assertEquals(0, service.tick(at(1 + grace)).activeSectors());
        }

        @Test
        @DisplayName("a crowd of settled observers is coalesced: none is re-sent on the next tick")
        void manyFarObservers() {
            List<ActorKey> crowd = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                crowd.add(new ActorKey(100 + i));
            }
            crowd.forEach(observer -> service.observe(observer, FAR, at(0), Optional.empty()));
            assertEquals(100, service.observers());
            // Refreshes are staggered across the interval, so the next tick re-sends only the few
            // whose bucket turns on it, not the crowd.
            long resent = crowd.stream().filter(observer -> service.observe(observer, FAR, at(1),
                    Optional.empty()).isPresent()).count();
            assertTrue(resent <= 10, resent + " of 100 settled observers re-sent on the next tick");
        }
    }
}
