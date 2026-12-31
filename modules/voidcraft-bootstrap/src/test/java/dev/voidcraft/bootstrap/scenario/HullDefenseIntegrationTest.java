package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.domain.hullfield.ExteriorShell;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.domain.hullfield.HullFieldTypes;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.SectionState;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/**
 * ADR-0148 in process, on production systems and a real spawned USS Strake: her three emitters polarize her hull;
 * a hit is taken by the shield, then the polarized section, then the plating, with an exact ledger; a torpedo-sized
 * breach is sealed by a breach field that absorbs a second hit and collapses under a third, the excess reaching the
 * interior; the plating put back shrinks it away; and the cloak drops her shields, refuses her guns and, when her crew
 * raise shields, decloaks first.
 */
class HullDefenseIntegrationTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000548");
    private static final WorldPoint ASIDE = new WorldPoint(-600.5, FakeScenarioStage.SURFACE_Y + 1, 0.5);
    private static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    private static final java.util.Set<BlockTypeId> SKIN =
            java.util.Set.of(StrakeSkin.PLATING, StrakeSkin.PLATE, StrakeSkin.ARMOUR);

    /** The in-process server with one spawned Strake standing. */
    private static final class Rig {
        final ScenarioHarness harness =
                new ScenarioHarness(dev.voidcraft.application.damage.UnclaimedShips.OPEN);
        final FakeScenarioStage stage = new FakeScenarioStage(harness.world);
        final ShipSpawnService spawns = new ShipSpawnService(harness.systems, stage);
        final List<DamagePlan> plans = new ArrayList<>();
        final List<String> outcomes = new ArrayList<>();
        final ShipKey ship;

        Rig(String kind) {
            harness.spawns = spawns;
            harness.step(null);
            List<String> told = spawns.spawn(kind, FakeShipWorld.OVERWORLD, ASIDE, 0f, Optional.of(PLAYER));
            int number = Integer.parseInt(told.get(0).replaceAll(".* as spawned ship (\\d+):.*", "$1"));
            run(8_000, () -> spawns.built(number));
            assertTrue(spawns.built(number), kind + " was built: " + spawns.spawned());
            ship = spawns.ship(number).orElseThrow().key();
            harness.damage.addOutcomeObserver(outcome -> {
                outcome.plan().ifPresent(plans::add);
                outcomes.add(outcome.plan().isPresent() ? "committed" : "refused " + outcome.fault());
            });
        }

        void run(int ticks, BooleanSupplier until) {
            for (int i = 0; i < ticks && !until.getAsBoolean(); i++) {
                harness.step(null);
            }
        }

        HullFieldSystem fields() {
            return harness.hullFields;
        }

        ShipHandle handle() {
            return harness.world.handleOf(ship);
        }

        HullFieldReport report() {
            return fields().report(ship).orElseThrow();
        }

        ExteriorShell shell() {
            return harness.hullShells.shell(ship).orElseThrow();
        }

        void lowerShields() {
            harness.shieldPower.setEnabled(ShieldCommandOrigin.SERVER, handle(), false);
            harness.step(null);
        }

        /** A ray fired straight into one exterior cell along a section's inward axis. */
        void ray(BlockCell cell, ShieldRegion from, int energy) {
            fire(cell, from, energy, DamageKind.RAY, 0);
        }

        /** A torpedo-sized blast set off at one exterior cell. */
        void blast(BlockCell cell, ShieldRegion from, int energy, int radius) {
            fire(cell, from, energy, DamageKind.SECONDARY_BLAST, radius);
        }

        private void fire(BlockCell cell, ShieldRegion from, int energy, DamageKind kind, int radius) {
            ShipHandle handle = handle();
            ShipFrame frame = harness.world.frameOf(ship);
            ModelVector out = from.outwardAxis();
            ModelPoint local = new ModelPoint(cell.x() + 0.5 + out.x() * 0.49, cell.y() + 0.5 + out.y() * 0.49,
                    cell.z() + 0.5 + out.z() * 0.49);
            WorldPoint impact = frame.toWorld(local);
            WorldPoint origin = frame.toWorld(new ModelPoint(local.x() + out.x() * 30, local.y() + out.y() * 30,
                    local.z() + out.z() * 30));
            WorldVector incoming = frame.toWorld(new ModelVector(-out.x(), -out.y(), -out.z()));
            long version = harness.damageDriver.boundFrameVersion(handle).orElseThrow();
            DamageRequest request = new DamageRequest(handle, version, impact, origin,
                    kind.enumeratesVolume() ? Optional.empty() : Optional.of(incoming), energy, 500, kind,
                    DamageIngress.PRIMARY, radius, kind.enumeratesVolume() ? 0 : 16, "test:issue-548",
                    harness.damageDriver.state().mintRequestSequence(ship),
                    Optional.of(DamageProvenance.automation(ActorKeys.fromUuid(PLAYER), ship)), Optional.empty());
            assertTrue(harness.damageDriver.submit(DamageOrigin.SERVER, request).isAvailable(), "submitted");
            for (int i = 0; i < 6; i++) {
                harness.step(null);
            }
        }

        /** Something runs into a cell of her, as the world reports any change that is not the engine's own. */
        void flood(BlockCell cell, BlockTypeId with) {
            harness.world.authorBlockChange(ship, new BlockMutation.SetBlock(cell, with));
        }

        BlockTypeId at(BlockCell cell) {
            BlockTypeId type = harness.world.placedBlocks(ship).get(cell);
            return type == null ? BlockTypeId.AIR : type;
        }

        /** The outermost exterior cell of a section, on the centre of its face. */
        BlockCell faceCell(ShieldRegion region) {
            ExteriorShell shell = shell();
            ModelVector out = region.outwardAxis();
            return shell.cells().stream()
                    .filter(cell -> shell.sectionOf(cell) == region)
                    .filter(cell -> SKIN.contains(at(cell)))
                    .max(Comparator.comparingDouble((BlockCell cell) -> cell.x() * out.x() + cell.y() * out.y()
                            + cell.z() * out.z())
                            .thenComparingDouble(cell -> -Math.abs(cell.y() - 6) - Math.abs(cell.x())))
                    .orElseThrow();
        }
    }

    private static BreachFieldPhase phaseOf(Rig rig, int id) {
        return rig.report().fields().stream().filter(f -> f.id() == id).map(HullFieldReport.Field::phase).findFirst()
                .orElse(null);
    }

    /** A destroyed cell: open to space, or held shut by a breach field. */
    private static boolean hole(BlockTypeId type) {
        return type.equals(BlockTypeId.AIR) || type.equals(HullFieldTypes.BREACH_FIELD_BLOCK);
    }

    /**
     * 2026-11-03: a blast that takes plating deeper than her skin is sealed at the fewest cells that hold the air in,
     * and the field then patches every other cell it took, not only the outer layer.
     */
    @Test
    void aDeepBreachIsSealedFirstAndThenPatchedWhole() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        rig.lowerShields();
        BlockCell aim = rig.faceCell(ShieldRegion.STARBOARD);
        java.util.Set<BlockCell> skin = new java.util.HashSet<>(rig.shell().cells());
        java.util.Set<BlockCell> built = new java.util.HashSet<>(rig.harness.world.placedBlocks(rig.ship).keySet());
        rig.blast(aim, ShieldRegion.STARBOARD, 20_000, 2);
        List<BlockCell> taken = built.stream().filter(cell -> hole(rig.at(cell))).toList();
        assertTrue(taken.stream().anyMatch(cell -> !skin.contains(cell)),
                "the blast went deeper than her skin: " + taken.size() + " cells");
        rig.run(80, () -> !rig.report().fields().isEmpty() && rig.report().fields().stream()
                .allMatch(f -> f.phase() == BreachFieldPhase.STABLE));
        assertTrue(rig.report().fields().stream().anyMatch(f -> f.phase() == BreachFieldPhase.STABLE),
                "a field holds: " + rig.report().fields() + " warnings " + rig.report().warnings());
        List<BlockCell> open = taken.stream().filter(cell -> rig.at(cell).equals(BlockTypeId.AIR)).toList();
        assertTrue(open.isEmpty(), "every cell the blast took holds a field (" + taken.size() + " taken): " + open
                + " fields " + rig.report().fields() + " warnings " + rig.report().warnings());
    }

    /**
     * ADR-0158: the Captain's systems feed carries the Strake's defenses as her systems hold them, through the same
     * wiring the server composes: polarized, a field holding a breach, then cloaked, and the codec carries it.
     */
    @Test
    void theCaptainsFeedCarriesHerDefenses() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        ScenarioHarness h = rig.harness;
        dev.voidcraft.replication.systems.ShipSystemsSources sources =
                dev.voidcraft.bootstrap.bridge.ShipSystemsWiring.sources(h.registry, h.shields, h.power, h.allocation,
                        h.reactors, h.gas, h.atmosphere, h.world.directory(), h.world.blocks(), h.damageState,
                        ship -> 0, dev.voidcraft.bootstrap.bridge.ShipSystemsWiring.defense(() -> h.hullFields));
        dev.voidcraft.replication.systems.ShipSystemsProjector projector =
                new dev.voidcraft.replication.systems.ShipSystemsProjector();
        java.util.function.Supplier<dev.voidcraft.contract.systems.SystemsHullDefense> feed = () -> projector
                .project(sources, rig.ship, h.tick().tick()).defense().orElseThrow();

        dev.voidcraft.contract.systems.SystemsHullDefense standing = feed.get();
        assertFalse(standing.polarized());
        assertEquals(3, standing.emitters().size(), "her three emitters");
        assertEquals(2, standing.devices().size(), "her two cloaking devices");
        assertTrue(standing.emitters().stream().allMatch(e -> e.reach() > 0), "each with its reach");

        assertTrue(rig.fields().setPolarization(rig.handle(), true, h.tick()).applied());
        rig.run(400, () -> rig.report().sections().values().stream()
                .allMatch(s -> s.state() == SectionState.ACTIVE && s.charge() >= s.capacity()));
        rig.lowerShields();
        rig.blast(rig.faceCell(ShieldRegion.STARBOARD), ShieldRegion.STARBOARD, 20_000, 2);
        rig.run(80, () -> rig.report().fields().stream().anyMatch(f -> f.phase() == BreachFieldPhase.STABLE));
        dev.voidcraft.contract.systems.SystemsHullDefense fighting = feed.get();
        assertTrue(fighting.polarized());
        assertEquals(rig.report().powerLevel(), fighting.powerLevel());
        assertTrue(fighting.fields().stream().anyMatch(f -> f.phase() == BreachFieldPhase.STABLE
                && f.bounds().isPresent() && f.cells() > 0), "the field holding her breach, with its box: "
                + fighting.fields());
        assertTrue(fighting.lowestCharge().orElseThrow() < 1_000, "the blast drained a section");

        assertTrue(rig.fields().setStealth(rig.handle(), StealthMode.CLOAK, h.tick()).applied());
        rig.run(200, () -> rig.report().stealth().phase() == StealthPhase.ACTIVE);
        dev.voidcraft.contract.systems.SystemsHullDefense cloaked = feed.get();
        assertEquals(StealthMode.CLOAK, cloaked.stealth().mode());
        assertEquals(StealthPhase.ACTIVE, cloaked.stealth().phase());
        assertTrue(cloaked.stealth().weaponsLocked());
        assertTrue(cloaked.stealth().concealmentPermille() > 0);

        dev.voidcraft.contract.systems.ShipSystemsProjection whole =
                projector.project(sources, rig.ship, h.tick().tick());
        dev.voidcraft.contract.systems.ShipSystemsCodec codec = new dev.voidcraft.contract.systems.ShipSystemsCodec();
        byte[] encoded = codec.encode(whole);
        assertEquals(whole, codec.decode(encoded));
        assertTrue(encoded.length < 8 * 1024, "the Strake's whole feed is " + encoded.length + " bytes");
    }

    @Test
    void theStrakeIsPolarizedAndAHitIsTakenByShieldThenPolarizationThenPlating() {
        Rig rig = new Rig("strake");
        assertEquals(3, rig.report().emitters().size(), "her three emitters: " + rig.report().emitters());
        assertEquals(2, rig.report().devices().size(), "her two cloaking devices");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        assertTrue(rig.fields().setPolarization(rig.handle(), true, rig.harness.tick()).applied());
        rig.run(1_200, () -> rig.report().sections().values().stream()
                .allMatch(section -> section.state() == SectionState.ACTIVE
                        && section.charge() >= section.capacity() - 1));
        HullFieldReport charged = rig.report();
        for (ShieldRegion region : ShieldRegion.values()) {
            HullFieldReport.Section section = charged.sections().get(region);
            assertEquals(SectionState.ACTIVE, section.state(),
                    region + " " + section + " warnings " + charged.warnings());
            assertTrue(section.capacity() > 0, region + " has capacity");
            assertEquals(section.exteriorCells(), section.coveredCells(),
                    region + ": every exterior cell is covered: " + section);
        }

        // Shields down: the polarized PORT section takes the hit; the plating is untouched.
        rig.lowerShields();
        BlockCell port = rig.faceCell(ShieldRegion.PORT);
        BlockTypeId plate = rig.at(port);
        int before = rig.report().sections().get(ShieldRegion.PORT).charge();
        rig.plans.clear();
        rig.ray(port, ShieldRegion.PORT, 300);
        DamagePlan plan = rig.plans.get(rig.plans.size() - 1);
        assertEquals(0, plan.energy().shieldAbsorbed(), "shields were down");
        assertEquals(300, plan.energy().fieldAbsorbed(), "polarization took it all: " + plan.energy());
        assertEquals(0, plan.energy().residual());
        assertEquals(plate, rig.at(port), "the plate is still there");
        assertTrue(rig.report().sections().get(ShieldRegion.PORT).charge() <= before - 300 + 6,
                "the section paid for it: " + before + " -> " + rig.report().sections().get(ShieldRegion.PORT));

        // A hit larger than what the section holds: polarization takes the rest of its charge, the plate the excess.
        int left = rig.report().sections().get(ShieldRegion.PORT).charge();
        rig.ray(port, ShieldRegion.PORT, left + 4_000);
        DamagePlan big = rig.plans.get(rig.plans.size() - 1);
        assertTrue(Math.abs(big.energy().fieldAbsorbed() - left) <= 6, "the section gave what it had: " + big.energy());
        assertTrue(big.energy().residual() > 0, "the rest reached the hull");
        assertTrue(hole(rig.at(port)), "and destroyed the plate (its hole is open or sealed): " + rig.at(port));
        assertEquals(SectionState.DEPLETED, rig.report().sections().get(ShieldRegion.PORT).state());
    }

    /**
     * ADR-0108 Amendment 2 (the owner's rule, 2026-12-31): a torpedo that collapses her port face goes off on its
     * bubble, and what is left is carried to the hull cell its path meets, where her polarized section takes its
     * share. Polarization answers only a hit at her plating; at the skin, metres off, it would take nothing.
     */
    @Test
    void aTorpedoThatCollapsesHerFaceIsTakenByHerPolarizationAtTheHull() {
        Rig rig = new Rig("strake");
        assertTrue(rig.harness.shieldPower.setEnabled(ShieldCommandOrigin.SERVER, rig.handle(), true).isAvailable());
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        assertTrue(rig.fields().setPolarization(rig.handle(), true, rig.harness.tick()).applied());
        rig.run(1_200, () -> rig.report().sections().values().stream()
                .allMatch(section -> section.state() == SectionState.ACTIVE
                        && section.charge() >= section.capacity() - 1));
        rig.run(400, () -> rig.harness.shields.snapshot(rig.ship).orElseThrow().regionList().stream()
                .allMatch(region -> region.enabled() && region.charge() >= region.capacity() - 1));
        BlockCell port = rig.faceCell(ShieldRegion.PORT);
        BlockTypeId plate = rig.at(port);
        double face = rig.harness.shields.snapshot(rig.ship).orElseThrow().region(ShieldRegion.PORT).charge();
        int section = rig.report().sections().get(ShieldRegion.PORT).charge();
        assertTrue(face > 0 && section > 100, "her port face holds " + face + " and her section " + section);

        // Straight in along the port axis onto the face cell: the round strikes half a metre inside the skin.
        ShipFrame frame = rig.harness.world.frameOf(rig.ship);
        ModelVector out = ShieldRegion.PORT.outwardAxis();
        ModelPoint hull = new ModelPoint(port.x() + 0.5, port.y() + 0.5, port.z() + 0.5);
        var bubble = dev.voidcraft.model.shield.ShieldBubbleShape.around(
                rig.harness.shields.snapshot(rig.ship).orElseThrow().geometry());
        double[] span = bubble.segmentSpan(hull, new ModelPoint(hull.x() + out.x() * 1_000,
                hull.y() + out.y() * 1_000, hull.z() + out.z() * 1_000)).orElseThrow();
        double skin = 1_000 * span[1];
        // Her polarization reaches IMPACT_REACH_BLOCKS from where a blast lands: a strike that close to her plating
        // would be taken by it at the skin, and the test could not tell the carry from no carry.
        int reach = HullFieldSystem.IMPACT_REACH_BLOCKS;
        assertTrue(skin - 0.5 > reach + 1, "her bubble stands " + skin + " m off her plating there, beyond the "
                + reach + " cells her polarization reaches from a strike at the skin");
        WorldPoint strike = frame.toWorld(new ModelPoint(hull.x() + out.x() * (skin - 0.5),
                hull.y() + out.y() * (skin - 0.5), hull.z() + out.z() * (skin - 0.5)));
        WorldPoint origin = frame.toWorld(new ModelPoint(hull.x() + out.x() * (skin + 3.0),
                hull.y() + out.y() * (skin + 3.0), hull.z() + out.z() * (skin + 3.0)));
        int energy = (int) Math.ceil(face) + section / 2;
        long version = rig.harness.damageDriver.boundFrameVersion(rig.handle()).orElseThrow();
        DamageRequest torpedo = new DamageRequest(rig.handle(), version, strike, origin, Optional.empty(), energy,
                dev.voidcraft.model.shield.ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ, DamageKind.BLAST,
                DamageIngress.PRIMARY, 4, 0, "test:torpedoleft",
                rig.harness.damageDriver.state().mintRequestSequence(rig.ship),
                Optional.of(DamageProvenance.automation(ActorKeys.fromUuid(PLAYER), rig.ship)))
                .withCarryCentre(frame.toWorld(hull));
        rig.plans.clear();
        assertTrue(rig.harness.damageDriver.submit(DamageOrigin.SERVER, torpedo).isAvailable(), "submitted");
        for (int i = 0; i < 6; i++) {
            rig.harness.step(null);
        }

        assertEquals(1, rig.plans.size(), "one round, one hit: " + rig.plans);
        var spent = rig.plans.get(0).energy();
        assertTrue(rig.harness.shields.snapshot(rig.ship).orElseThrow().region(ShieldRegion.PORT).collapsed(),
                "the round broke her port face: " + spent);
        assertTrue(spent.residual() + spent.fieldAbsorbed() > 0, "with energy left over: " + spent);
        assertTrue(spent.fieldAbsorbed() > 0, "her polarized section took its share at the hull: " + spent);
        assertEquals(spent.incoming(), spent.shieldAbsorbed() + spent.fieldAbsorbed() + spent.residual(),
                "and not a unit was lost or made: " + spent);
        assertEquals(plate, rig.at(port), "it took all that was left, so the plate is still there");
    }

    @Test
    void aHitLargerThanHerShieldAndHerPlatingIsPaidForInThatOrderToTheUnit() {
        Rig rig = new Rig("strake");
        assertTrue(rig.harness.shieldPower.setEnabled(ShieldCommandOrigin.SERVER, rig.handle(), true).isAvailable());
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        assertTrue(rig.fields().setPolarization(rig.handle(), true, rig.harness.tick()).applied());
        rig.run(1_200, () -> rig.report().sections().values().stream()
                .allMatch(section -> section.state() == SectionState.ACTIVE
                        && section.charge() >= section.capacity() - 1));
        rig.run(200, () -> rig.harness.shields.snapshot(rig.ship).orElseThrow().regionList().stream()
                .allMatch(region -> region.enabled()));
        BlockCell port = rig.faceCell(ShieldRegion.PORT);
        int section = rig.report().sections().get(ShieldRegion.PORT).charge();

        // A small hit with shields up: the shield takes all of it and the polarized plating none.
        rig.ray(port, ShieldRegion.PORT, 50);
        DamagePlan small = rig.plans.get(rig.plans.size() - 1);
        assertEquals(50, small.energy().shieldAbsorbed(), "the shield took it: " + small.energy());
        assertEquals(0, small.energy().fieldAbsorbed());
        assertTrue(rig.report().sections().get(ShieldRegion.PORT).charge() >= section - 1, "polarization untouched");

        // A hit larger than the shield face and the section together: each pays in turn, and the ledger balances.
        rig.ray(port, ShieldRegion.PORT, 60_000);
        DamagePlan big = rig.plans.get(rig.plans.size() - 1);
        var energy = big.energy();
        assertTrue(energy.shieldAbsorbed() > 0, "the shield paid first: " + energy);
        assertTrue(energy.fieldAbsorbed() > 0, "then the polarized section: " + energy);
        assertTrue(energy.residual() > 0, "then the plating: " + energy);
        assertEquals(energy.incoming(), energy.shieldAbsorbed() + energy.bypassed() + energy.fieldAbsorbed()
                + energy.residual(), "and not a unit was lost or made: " + energy);
        assertTrue(Math.abs(energy.fieldAbsorbed() - section) <= 6, "the section gave all it had: " + energy
                + " of " + section);
    }

    @Test
    void aBreachIsSealedHoldsOnceCollapsesUnderTheNextAndShrinksAwayAsItIsRepaired() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        rig.lowerShields();
        BlockCell aim = rig.faceCell(ShieldRegion.STARBOARD);
        List<BlockCell> skin = new ArrayList<>(rig.shell().cells());
        java.util.Set<BlockCell> built = new java.util.HashSet<>(rig.harness.world.placedBlocks(rig.ship).keySet());
        rig.blast(aim, ShieldRegion.STARBOARD, 6_000, 1);
        List<BlockCell> holed = skin.stream().filter(cell -> hole(rig.at(cell))).toList();
        assertFalse(holed.isEmpty(), "the blast holed her skin: " + rig.outcomes);
        rig.run(60, () -> rig.report().fields().stream().anyMatch(f -> f.phase() == BreachFieldPhase.STABLE));
        HullFieldReport.Field field = rig.report().fields().stream()
                .filter(f -> f.phase() == BreachFieldPhase.STABLE).findFirst()
                .orElseThrow(() -> new AssertionError("no stable field: " + rig.report().fields()
                        + " warnings " + rig.report().warnings()));
        assertTrue(holed.stream().allMatch(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK)),
                "every holed skin cell holds a field block");
        long fieldBlocks = rig.harness.world.placedBlocks(rig.ship).values().stream()
                .filter(HullFieldTypes.BREACH_FIELD_BLOCK::equals).count();
        int standing = rig.report().fields().stream().filter(f -> f.phase().hasBlocks())
                .mapToInt(HullFieldReport.Field::cells).sum();
        assertEquals(standing, fieldBlocks, "every cell the fields hold is a field block, and no more");
        assertTrue(standing >= holed.size(), "the seal and the rest of the hole: " + rig.report().fields());
        List<BlockCell> taken = built.stream().filter(cell -> hole(rig.at(cell))).toList();
        assertTrue(taken.stream().allMatch(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK)),
                "every cell the blast took holds a field: " + taken.stream()
                        .filter(cell -> rig.at(cell).equals(BlockTypeId.AIR)).toList());
        rig.run(100, () -> rig.harness.atmosphere.breachCells(rig.ship).stream().anyMatch(holed::contains));
        assertTrue(rig.harness.atmosphere.breachCells(rig.ship).stream().anyMatch(holed::contains),
                "the sealed hole stays a breach on record: " + rig.harness.atmosphere.breachCells(rig.ship));

        // A second hit: the field takes it, and nothing behind it is touched.
        BlockCell fieldCell = holed.stream()
                .filter(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK)).findFirst().orElseThrow();
        int blocksBefore = rig.harness.world.placedBlocks(rig.ship).size();
        rig.plans.clear();
        rig.ray(fieldCell, ShieldRegion.STARBOARD, 300);
        DamagePlan held = rig.plans.get(rig.plans.size() - 1);
        assertEquals(300, held.energy().fieldAbsorbed(), "the field absorbed the second hit: " + held.energy());
        assertEquals(blocksBefore, rig.harness.world.placedBlocks(rig.ship).size(), "nothing behind it broke");

        // A third, larger than what it has left: it collapses, and the excess goes on into her.
        int integrity = rig.report().fields().stream().filter(f -> f.id() == field.id()).findFirst().orElseThrow()
                .integrity();
        rig.ray(fieldCell, ShieldRegion.STARBOARD, integrity + 3_000);
        DamagePlan broke = rig.plans.get(rig.plans.size() - 1);
        assertEquals(integrity, broke.energy().fieldAbsorbed(), "it gave what it had: " + broke.energy());
        assertTrue(broke.energy().residual() > 0, "and the rest went on");
        rig.run(10, () -> false);
        assertEquals(BreachFieldPhase.COLLAPSED, rig.report().fields().stream().filter(f -> f.id() == field.id())
                .findFirst().orElseThrow().phase());
        assertTrue(holed.stream().noneMatch(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK)),
                "a collapsed field leaves no block");
        assertTrue(rig.harness.world.placedBlocks(rig.ship).size() < blocksBefore, "the excess broke what lay behind");

        // It recovers after its delay, over the same cells.
        rig.run(400, () -> phaseOf(rig, field.id()) == BreachFieldPhase.STABLE);
        assertEquals(BreachFieldPhase.STABLE, phaseOf(rig, field.id()),
                "the field re-formed: " + rig.report().fields());
        assertTrue(holed.stream().allMatch(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK)),
                "over the whole first hole");

        // The excess holed more of her skin behind the first hole (her belt is two plates deep there), and those
        // holes were sealed too. The ledger and the world agree cell for cell; then every cell put back is given up.
        List<BlockCell> sealed = rig.harness.world.placedBlocks(rig.ship).entrySet().stream()
                .filter(entry -> entry.getValue().equals(HullFieldTypes.BREACH_FIELD_BLOCK))
                .map(java.util.Map.Entry::getKey).toList();
        int ledger = rig.report().fields().stream().filter(f -> f.phase().hasBlocks())
                .mapToInt(HullFieldReport.Field::cells).sum();
        assertEquals(ledger, sealed.size(), "every cell the ledger holds is a field block, and no more: "
                + rig.report().fields() + " " + sealed);
        for (BlockCell cell : sealed) {
            rig.harness.world.authorBlockChange(rig.ship, new BlockMutation.SetBlock(cell, PLATING));
            rig.harness.step(null);
        }
        rig.run(20, () -> false);
        assertTrue(rig.report().fields().stream().noneMatch(f -> f.phase().hasBlocks()),
                "every cell repaired, no field left: " + rig.report().fields());
        assertTrue(rig.harness.world.placedBlocks(rig.ship).values().stream()
                .noneMatch(HullFieldTypes.BREACH_FIELD_BLOCK::equals), "and no field block anywhere");
    }

    @Test
    void theCloakDropsHerShieldsRefusesHerGunsAndRaisingShieldsDecloaksFirst() {
        Rig rig = new Rig("strake");
        assertTrue(rig.harness.shieldPower.setEnabled(ShieldCommandOrigin.SERVER, rig.handle(), true).isAvailable());
        rig.run(5, () -> false);
        assertTrue(rig.fields().setStealth(rig.handle(), StealthMode.CLOAK, rig.harness.tick()).applied());
        rig.run(200, () -> rig.report().stealth().phase() == StealthPhase.ACTIVE);
        assertEquals(StealthPhase.ACTIVE, rig.report().stealth().phase(), rig.report().stealth().toString());
        assertTrue(rig.harness.shields.snapshot(rig.ship).orElseThrow().regionList().stream()
                .noneMatch(region -> region.enabled()), "her shields are down");
        assertTrue(rig.fields().refusal(rig.ship).isPresent(), "her guns are refused");
        assertTrue(rig.report().stealth().concealmentPermille() > 800, "she is hard to see");
        assertFalse(rig.fields().setStealth(rig.handle(), StealthMode.CAMOUFLAGE, rig.harness.tick()).applied(),
                "camouflage and the cloak are exclusive");

        assertTrue(rig.fields().deferRaise(rig.ship), "raising shields is taken over by a decloak");
        assertEquals(StealthPhase.DISENGAGING, rig.report().stealth().phase());
        rig.run(400, () -> rig.report().stealth().phase() == StealthPhase.OFF);
        assertEquals(StealthPhase.OFF, rig.report().stealth().phase());
        assertTrue(rig.fields().refusal(rig.ship).isEmpty(), "her guns are back");
        rig.run(5, () -> false);
        assertTrue(rig.harness.shields.snapshot(rig.ship).orElseThrow().regionList().stream()
                .anyMatch(region -> region.enabled()), "and her shields came back up after the recovery");
    }

    /**
     * Issue #43, the owner's ruling: a ship in warp may not raise her cloak. The rule the composition root installs
     * refuses the cloak by name and leaves camouflage alone.
     */
    @Test
    void aShipInWarpIsRefusedHerCloakByName() {
        Rig rig = new Rig("strake");
        rig.fields().refuseStealthWhere((ship, mode) -> mode == StealthMode.CLOAK
                ? java.util.Optional.of(dev.voidcraft.model.hullfield.HullFieldFaultCode.IN_WARP)
                : java.util.Optional.empty());
        rig.run(5, () -> false);
        var cloak = rig.fields().setStealth(rig.handle(), StealthMode.CLOAK, rig.harness.tick());
        assertFalse(cloak.applied(), "the cloak is refused in warp");
        assertEquals(java.util.Optional.of(dev.voidcraft.model.hullfield.HullFieldFaultCode.IN_WARP), cloak.fault());
        assertEquals(StealthPhase.OFF, rig.report().stealth().phase(), "and no field is raised");
        assertTrue(rig.fields().setStealth(rig.handle(), StealthMode.CAMOUFLAGE, rig.harness.tick()).applied(),
                "camouflage is not covered by the ruling");
    }

    /**
     * ADR-0148 D6 on the real Strake: an unpolarized hull resists no tractor; polarized and fully charged her STANDARD
     * emitters take off their class's share of a beam and never all of it; resisting a beam drains the struck section,
     * so the share falls with it; and the camouflage's half charge halves it.
     */
    @Test
    void herPolarizedHullResistsATractorButNeverEntirelyAndPaysForIt() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        BlockCell port = rig.faceCell(ShieldRegion.PORT);
        assertEquals(0.0, rig.fields().resistance(rig.ship, port), "an unpolarized hull resists nothing");

        assertTrue(rig.fields().setPolarization(rig.handle(), true, rig.harness.tick()).applied());
        rig.run(1_200, () -> rig.report().sections().values().stream()
                .allMatch(section -> section.state() == SectionState.ACTIVE
                        && section.charge() >= section.capacity() - 1));
        double full = rig.fields().resistance(rig.ship, port);
        double expected = dev.voidcraft.model.hullfield.TractorResistanceMath.resistance(
                dev.voidcraft.model.hullfield.HullFieldTuning.STANDARD, 1.0, rig.report().powerLevel());
        assertEquals(expected, full, 0.01, "a full STANDARD section resists its class's share");
        assertTrue(full > 0.2 && full < 1.0, "reduced, never immune: " + full);

        // Ten seconds of a 40 MN beam held on her port side: the section pays for every newton it took off.
        int before = rig.report().sections().get(ShieldRegion.PORT).charge();
        for (int tick = 0; tick < 200; tick++) {
            double share = rig.fields().resistance(rig.ship, port);
            rig.fields().resisted(rig.ship, port, 40.0e6 * share);
        }
        int after = rig.report().sections().get(ShieldRegion.PORT).charge();
        assertTrue(after < before, "resisting drained the section: " + before + " -> " + after);
        double drained = rig.fields().resistance(rig.ship, port);
        assertTrue(drained < full, "a drained section resists less: " + full + " -> " + drained);
        rig.harness.step(null);
        assertTrue(rig.report().emitters().stream().anyMatch(emitter -> emitter.heat() > 0),
                "and her emitters heated: " + rig.report().emitters());
    }


    /**
     * Review finding (ADR-0148, Issue #548): a field restored from disk carried no arrival cell, and the first
     * presentation built after its emitter took it on threw, which stopped replication for every ship and player. A
     * second hull field system over the same world stands in for the restarted server: it is handed the stored state,
     * takes one tick, and must present the field (with an arrival among its cells).
     */
    @Test
    void aBreachFieldRestoredFromDiskIsPresentedOnItsFirstTick() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        rig.lowerShields();
        BlockCell port = rig.faceCell(ShieldRegion.PORT);
        rig.ray(port, ShieldRegion.PORT, 4_000);
        rig.run(200, () -> rig.report().fields().stream().anyMatch(f -> f.phase() == BreachFieldPhase.STABLE));
        // Cloaked too, so the stealth field's restore is decided with it.
        assertTrue(rig.fields().setStealth(rig.handle(), StealthMode.CLOAK, rig.harness.tick()).applied());
        rig.run(400, () -> rig.report().stealth().phase() == StealthPhase.ACTIVE);
        assertEquals(StealthPhase.ACTIVE, rig.report().stealth().phase(), "cloaked: " + rig.report().stealth());
        dev.voidcraft.model.hullfield.HullFieldSnapshot stored = rig.fields().snapshot(rig.ship).orElseThrow();
        assertFalse(stored.fields().isEmpty(), "a sealed hole to store: " + rig.report().fields());

        ScenarioHarness h = rig.harness;
        HullFieldSystem restarted = dev.voidcraft.bootstrap.defense.HullFieldWiring.compose(h.world.directory(),
                h.world.blocks(), h.registry, h.hullShells, h.allocation, h.helm, h.shields, h.shieldPower,
                h.propulsion, h.atmosphere);
        restarted.install(stored);
        dev.voidcraft.model.time.TickStamp tick = h.tick();
        restarted.declareDemand(rig.handle(), tick);
        restarted.step(rig.handle(), tick);
        dev.voidcraft.model.hullfield.HullFieldPresentation shown =
                restarted.presentation(rig.ship).orElseThrow();
        assertFalse(shown.fields().isEmpty(), "the restored field is presented");
        assertEquals(StealthMode.CLOAK, shown.stealthMode(), "and she is still cloaked");
        assertEquals(StealthPhase.ACTIVE, shown.stealthPhase(), "her cloak still up");
        assertTrue(shown.hidesHull(), "and hidden from outsiders");
        for (var field : shown.fields()) {
            assertTrue(field.arrival() != null, "an arrival cell: " + field);
        }
        restarted.commit(tick);
        assertTrue(restarted.presentation(rig.ship).isPresent(), "and presented again after its commit");
    }


    /**
     * Review finding: a blast in one of her rooms was taken by the exterior polarization of the wall beside it. Like
     * TNT inside a shield's bubble, it now passes her exterior layers by.
     */
    @Test
    void aBlastInsideOneOfHerRoomsIsNotTakenByHerPolarization() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        assertTrue(rig.fields().setPolarization(rig.handle(), true, rig.harness.tick()).applied());
        rig.run(1_200, () -> rig.report().sections().values().stream()
                .allMatch(section -> section.state() == SectionState.ACTIVE
                        && section.charge() >= section.capacity() - 1));
        rig.lowerShields();
        ExteriorShell shell = rig.shell();
        BlockCell room = null;
        ShieldRegion side = null;
        for (BlockCell cell : shell.cells()) {
            ShieldRegion region = shell.sectionOf(cell);
            if (region != ShieldRegion.PORT && region != ShieldRegion.STARBOARD) {
                continue;
            }
            ModelVector out = region.outwardAxis();
            for (int step = 1; step <= 3 && room == null; step++) {
                BlockCell inward = cell.offset((int) Math.round(-out.x() * step), (int) Math.round(-out.y() * step),
                        (int) Math.round(-out.z() * step));
                if (shell.isInterior(inward)) {
                    room = inward;
                    side = region;
                }
            }
            if (room != null) {
                break;
            }
        }
        assertTrue(room != null, "a room just inside her side");
        int before = rig.report().sections().get(side).charge();
        rig.plans.clear();
        rig.blast(room, side, 400, 1);
        DamagePlan plan = rig.plans.get(rig.plans.size() - 1);
        assertEquals(0, plan.energy().fieldAbsorbed(), "her exterior layers took none of it: " + plan.energy());
        assertTrue(rig.report().sections().get(side).charge() >= before - 1,
                "the section was not drained: " + before + " -> " + rig.report().sections().get(side));
    }

    /**
     * Review finding: a hole no field could take when it opened was never sealed. Here her shell is forgotten just
     * before the blast, so the hole opens before her next scan; it is sealed once the scan is back.
     */
    @Test
    void aHoleThatCouldNotBeSealedWhenItOpenedIsSealedOnceAFieldCanTakeIt() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        rig.lowerShields();
        BlockCell aim = rig.faceCell(ShieldRegion.STARBOARD);
        List<BlockCell> skin = new ArrayList<>(rig.shell().cells());
        rig.harness.hullShells.forget(rig.ship);
        rig.blast(aim, ShieldRegion.STARBOARD, 6_000, 1);
        List<BlockCell> holed = skin.stream().filter(cell -> hole(rig.at(cell))).toList();
        assertFalse(holed.isEmpty(), "the blast holed her skin: " + rig.outcomes);
        assertTrue(holed.stream().allMatch(cell -> rig.at(cell).equals(BlockTypeId.AIR)),
                "with no shell to judge it by, no field took it yet");
        rig.run(600, () -> holed.stream().allMatch(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK)));
        assertTrue(holed.stream().allMatch(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK)),
                "sealed once her shell was back: " + rig.report().fields() + " warnings " + rig.report().warnings());

        // An operator's fields clear takes every field down for good: nothing re-forms, nothing waiting is sealed.
        rig.fields().clearFields(rig.ship, rig.harness.tick());
        rig.run(200, () -> false);
        assertTrue(rig.report().fields().stream().noneMatch(f -> f.phase().hasBlocks()),
                "no field stands after a clear: " + rig.report().fields());
        assertTrue(rig.harness.world.placedBlocks(rig.ship).values().stream()
                .noneMatch(HullFieldTypes.BREACH_FIELD_BLOCK::equals), "and no field block anywhere");
    }

    /**
     * Water, lava or a fire that gets into a hole does not close it, so it does not keep a field out of it: a hole that
     * flooded before any field could take it, a field cell that water got into, and one that flooded while she was
     * unloaded are all sealed as an empty hole is.
     */
    @Test
    void aFloodedHoleIsSealedLikeAnEmptyOne() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        rig.lowerShields();
        BlockCell aim = rig.faceCell(ShieldRegion.STARBOARD);
        List<BlockCell> skin = new ArrayList<>(rig.shell().cells());
        // As in the test above: with no shell yet, the hole waits, and the water is in it before any field is.
        rig.harness.hullShells.forget(rig.ship);
        rig.blast(aim, ShieldRegion.STARBOARD, 6_000, 1);
        List<BlockCell> holed = skin.stream().filter(cell -> rig.at(cell).equals(BlockTypeId.AIR)).toList();
        assertFalse(holed.isEmpty(), "the blast holed her skin: " + rig.outcomes);
        for (int i = 0; i < holed.size(); i++) {
            rig.flood(holed.get(i), RUNS_IN.get(i % RUNS_IN.size()));
            // And she lies in it: it stands against the hole outside her as well.
            BlockCell beyond = holed.get(i).offset((int) Math.round(ShieldRegion.STARBOARD.outwardAxis().x()), 0, 0);
            if (!skin.contains(beyond) && rig.at(beyond).equals(BlockTypeId.AIR)) {
                rig.flood(beyond, WATER);
            }
        }
        rig.run(600, () -> sealed(rig, holed));
        assertTrue(sealed(rig, holed), "the flooded hole was sealed: " + standing(rig, holed) + " fields "
                + rig.report().fields() + " warnings " + rig.report().warnings());

        // Water gets into a standing field's cells: the field puts them back.
        for (int i = 0; i < holed.size(); i++) {
            rig.flood(holed.get(i), RUNS_IN.get(i % RUNS_IN.size()));
        }
        rig.run(40, () -> sealed(rig, holed));
        assertTrue(sealed(rig, holed), "the field took its cells back: " + standing(rig, holed));

        // It gets in while she is unloaded: the field system that restores her ledger still holds the cell.
        dev.voidcraft.model.hullfield.HullFieldSnapshot stored = rig.fields().snapshot(rig.ship).orElseThrow();
        ScenarioHarness h = rig.harness;
        List<BlockMutation> flooding = holed.stream()
                .map(cell -> (BlockMutation) new BlockMutation.SetBlock(cell, WATER)).toList();
        assertTrue(h.world.blocks().commitWithoutStructureNotification(new dev.voidcraft.model.block.BlockMutationPlan(
                rig.handle(), new dev.voidcraft.model.block.PlanId(9_000_001L), flooding)).isAvailable());
        HullFieldSystem restarted = dev.voidcraft.bootstrap.defense.HullFieldWiring.compose(h.world.directory(),
                h.world.blocks(), h.registry, h.hullShells, h.allocation, h.helm, h.shields, h.shieldPower,
                h.propulsion, h.atmosphere);
        restarted.install(stored);
        for (int i = 0; i < 20 && !sealed(rig, holed); i++) {
            restarted.declareDemand(rig.handle(), h.tick());
            restarted.step(rig.handle(), h.tick());
            restarted.commit(h.tick());
        }
        assertTrue(sealed(rig, holed), "and after a restart: " + standing(rig, holed));
    }

    /**
     * A chest, a fence or a torch put into a field's cell does not close the hole: air goes out past it. The field
     * makes way for it but keeps the cell, and the plate is still owed, so when it is gone the field stands again. It
     * is the same when it was put there while she was unloaded. Plating closes the cell, and that ends both.
     */
    @Test
    void whatLetsAirPastInAFieldsCellIsNoRepair() {
        Rig rig = new Rig("strake");
        ScenarioHarness h = rig.harness;
        List<BlockCell> taken = holeIntoARoom(rig);
        rig.run(120, () -> sealed(rig, taken));
        assertTrue(sealed(rig, taken), "a field holds the hole: " + rig.report().fields());
        assertEquals(taken.size(), owedAt(rig, taken), "every plate is owed");

        for (String leaky : List.of("chest", "oak_fence", "torch")) {
            BlockTypeId put = new BlockTypeId("minecraft", leaky);
            taken.forEach(cell -> rig.flood(cell, put));
            rig.run(40, () -> false);
            assertEquals(java.util.Collections.nCopies(taken.size(), put), standing(rig, taken),
                    "a player's block is left standing");
            assertEquals(taken.size(), owedAt(rig, taken), leaky + " is not a rebuild: the plates are still owed");
            assertTrue(taken.stream().allMatch(cell -> rig.fields().ownsHole(rig.ship, cell)),
                    leaky + " is not a repair: the field keeps the cells");
            assertTrue(rig.fields().presentation(rig.ship).orElseThrow().fields().stream()
                    .noneMatch(field -> taken.stream().anyMatch(field.cells()::containsKey)),
                    "no field is drawn over it");
            assertEquals(1, rig.report().warnings().stream().filter(warning -> warning.contains(put.toString()))
                    .count(), "the crew are told once what keeps the field open: " + rig.report().warnings());

            taken.forEach(cell -> rig.flood(cell, BlockTypeId.AIR));
            rig.run(40, () -> sealed(rig, taken));
            assertTrue(sealed(rig, taken), "with the " + leaky + " gone the field stands again: "
                    + standing(rig, taken) + " " + rig.report().fields());
            assertEquals(taken.size(), owedAt(rig, taken), "and the plates are still owed");
            rig.run(20, () -> false);
            assertTrue(h.gas.statuses(rig.ship).values().stream().noneMatch(room -> room.breached()),
                    "and no room of hers is open to space");
        }

        // Blown away from inside her room, where no field is in the way: the damage engine's own removal tells no
        // structure listener, and the field takes the cell back all the same.
        var rooms = h.atmosphere.published(rig.ship).orElseThrow().lookup();
        BlockCell behind = taken.stream().map(cell -> cell.offset(1, 0, 0))
                .filter(cell -> rooms.compartmentAt(cell).isPresent()).findFirst().orElseThrow();
        BlockCell chest = behind.offset(-1, 0, 0);
        rig.flood(chest, new BlockTypeId("minecraft", "chest"));
        rig.run(20, () -> false);
        rig.blast(behind, ShieldRegion.STARBOARD, 400, 1);
        rig.run(60, () -> rig.at(chest).equals(HullFieldTypes.BREACH_FIELD_BLOCK));
        assertEquals(HullFieldTypes.BREACH_FIELD_BLOCK, rig.at(chest), "the field is back where the chest was: "
                + rig.outcomes);

        // It is put there while she is unloaded: the field system that restores her ledger still holds the cells.
        dev.voidcraft.model.hullfield.HullFieldSnapshot stored = rig.fields().snapshot(rig.ship).orElseThrow();
        HullFieldSystem restarted = dev.voidcraft.bootstrap.defense.HullFieldWiring.compose(h.world.directory(),
                h.world.blocks(), h.registry, h.hullShells, h.allocation, h.helm, h.shields, h.shieldPower,
                h.propulsion, h.atmosphere);
        restarted.install(stored);
        unseen(rig, taken, new BlockTypeId("minecraft", "chest"));
        step(rig, restarted, 20);
        assertTrue(taken.stream().allMatch(cell -> restarted.ownsHole(rig.ship, cell)), "after a restart as well");
        unseen(rig, taken, BlockTypeId.AIR);
        for (BlockCell cell : taken) {
            restarted.onStructureChanged(new dev.voidcraft.model.block.ShipStructureChange(rig.handle(),
                    dev.voidcraft.model.space.BlockRegion.of(cell),
                    dev.voidcraft.model.block.StructureChangeKind.BLOCKS_REMOVED, h.tick(), Optional.empty()));
        }
        step(rig, restarted, 20);
        assertTrue(sealed(rig, taken), "and it stands again: " + standing(rig, taken));

        // Plating closes the cells: the field gives them up and nothing is owed, as before.
        taken.forEach(cell -> rig.flood(cell, new BlockTypeId("voidcraft", "hull_plating")));
        rig.run(40, () -> false);
        assertEquals(0, owedAt(rig, taken), "plating is the rebuild");
        assertTrue(taken.stream().noneMatch(cell -> rig.fields().ownsHole(rig.ship, cell)), "and the repair");
    }

    /** A hole a chest stood in while it waited for a field is still waiting, and is sealed once the chest is gone. */
    @Test
    void aHoleAChestStoodInIsSealedOnceTheChestIsGone() {
        Rig rig = new Rig("strake");
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        BlockCell aim = rig.faceCell(ShieldRegion.STARBOARD);
        java.util.Set<BlockCell> built = new java.util.HashSet<>(rig.harness.world.placedBlocks(rig.ship).keySet());
        rig.lowerShields();
        // With no shell to judge it by, no field takes the hole yet, and the chests are in it first.
        rig.harness.hullShells.forget(rig.ship);
        rig.blast(aim, ShieldRegion.STARBOARD, 6_000, 1);
        List<BlockCell> holed = built.stream().filter(cell -> rig.at(cell).equals(BlockTypeId.AIR)).toList();
        assertFalse(holed.isEmpty(), "the blast holed her skin: " + rig.outcomes);
        holed.forEach(cell -> rig.flood(cell, new BlockTypeId("minecraft", "chest")));
        rig.run(600, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        rig.run(100, () -> false);
        holed.forEach(cell -> rig.flood(cell, BlockTypeId.AIR));
        rig.run(200, () -> sealed(rig, holed));
        assertTrue(sealed(rig, holed), "sealed once the chests were gone: " + standing(rig, holed) + " fields "
                + rig.report().fields() + " warnings " + rig.report().warnings());
    }

    /** Holes her starboard side where a room lies behind the plating, and answers the cells the blast took. */
    @Test
    void aNeighbouringFieldCannotTakeAHitThroughAnOpenFitting() {
        Rig rig = new Rig("strake");
        List<BlockCell> taken = holeIntoARoom(rig);
        rig.run(120, () -> sealed(rig, taken));
        assertTrue(sealed(rig, taken));
        BlockCell gap = taken.get(0);
        BlockCell neighbour = taken.stream().filter(c -> !c.equals(gap) && Math.abs(c.x() - gap.x()) <= 1
                && Math.abs(c.y() - gap.y()) <= 1 && Math.abs(c.z() - gap.z()) <= 1).findFirst().orElseThrow();
        rig.flood(gap, new BlockTypeId("minecraft", "chest"));
        rig.run(40, () -> false);
        assertTrue(rig.fields().planImpact(rig.handle(), neighbour.centreInModel(), Optional.empty(), 1,
                rig.harness.tick()).isPresent());
        assertTrue(rig.fields().planImpact(rig.handle(), gap.centreInModel(), Optional.empty(), 1,
                rig.harness.tick()).isEmpty());
    }

    private static List<BlockCell> holeIntoARoom(Rig rig) {
        rig.run(400, () -> rig.harness.hullShells.shell(rig.ship).isPresent());
        rig.lowerShields();
        ModelVector out = ShieldRegion.STARBOARD.outwardAxis();
        var rooms = rig.harness.atmosphere.published(rig.ship).orElseThrow().lookup();
        BlockCell aim = rig.shell().cells().stream()
                .filter(cell -> rig.shell().sectionOf(cell) == ShieldRegion.STARBOARD)
                .filter(cell -> SKIN.contains(rig.at(cell)))
                .filter(cell -> rooms.compartmentAt(
                        cell.offset((int) -out.x(), (int) -out.y(), (int) -out.z())).isPresent())
                .min(Comparator.comparingInt(BlockCell::y).thenComparingInt(BlockCell::z)).orElseThrow();
        java.util.Set<BlockCell> built = new java.util.HashSet<>(rig.harness.world.placedBlocks(rig.ship).keySet());
        rig.blast(aim, ShieldRegion.STARBOARD, 6_000, 1);
        List<BlockCell> taken = built.stream().filter(cell -> hole(rig.at(cell))).toList();
        assertFalse(taken.isEmpty(), "the blast holed her: " + rig.outcomes);
        return taken;
    }

    /** How many of these cells the Damage Control list has work for. */
    private static long owedAt(Rig rig, List<BlockCell> cells) {
        return cells.stream().filter(rig.harness.repairs.destroyedBlockCells(rig.ship)::contains).count();
    }

    /** Changes cells as a world does that nobody has loaded: no system hears of it. */
    private static void unseen(Rig rig, List<BlockCell> cells, BlockTypeId type) {
        assertTrue(rig.harness.world.blocks().commitWithoutStructureNotification(
                new dev.voidcraft.model.block.BlockMutationPlan(rig.handle(),
                        new dev.voidcraft.model.block.PlanId(unseenPlans++), cells.stream()
                                .map(cell -> (BlockMutation) new BlockMutation.SetBlock(cell, type)).toList()))
                .isAvailable());
    }

    private static long unseenPlans = 9_100_000L;

    private static void step(Rig rig, HullFieldSystem fields, int ticks) {
        for (int i = 0; i < ticks; i++) {
            rig.harness.step(null);
            fields.declareDemand(rig.handle(), rig.harness.tick());
            fields.step(rig.handle(), rig.harness.tick());
            fields.commit(rig.harness.tick());
        }
    }

    private static final BlockTypeId WATER = new BlockTypeId("minecraft", "water");

    /** What gets into a hole by itself, and does not close it. */
    private static final List<BlockTypeId> RUNS_IN = List.of(WATER, new BlockTypeId("minecraft", "lava"),
            new BlockTypeId("minecraft", "bubble_column"), new BlockTypeId("minecraft", "fire"),
            new BlockTypeId("minecraft", "soul_fire"));

    private static boolean sealed(Rig rig, List<BlockCell> cells) {
        return cells.stream().allMatch(cell -> rig.at(cell).equals(HullFieldTypes.BREACH_FIELD_BLOCK));
    }

    private static List<BlockTypeId> standing(Rig rig, List<BlockCell> cells) {
        return cells.stream().map(rig::at).toList();
    }
}
