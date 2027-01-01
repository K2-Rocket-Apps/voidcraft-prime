package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.ship.ShieldFieldLookup;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorDiscoveryRules;
import dev.voidcraft.domain.tractor.TractorLineOfFire;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorPowerPort;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The owner's bug of 1 January 2027, on the USS Aeternum's own hull and her own ten strategic tractor emitters at their
 * own cells and facings: at Auto group he designated an Endeavour about 155 m astern and a little to port and pressed
 * Pull, and nothing happened. The group's lead was picked by key order alone, among emitters that could not bear on
 * her, while four of the Aeternum's emitters face aft.
 */
class AeternumTractorLeadTest {

    private static final ObserverId SEAT = new ObserverId(11L);
    /** Enough for a strategic emitter's cold start and charge, with room. */
    private static final int START_TICKS = 400;

    private static Map<BlockCell, BlockTypeId> hull;
    private static List<Map.Entry<BlockCell, dev.voidcraft.model.space.BlockFacing>> emitterSites;

    @BeforeAll
    static void build() {
        var b = AeternumHull.build().hull();
        hull = new LinkedHashMap<>();
        emitterSites = new ArrayList<>();
        // Blueprint order, the order the ship's blocks are committed and discovered in.
        b.ship.blocks().forEach((cell, placement) -> {
            hull.put(cell, placement.type());
            if (TractorDiscoveryRules.isEmitterBlock(placement.type())) {
                emitterSites.add(Map.entry(cell, placement.facing().orElseThrow()));
            }
        });
    }

    /** The Aeternum and an Endeavour-sized hull where the owner's was, wired as the tick wires them. */
    private static final class Rig {
        final FakeShipWorld world = new FakeShipWorld();
        final ComponentRegistry registry;
        final TractorSystem tractors;
        final List<TractorLinkHook.Event> events = new ArrayList<>();
        final ShipKey aeternum;
        final ShipKey endeavour;
        final List<ComponentKey> emitters = new ArrayList<>();
        private final Map<ComponentKey, Integer> reserved = new LinkedHashMap<>();
        private final Map<ComponentKey, Integer> served = new LinkedHashMap<>();

        Rig(ModelPoint endeavourCentre) {
            aeternum = world.addShip(frameAt(new WorldPoint(0, 100, 0)),
                    new MassProperties(2.0e8, new ModelPoint(0.5, 30.5, -1.5)), hull);
            world.setMomentOfInertia(aeternum, new InertiaTensor(1e13, 0, 0, 0, 1e13, 0, 0, 0, 1e13));
            Map<BlockCell, BlockTypeId> box = new LinkedHashMap<>();
            for (int x = 0; x < 14; x++) {
                for (int y = 0; y < 8; y++) {
                    for (int z = 0; z < 40; z++) {
                        box.put(new BlockCell(x, y, z), FakeShipWorld.STONE);
                    }
                }
            }
            endeavour = world.addShip(frameAt(new WorldPoint(endeavourCentre.x() - 7, 100 + endeavourCentre.y() - 4,
                    endeavourCentre.z() - 20)), new MassProperties(2.0e6, new ModelPoint(7, 4, 20)), box);
            world.setMomentOfInertia(endeavour, new InertiaTensor(1e9, 0, 0, 0, 1e9, 0, 0, 0, 1e9));
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            TractorTypes.registerInto(catalog);
            registry = new ComponentRegistry(catalog);
            tractors = new TractorSystem(registry, new TractorPowerPort() {
                @Override
                public boolean reserve(ShipHandle ship, ComponentKey emitter, int watts) {
                    reserved.merge(emitter, watts, Integer::sum);
                    return true;
                }

                @Override
                public int servedWatts(ShipKey ship, ComponentKey emitter) {
                    return served.getOrDefault(emitter, 0);
                }
            });
            tractors.useLineOfFire(new TractorLineOfFire(world.blocks(), world.locator(), world.state(),
                    ShieldFieldLookup.none()));
            tractors.useProtection((from, to, principal) -> Optional.empty());
            tractors.addLinkHook(events::add);
            registry.addListener(tractors);
            world.lifecycle().addLifecycleListener(tractors);
            for (var site : emitterSites) {
                emitters.add(registry.registerGraded(aeternum, TractorTypes.EMITTER, ComponentGrade.STRATEGIC,
                        new ComponentPlacement(site.getKey(), TractorDiscoveryRules.beamAxisOf(site.getValue())),
                        ComponentGrade.STRATEGIC.freshHealth(), ComponentOperatingState.OPERATIONAL,
                        Optional.of(TractorEmitterExtension.initial(TractorTypes.EMITTER)), ComponentCause.FIXTURE,
                        world.tick()).orElseThrow().key());
            }
            WorldPoint aim = new WorldPoint(endeavourCentre.x(), 100 + endeavourCentre.y(), endeavourCentre.z());
            tractors.useDesignations((observer, source, tick) -> TractorDesignations.Resolution.of(endeavour, aim));
            tractors.setAutoLevel(TractorCommandOrigin.SERVER, aeternum, TractorAutoLevel.AUTO_GROUP);
        }

        static ShipFrame frameAt(WorldPoint at) {
            return new ShipFrame(FakeShipWorld.OVERWORLD, ModelPoint.ORIGIN, at, Rotation.IDENTITY, 1.0);
        }

        TractorCommandResult group(TractorMode mode) {
            return tractors.requestGroup(TractorCommandOrigin.SERVER, world.handleOf(aeternum), mode,
                    Optional.of(SEAT), Optional.empty(), world.tick());
        }

        void tick() {
            world.advanceTick();
            var tick = world.tick();
            tractors.declareDemand(tick);
            tractors.bind(world.directory(), world.state());
            served.clear();
            served.putAll(reserved);
            reserved.clear();
            tractors.solve(tick);
            tractors.resolve(world.directory(), tick);
            tractors.commit(tick);
        }

        List<TractorViews.Link> linksOnEndeavour() {
            return tractors.emittersOf(aeternum).stream().flatMap(e -> e.link().stream())
                    .filter(link -> link.target().equals(endeavour)).toList();
        }

        boolean latchesWithin(int ticks) {
            for (int i = 0; i < ticks; i++) {
                tick();
                if (!linksOnEndeavour().isEmpty()) {
                    return true;
                }
            }
            return false;
        }
    }

    @Test
    @DisplayName("the owner's Pull at an Endeavour 155 m astern latches, though the first emitter faces away")
    void pullAtAnEndeavourAsternLatches() {
        // 155 m astern of the middle of her blocks and a little to port (+X: her bow is +Z, her starboard -X).
        Rig rig = new Rig(new ModelPoint(18.0, 30.0, -156.0));
        for (int press = 1; press <= 3; press++) {
            assertTrue(rig.group(TractorMode.PULL).isApplied(), "press " + press);
            if (rig.latchesWithin(START_TICKS)) {
                assertEquals(TractorMode.PULL, rig.linksOnEndeavour().get(0).mode());
                assertEquals(1, press, "the first press must latch; it took " + press);
                return;
            }
        }
        throw new AssertionError("three presses and nothing holds her; refusals: " + rig.events.stream()
                .filter(e -> e.kind() == TractorLinkHook.Kind.REFUSED)
                .map(e -> "T" + (rig.emitters.indexOf(e.emitter()) + 1) + " " + e.code().orElseThrow()).toList());
    }
}
