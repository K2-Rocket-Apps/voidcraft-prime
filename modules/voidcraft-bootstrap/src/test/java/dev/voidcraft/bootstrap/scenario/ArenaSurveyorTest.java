package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0058 D5: the arena goes somewhere empty, above whatever is there, or nowhere. */
class ArenaSurveyorTest {

    private static final ArenaPlan PLAN = new DogfightScenario().arena();
    private static final ScenarioStartRequest REQUEST = new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
            new WorldPoint(0.5, FakeScenarioStage.SURFACE_Y + 1, 0.5), 0f,
            Optional.of(UUID.fromString("00000000-0000-0000-0000-000000000058")));

    @Test
    void theArenaIsNeverBuiltOverTheAsker() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        ArenaSite site = ArenaSurveyor.survey(stage, REQUEST, PLAN, new ArrayList<>()).orElseThrow();
        BlockRegion volume = site.volume();
        boolean containsAsker = volume.min().x() <= 0 && volume.max().x() >= 0
                && volume.min().z() <= 0 && volume.max().z() >= 0;
        assertTrue(!containsAsker, "the arena " + volume + " must stand beside the player, not on them");
        assertEquals(FakeScenarioStage.SURFACE_Y + 1, site.padY());
    }

    @Test
    void aTallBuildingInTheWayIsBuiltAboveNotReplaced() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        int[] first = ArenaSurveyor.candidates(REQUEST, PLAN).get(0);
        stage.obstruct(BlockRegion.between(new BlockCell(first[0], 60, first[1]), new BlockCell(first[0] + 4, 90,
                first[1] + 4)));
        ArenaSite site = ArenaSurveyor.survey(stage, REQUEST, PLAN, new ArrayList<>()).orElseThrow();
        assertEquals(first[0], site.originX());
        assertEquals(91, site.padY(), "the pad goes one above the highest block in the footprint");
    }

    @Test
    void aCandidateTooNearTheBuildLimitIsRefusedAndTheNextOneTaken() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        int[] first = ArenaSurveyor.candidates(REQUEST, PLAN).get(0);
        stage.obstruct(BlockRegion.between(new BlockCell(first[0], 60, first[1]), new BlockCell(first[0], 300,
                first[1])));
        List<String> refusals = new ArrayList<>();
        ArenaSite site = ArenaSurveyor.survey(stage, REQUEST, PLAN, refusals).orElseThrow();
        assertEquals(1, refusals.size(), refusals.toString());
        assertTrue(refusals.get(0).contains("too close to the build limit"), refusals.get(0));
        assertTrue(site.originX() != first[0] || site.originZ() != first[1]);
    }

    @Test
    void whatAHeightmapCannotSeeIsNamedAndSteeredAround() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        int[] first = ArenaSurveyor.candidates(REQUEST, PLAN).get(0);
        stage.occupy(BlockRegion.between(new BlockCell(first[0], 70, first[1]), new BlockCell(first[0] + 2, 72,
                first[1] + 2)),
                "ship 7 (bobs-airship)");
        List<String> refusals = new ArrayList<>();
        ArenaSite site = ArenaSurveyor.survey(stage, REQUEST, PLAN, refusals).orElseThrow();
        assertEquals(List.of("arena at x=" + first[0] + " z=" + first[1]
                + " has something in it: ship 7 (bobs-airship)"),
                refusals);
        assertTrue(site.originX() != first[0] || site.originZ() != first[1]);
    }

    @Test
    void aChunkThatIsNotLoadedIsNeverGuessedAt() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        int[] first = ArenaSurveyor.candidates(REQUEST, PLAN).get(0);
        stage.unload(first[0] >> 4, first[1] >> 4);
        List<String> refusals = new ArrayList<>();
        assertTrue(ArenaSurveyor.evaluate(stage, REQUEST, PLAN, first, refusals).isEmpty());
        assertTrue(refusals.get(0).endsWith("could not be read: its chunks are not loaded"), refusals.get(0));
    }

    @Test
    void aDimensionWithARoofIsRefused() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        stage.roofed(true);
        List<String> refusals = new ArrayList<>();
        assertTrue(ArenaSurveyor.survey(stage, REQUEST, PLAN, refusals).isEmpty());
        assertTrue(refusals.stream().allMatch(line -> line.contains("has a roof")), refusals.toString());
    }

    @Test
    void withNowhereSafeTheSurveyRefusesAndSaysWhyForEachDirection() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        for (int[] origin : ArenaSurveyor.candidates(REQUEST, PLAN)) {
            stage.obstruct(BlockRegion.between(new BlockCell(origin[0], 60, origin[1]),
                    new BlockCell(origin[0], 300, origin[1])));
        }
        List<String> refusals = new ArrayList<>();
        assertTrue(ArenaSurveyor.survey(stage, REQUEST, PLAN, refusals).isEmpty());
        assertEquals(4, refusals.size(), refusals.toString());
    }

    @Test
    void inOpenVoidThePadFloatsLevelWithTheAsker() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        stage.voidWorld(true);
        ScenarioStartRequest inSpace = new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, 128.0, 0.5), 0f, REQUEST.player());
        List<String> refusals = new ArrayList<>();
        ArenaSite site = ArenaSurveyor.survey(stage, inSpace, PLAN, refusals).orElseThrow();
        assertEquals(List.of(), refusals);
        assertEquals(128, site.padY(), "with no ground anywhere the pad floats at the asker's own height");
    }

    @Test
    void inOpenVoidAnAsteroidInTheFootprintIsStillBuiltAbove() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        stage.voidWorld(true);
        ScenarioStartRequest inSpace = new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, 128.0, 0.5), 0f, REQUEST.player());
        int[] first = ArenaSurveyor.candidates(inSpace, PLAN).get(0);
        stage.obstruct(BlockRegion.between(new BlockCell(first[0], 90, first[1]), new BlockCell(first[0] + 4, 140,
                first[1] + 4)));
        ArenaSite site = ArenaSurveyor.survey(stage, inSpace, PLAN, new ArrayList<>()).orElseThrow();
        assertEquals(141, site.padY(), "a rock under the site is ground: the pad goes above it");
    }

    @Test
    void inOpenVoidSpaceContentNotRealizedYetIsSteeredAround() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        stage.voidWorld(true);
        ScenarioStartRequest inSpace = new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, 128.0, 0.5), 0f, REQUEST.player());
        int[] first = ArenaSurveyor.candidates(inSpace, PLAN).get(0);
        stage.reserve(BlockRegion.between(new BlockCell(first[0], 120, first[1]), new BlockCell(first[0] + 6, 140,
                first[1] + 6)), "voidcraft:rock_7 (asteroid, 12 m away)");
        List<String> refusals = new ArrayList<>();
        ArenaSite site = ArenaSurveyor.survey(stage, inSpace, PLAN, refusals).orElseThrow();
        assertEquals(List.of("arena at x=" + first[0] + " z=" + first[1] + " would be built through space content"
                + " not realized yet: voidcraft:rock_7 (asteroid, 12 m away)"), refusals);
        assertTrue(site.originX() != first[0] || site.originZ() != first[1]);
    }

    @Test
    void inOpenVoidBelowTheBuildFloorIsRefused() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        stage.voidWorld(true);
        ScenarioStartRequest under = new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, -80.0, 0.5), 0f, REQUEST.player());
        List<String> refusals = new ArrayList<>();
        assertTrue(ArenaSurveyor.survey(stage, under, PLAN, refusals).isEmpty());
        assertTrue(refusals.stream().allMatch(line -> line.endsWith("you are below the build floor")),
                refusals.toString());
    }

    @Test
    void inOpenVoidTooNearTheBuildLimitIsRefused() {
        FakeScenarioStage stage = new FakeScenarioStage(new FakeShipWorld());
        stage.voidWorld(true);
        ScenarioStartRequest high = new ScenarioStartRequest(FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, 315.0, 0.5), 0f, REQUEST.player());
        List<String> refusals = new ArrayList<>();
        assertTrue(ArenaSurveyor.survey(stage, high, PLAN, refusals).isEmpty());
        assertTrue(refusals.stream().allMatch(line -> line.contains("too close to the build limit")),
                refusals.toString());
    }
}
