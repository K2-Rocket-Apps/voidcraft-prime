package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.transporter.InteriorDisclosure;
import dev.voidcraft.domain.transporter.PersonnelSensing;
import dev.voidcraft.domain.transporter.ShieldPathEvaluator;
import dev.voidcraft.domain.transporter.TransportAffiliation;
import dev.voidcraft.domain.transporter.TransportSiteCatalog;
import dev.voidcraft.domain.transporter.TransportWindowLedger;
import dev.voidcraft.domain.transporter.TransporterDiscoveryRules;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0155's personnel sensing at levels 3 and 4 (plan sections 10.2 to 10.7), through the real discovery, power,
 * installations, shield path rule and site catalog on two fake ships: A scans B, whose two rooms hold one person each.
 * Nothing is tracked before the scan is held 3 s or in a room A's side does not know; a visit or a held scan discloses a
 * room; tracks are quantized and freeze when lost; jamming, polarization and a raised region break them; a scrambler
 * keeps a pattern lock from becoming stable; and no undisclosed position or name reaches a console view's bytes.
 */
class TransporterPersonnelSensingIntegrationTest {

    private static final BlockCell SUPPLY = new BlockCell(0, 9, 0);
    private static final BlockCell CORE = new BlockCell(2, 9, 0);
    private static final BlockCell BUFFER = new BlockCell(2, 9, 1);
    private static final BlockCell PAD = new BlockCell(4, 9, 2);
    private static final CompartmentId FORE = new CompartmentId(1);
    private static final CompartmentId AFT = new CompartmentId(2);
    /** Our own crew member, who once stood in B's fore room. */
    private static final UUID VISITOR = new UUID(1, 1);
    private static final UUID FORE_PERSON = new UUID(2, 2);
    private static final UUID AFT_PERSON = new UUID(3, 3);
    private static final String HIDDEN_NAME = "SecretAftCrew";

    private FakeShipWorld world;
    private ShipKey shipA;
    private ShipKey shipB;
    private ComponentRegistry registry;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private IncrementalComponentDiscovery discovery;
    private TransporterSystem transporters;
    private PersonnelSensing sensing;
    private InteriorDisclosure disclosure;
    private TransportSiteCatalog sites;
    private final Map<ShipKey, Set<ShieldRegion>> holding = new HashMap<>();
    private final Map<UUID, ModelPoint> aboardB = new LinkedHashMap<>();
    private final Set<BlockCell> polarized = new HashSet<>();
    private final Set<UUID> scramblers = new HashSet<>();
    private final Set<UUID> identifiable = new HashSet<>();
    private ScanTier tier = ScanTier.DEEP;
    private InterferenceBand band = InterferenceBand.NONE;
    private long nextPlan = 7_000L;

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        shipA = world.directory().activeShips().iterator().next().ship();
        shipB = world.addPlateShip(FakeShipWorld.OVERWORLD, new WorldPoint(1040, 70, 2000), 1.0);
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        PowerTypes.registerInto(types);
        TransporterTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        power = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power);
        registry.addListener(power);
        registry.addListener(allocation);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        TransporterDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        transporters = new TransporterSystem(registry, TransporterSystem.PowerPort.ofAllocation(allocation));
        ShieldFieldGeometry base = ShieldFieldGeometry.standard();
        ShieldFieldGeometry field = new ShieldFieldGeometry(new ModelPoint(8, 10, 8), new ModelVector(10, 5, 10),
                base.surfaceEpsilonMetres(), base.maxNormalizedDistance(), base.interiorPolicy(),
                base.outsidePolicy(), base.tieOrder());
        ShieldFieldLookup fields = new ShieldFieldLookup() {
            @Override
            public Optional<Field> fieldOf(ShipKey ship) {
                return Optional.of(new Field(field, holding.getOrDefault(ship, Set.of())));
            }

            @Override
            public Optional<List<ShipHandle>> candidates(dev.voidcraft.model.space.WorldAabb box) {
                return Optional.of(List.copyOf(world.directory().activeShips()));
            }
        };
        TransportAffiliation hostile = (a, b) -> a.equals(b);
        disclosure = new InteriorDisclosure((player, ship) -> player.equals(VISITOR) && ship.equals(shipA), hostile);
        sites = new TransportSiteCatalog(this::topology, world.blocks(), world.directory(), ship -> List.of());
        sensing = new PersonnelSensing(transporters, world.directory(), world.state(),
                Optional.of(new ShieldPathEvaluator(fields, world.state(), new TransportWindowLedger(), hostile)),
                disclosure, this::topology, sites, new Ports());
        for (ShipKey ship : List.of(shipA, shipB)) {
            world.suspend(ship);
            world.reload(ship);
        }
        drainDiscovery();
        commit(shipA, new BlockMutation.SetBlock(SUPPLY, PowerTypes.REACTOR_CORE_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 0), PowerTypes.CONDUIT_BLOCK),
                new BlockMutation.SetBlock(new BlockCell(1, 9, 1), PowerTypes.CONDUIT_BLOCK),
                BlockMutation.SetBlock.oriented(CORE, TransporterTypes.CORE_BLOCK, BlockFacing.WEST),
                BlockMutation.SetBlock.oriented(BUFFER, TransporterTypes.BUFFER_BLOCK, BlockFacing.WEST),
                new BlockMutation.SetBlock(PAD, TransporterTypes.PAD_BLOCK));
        drainDiscovery();
        aboardB.put(FORE_PERSON, new ModelPoint(7.6, 9.0, 3.4));
        aboardB.put(AFT_PERSON, new ModelPoint(4.5, 9.0, 13.5));
        tick();
        tick();
    }

    @Test
    @DisplayName("a scan needs a deep contact; it tracks nobody for 3 s, then only people in rooms its side knows")
    void holdAndDisclosure() {
        tier = ScanTier.BETTER;
        assertEquals(Optional.of(TransportFaultCode.NO_SCAN), scan());
        tier = ScanTier.DEEP;
        assertEquals(Optional.empty(), scan());
        run(PersonnelSensing.TRACK_HOLD_TICKS - 2);
        assertTrue(sensing.tracksOf(shipA, core()).isEmpty(), "nothing before the scan is held 3 s");
        run(20);
        assertTrue(sensing.tracksOf(shipA, core()).isEmpty(), "held, but no room is known yet");
        disclosure.visited(handle(shipB), FORE, VISITOR);
        run(20);
        List<PersonnelSensing.Track> tracks = sensing.tracksOf(shipA, core());
        assertEquals(1, tracks.size(), "the fore room only: " + tracks);
        PersonnelSensing.Track fore = tracks.get(0);
        assertEquals(FORE_PERSON, fore.person());
        assertEquals(new BlockCell(6, 9, 2), fore.cell(), "quantized to the 2-block grid");
        assertFalse(fore.lost());
        assertTrue(fore.name().isEmpty(), "a hostile life sign has no name");
    }

    @Test
    @DisplayName("held 10 s, a scan discloses the rooms near the hull face it looks at, and not the far ones")
    void scanDepth() {
        scan();
        run(PersonnelSensing.LAYOUT_HOLD_TICKS + 2 * PersonnelSensing.LAYOUT_EVERY_TICKS);
        assertTrue(disclosure.causes(shipA, handle(shipB), FORE).contains(InteriorDisclosure.Cause.SCANNED));
        assertFalse(disclosure.disclosed(shipA, handle(shipB), AFT), "12 blocks in, beyond a standard core's 10");
        assertEquals(10, PersonnelSensing.scanDepth(ComponentGrade.STANDARD));
        assertTrue(sensing.tracksOf(shipA, core()).stream().anyMatch(track -> track.person().equals(FORE_PERSON)));
    }

    @Test
    @DisplayName("a track leaving a known room is lost and frozen where it was last measured; it never follows")
    void lostTracksFreeze() {
        disclosure.visited(handle(shipB), FORE, VISITOR);
        scan();
        run(PersonnelSensing.TRACK_HOLD_TICKS + 20);
        BlockCell last = sensing.tracksOf(shipA, core()).get(0).cell();
        aboardB.put(FORE_PERSON, new ModelPoint(12.5, 9.0, 14.5));
        run(30);
        PersonnelSensing.Track track = sensing.tracksOf(shipA, core()).get(0);
        assertTrue(track.lost());
        assertEquals(last, track.cell(), "frozen at its last measurement");
    }

    @Test
    @DisplayName("moderate jamming, a polarized section and a raised region each break a track; a scrambler shows")
    void lossRules() {
        disclosure.visited(handle(shipB), FORE, VISITOR);
        scan();
        run(PersonnelSensing.TRACK_HOLD_TICKS + 20);
        assertFalse(sensing.tracksOf(shipA, core()).get(0).lost());
        band = InterferenceBand.MODERATE;
        run(20);
        assertTrue(sensing.tracksOf(shipA, core()).get(0).lost(), "jammed");
        assertTrue(sensing.scanOf(shipA, core()).orElseThrow().jammed());
        band = InterferenceBand.NONE;
        run(20);
        assertFalse(sensing.tracksOf(shipA, core()).get(0).lost(), "jamming lifted");
        polarized.add(new BlockCell(7, 9, 3));
        run(20);
        assertTrue(sensing.tracksOf(shipA, core()).get(0).lost(), "under a polarized section");
        scramblers.add(FORE_PERSON);
        run(20);
        PersonnelSensing.Track scrambled = sensing.tracksOf(shipA, core()).get(0);
        assertFalse(scrambled.lost(), "a scrambler makes its holder easier to find");
        assertTrue(scrambled.scrambler());
        scramblers.clear();
        polarized.clear();
        holding.put(shipB, EnumSet.allOf(ShieldRegion.class));
        run(20);
        assertTrue(sensing.tracksOf(shipA, core()).get(0).lost(), "a raised region on the path");
        assertTrue(sensing.scanOf(shipA, core()).orElseThrow().shielded());
    }

    @Test
    @DisplayName("a pattern lock is level 4 after 2 s on a current track; a scrambler keeps it below stable")
    void patternLock() {
        disclosure.visited(handle(shipB), FORE, VISITOR);
        scan();
        run(PersonnelSensing.TRACK_HOLD_TICKS + 20);
        int label = sensing.tracksOf(shipA, core()).get(0).label();
        assertEquals(Optional.of(TransportFaultCode.NO_TRACK),
                sensing.patternLock(handle(shipA), core(), label + 7, now()));
        assertEquals(Optional.empty(), sensing.patternLock(handle(shipA), core(), label, now()));
        assertEquals(Optional.of(TransportFaultCode.PATTERN_LOCK_REQUIRED),
                sensing.patternFault(shipA, core(), now()), "not yet held 2 s");
        run(PersonnelSensing.PATTERN_HOLD_TICKS + 1);
        assertEquals(Optional.empty(), sensing.patternFault(shipA, core(), now()),
                "quality " + sensing.patternQuality(shipA, core(), now()));
        scramblers.add(FORE_PERSON);
        run(20);
        assertEquals(Optional.of(TransportFaultCode.SCRAMBLED), sensing.patternFault(shipA, core(), now()));
        assertTrue(sensing.patternQuality(shipA, core(), now()) < 0.6, "0.4 of a lock is below the refusal line");
        scramblers.clear();
        aboardB.put(FORE_PERSON, new ModelPoint(12.5, 9.0, 14.5));
        run(20);
        assertEquals(Optional.of(TransportFaultCode.PATTERN_LOCK_REQUIRED),
                sensing.patternFault(shipA, core(), now()), "a lost track drops the lock");
        assertTrue(sensing.patternOf(shipA, core()).isEmpty());
    }

    @Test
    @DisplayName("a name is shown only where the rules allow it")
    void identity() {
        disclosure.visited(handle(shipB), FORE, VISITOR);
        scan();
        run(PersonnelSensing.TRACK_HOLD_TICKS + 20);
        assertTrue(sensing.tracksOf(shipA, core()).get(0).name().isEmpty());
        identifiable.add(FORE_PERSON);
        assertEquals(Optional.of("ForeCrew"), sensing.tracksOf(shipA, core()).get(0).name());
    }

    @Test
    @DisplayName("anti-wallhack (plan 10.7): no position of someone in an unknown room, and no hidden name, in any view")
    void antiWallhack() {
        disclosure.visited(handle(shipB), FORE, VISITOR);
        scan();
        for (int ticks = 0; ticks < 400; ticks++) {
            tick();
            if (ticks == 200) {
                // The fore person walks into the aft room; the aft person stays hidden throughout.
                aboardB.put(FORE_PERSON, new ModelPoint(12.5, 9.0, 14.5));
            }
            List<PersonnelSensing.Track> tracks = sensing.tracksOf(shipA, core());
            for (PersonnelSensing.Track track : tracks) {
                assertFalse(track.person().equals(AFT_PERSON), "the aft person is never tracked");
                Optional<CompartmentId> room = topology(shipB).orElseThrow().lookup().compartmentAt(
                        new BlockCell(track.cell().x() + 1, track.cell().y(), track.cell().z() + 1));
                assertTrue(room.filter(FORE::equals).isPresent(), "every reported cell is in the known room: "
                        + track.cell());
            }
            byte[] bytes = viewOf(tracks).encode();
            assertFalse(new String(bytes, StandardCharsets.ISO_8859_1).contains(HIDDEN_NAME),
                    "the hidden name never reaches the wire");
            assertTrue(tracks.size() <= 1);
        }
    }

    // ----------------------------------------------------------------------------------------------- helpers

    /** The console's view of the tracks, as TransporterConsoleSource builds it. */
    private TransporterConsoleView viewOf(List<PersonnelSensing.Track> tracks) {
        List<TransporterConsoleView.Track> rows = new java.util.ArrayList<>();
        for (PersonnelSensing.Track track : tracks) {
            rows.add(new TransporterConsoleView.Track(track.label(), track.name().orElse(""),
                    track.cell().x() + 1.0f, track.cell().y(), track.cell().z() + 1.0f, 0, track.lost(),
                    track.scrambler(), -1, false));
        }
        return new TransporterConsoleView(true, 1, ComponentGrade.STANDARD, true, false, Optional.empty(), -1, 0, 0,
                dev.voidcraft.model.power.ThermalAlarmLevel.NOMINAL, 0, -1, 0, -1, -1, List.of(), Optional.empty(), 0,
                0, -1, 0, 0, 0, List.of(), List.of(), -1, new TransporterConsoleView.Scan(shipB.value(), 100, true,
                        false, false), rows, List.of(), TransporterConsoleView.Involuntary.NONE);
    }

    /**
     * B's two rooms. The fake ships are turned a quarter turn about +Y, so A, west of B in the world, looks at B's
     * min-z face: the fore room is by it (z 0 to 5), the aft room 12 blocks in (z 12 to 15).
     */
    private Optional<CompartmentPublishedView> topology(ShipKey ship) {
        if (!ship.equals(shipB)) {
            return Optional.empty();
        }
        return Optional.of(new CompartmentPublishedView(shipB, 1, true, false,
                Map.of(FORE, new CompartmentAggregates(288, 300, false, new BlockCell(8, 9, 2)),
                        AFT, new CompartmentAggregates(192, 200, false, new BlockCell(8, 9, 13))),
                Map.of(), cell -> {
                    if (cell.y() < 9 || cell.y() > 11 || cell.x() < 0 || cell.x() > 15) {
                        return Optional.empty();
                    }
                    if (cell.z() >= 0 && cell.z() <= 5) {
                        return Optional.of(FORE);
                    }
                    if (cell.z() >= 12 && cell.z() <= 15) {
                        return Optional.of(AFT);
                    }
                    return Optional.empty();
                }));
    }

    private Optional<TransportFaultCode> scan() {
        return sensing.scan(handle(shipA), core(), Optional.of(shipB), now());
    }

    private void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            tick();
        }
    }

    private void tick() {
        for (int attempts = 0; attempts < 1_000 && (power.published(shipA).isEmpty() || power.dirty(shipA));
                attempts++) {
            power.pumpTopology();
        }
        transporters.declareDemand(handle(shipA));
        allocation.solve(handle(shipA), world.tick()).orElseThrow();
        transporters.step(shipA);
        sites.tick(now());
        sensing.step(now());
        world.advanceTick();
    }

    private ComponentKey core() {
        return transporters.installationsOf(shipA).get(0).installation().core().key();
    }

    private ShipHandle handle(ShipKey ship) {
        return world.handleOf(ship);
    }

    private long now() {
        return world.tick().tick();
    }

    private void commit(ShipKey ship, BlockMutation... mutations) {
        world.blocks().commit(new BlockMutationPlan(world.handleOf(ship), new PlanId(nextPlan++),
                List.of(mutations))).orElseThrow();
    }

    private void drainDiscovery() {
        int guard = 0;
        while (discovery.hasPendingDiscovery()) {
            discovery.processDiscovery(world.tick(), 64);
            assertTrue(++guard < 10_000, "transporter discovery did not converge");
        }
    }

    private final class Ports implements PersonnelSensing.Ports {
        @Override
        public ScanTier deepest(ShipKey observer, ShipKey target) {
            return observer.equals(shipA) && target.equals(shipB) ? tier : ScanTier.NONE;
        }

        @Override
        public InterferenceBand jamming(ShipKey observer) {
            return band;
        }

        @Override
        public List<PersonnelSensing.Person> aboard(ShipKey ship) {
            if (!ship.equals(shipB)) {
                return List.of();
            }
            return aboardB.entrySet().stream().map(entry -> new PersonnelSensing.Person(entry.getKey(),
                    entry.getValue())).toList();
        }

        @Override
        public boolean polarizedAt(ShipKey ship, BlockCell cell) {
            return ship.equals(shipB) && polarized.contains(cell);
        }

        @Override
        public boolean scrambled(UUID person) {
            return scramblers.contains(person);
        }

        @Override
        public boolean identifiable(ShipKey observer, UUID person) {
            return identifiable.contains(person);
        }

        @Override
        public Optional<String> nameOf(UUID person) {
            return Optional.of(person.equals(AFT_PERSON) ? HIDDEN_NAME : "ForeCrew");
        }
    }
}
