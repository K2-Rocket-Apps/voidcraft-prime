package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.PlanId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The setup steps every scenario shares: survey an arena, lay a pad, assemble a ship on it, fit it
 * with a blueprint, wait for discovery to author it, and point the camera.
 *
 * <p>Each step records what it took in the run's {@link ScenarioResources} at the moment it takes
 * it, so a stop at any point gives back exactly what had been built.
 */
public final class ScenarioBuild {

    /** The block pads are laid in: low friction, so a hull under Helm slides rather than tipping. */
    public static final BlockTypeId PAD_BLOCK = new BlockTypeId("minecraft", "packed_ice");

    /** How far around a ship's own blocks its shipyard is force-loaded while it is fitted. */
    static final int SHIPYARD_MARGIN = 48;

    /** How long the survey may wait for candidates' chunks to load or generate. */
    static final int SURVEY_TIMEOUT = 2_400;

    /** The plan id every scenario hull commit carries, above the ranges damage and repair mint. */
    static final long PLAN_ID = Long.MAX_VALUE - 171_000L;

    private ScenarioBuild() {
    }

    /**
     * Finds an empty arena beside whoever asked, and keeps it loaded.
     *
     * <p>Each candidate is force-loaded and judged only once every chunk under it has loaded — a
     * chunk that is not loaded cannot be read, and is never guessed at. A refused candidate's chunks
     * are released before the next is tried; the chosen one's stay forced for the run.
     *
     * @return the step
     */
    public static ScenarioStep survey() {
        return survey(ArenaSurveyor.GAP);
    }

    /**
     * {@link #survey()} with candidates at several distances from the player, nearest first
     * ({@link ArenaSurveyor#candidates(ScenarioStartRequest, ArenaPlan, int...)}).
     *
     * @param gaps blocks between the player and each ring's nearest arena edge
     * @return the step
     */
    static ScenarioStep survey(int... gaps) {
        int[] rings = gaps.clone();
        Holder<List<int[]>> candidates = new Holder<>();
        Holder<Integer> index = new Holder<>();
        Holder<ChunkLoad> loading = new Holder<>();
        List<String> refusals = new ArrayList<>();
        return ScenarioStep.of(ScenarioLifecycle.SETUP, "survey", "find an empty arena and keep it loaded",
                SURVEY_TIMEOUT,
                run -> {
                    ScenarioContext ctx = run.context();
                    candidates.value = ArenaSurveyor.candidates(ctx.request(), run.definition().arena(run), rings);
                    index.value = 0;
                    refusals.clear();
                    loading.value = null;
                    // Whatever candidate is loading when the run stops is released with it, and so is whatever
                    // the run holds for its arena by then: the surveyed arena, or the ground it was narrowed to.
                    ctx.resources().hold("arena force-load", () -> {
                        if (loading.value != null) {
                            loading.value.release(ctx.stage());
                        }
                        ctx.arenaChunks().forEach(ctx.stage()::release);
                        ctx.arenaChunks(List.of());
                    });
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ArenaPlan plan = run.definition().arena(run);
                    if (index.value >= candidates.value.size()) {
                        return StepOutcome.fail("no safe arena near you: " + String.join("; ", refusals)
                                + ". Move somewhere with open sky and try again.");
                    }
                    int[] origin = candidates.value.get(index.value);
                    int minX = origin[0] + plan.minDx();
                    int maxX = origin[0] + plan.maxDx();
                    int minZ = origin[1] + plan.minDz();
                    int maxZ = origin[1] + plan.maxDz();
                    if (loading.value == null) {
                        // A few chunks a tick, in the background: the arena loads over the ticks this step already
                        // waits through (task #54; forced in one tick, it had stalled the server for 8 to 11 s).
                        loading.value = new ChunkLoad(minX, minZ, maxX, maxZ);
                    }
                    try {
                        if (!loading.value.advance(ctx.stage(), ctx.dimension())) {
                            return StepOutcome.CONTINUE;
                        }
                    } catch (ScenarioStageException refused) {
                        refusals.add("arena at x=" + origin[0] + " z=" + origin[1] + ": " + refused.getMessage());
                        loading.value.release(ctx.stage());
                        loading.value = null;
                        index.value++;
                        return StepOutcome.CONTINUE;
                    }
                    Optional<ArenaSite> site = ArenaSurveyor.evaluate(ctx.stage(), ctx.request(), plan, origin,
                            refusals);
                    if (site.isEmpty()) {
                        loading.value.release(ctx.stage());
                        loading.value = null;
                        index.value++;
                        return StepOutcome.CONTINUE;
                    }
                    ctx.site(site.orElseThrow());
                    ctx.arenaChunks(loading.value.forced());
                    int kept = loading.value.chunks();
                    loading.value = null;
                    if (run.definition().guardsArena()) {
                        ctx.request().player().ifPresent(player -> {
                            ctx.stage().guardFromObserver(player, ctx.dimension(), site.orElseThrow().volume());
                            ctx.resources().hold("observer ship guard", () -> ctx.stage().clearObserverGuard());
                        });
                    }
                    run.beat("Arena: " + site.orElseThrow() + " (" + plan.spanX() + " x " + plan.spanZ()
                            + " blocks, pads at y=" + site.orElseThrow().padY() + "; " + kept + " chunks kept loaded)");
                    return StepOutcome.DONE;
                },
                run -> "candidate " + (index.value == null ? 0 : index.value + 1) + " of "
                        + (candidates.value == null ? "?" : candidates.value.size())
                        + (loading.value == null ? "" : ", waiting for its chunks to load (" + loading.value + ")")
                        + (refusals.isEmpty() ? "" : "; refused so far: " + String.join("; ", refusals)))
                .asStaging();
    }

    /** Blocks of clear space a fixed arena's spawn must have round the hull that will stand there. */
    public static final int SPAWN_CLEARANCE = 8;

    /**
     * Takes a fixed arena instead of surveying for one (Issue #315, ADR-0124 D1): the site is where it was
     * configured, every ship is built where the layout puts her, and the step only makes sure each spawn is clear.
     * Each spawn's footprint, plus {@value #SPAWN_CLEARANCE} blocks, is force-loaded in the background and, once
     * loaded, must hold no entity, no other ship and no space content that would be realized into it. Anything there
     * fails the step by name, with how to clear it: a fixed arena has nowhere else to go, so it never moves. A scenario
     * whose place in open space does not matter uses {@link #openSpaceArena} instead, which tries the places round it.
     *
     * <p>The chunks are held until {@link #releaseSpawns()} lets them go once every ship stands: a built ship keeps
     * the chunks her physics needs loaded by herself (ADR-0030, as amended), so nothing else of the arena stays
     * forced.
     *
     * @param dimension the arena's dimension
     * @param centre its centre block; a ship's plate offset {@code (dx, dz)} is built at {@code centre + (dx, 0, dz)}
     * @param plan the play volume as offsets from the centre
     * @param footprints the world blocks each ship will cover
     * @return the step
     */
    public static ScenarioStep fixedArena(DimensionKey dimension, BlockCell centre, ArenaPlan plan,
            List<BlockRegion> footprints) {
        return arenaAt(dimension, List.of(centre), centre, plan, footprints);
    }

    /** How many places {@link #openSpaceArena} tries: its own, then the eight round it. */
    public static final int OPEN_SPACE_SPOTS = 9;

    /** The order {@link #openSpaceArena} tries its places in, as steps of its spacing along x and z. */
    private static final int[][] SPOT_ORDER = {
        {0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {-1, 1}, {1, -1}, {-1, -1},
    };

    /** Blocks added to twice a place's span between two places, so no chunk is ever shared between two of them. */
    private static final int SPOT_MARGIN = 32;

    /**
     * {@link #fixedArena} for a scenario whose place in open space does not matter to it, only that it is clear:
     * the configured place first and then, if anything is in the way there, each of the eight round it in a fixed
     * order ({@link #openSpaceSpots}), and the first clear one is taken. A ship parked in the way is never moved or
     * deleted; the place round it is. Each place is judged exactly as {@link #fixedArena} judges its one, a spawn's
     * chunks a tick, and the chunks forced to judge a refused place are let go before the next is forced. When every
     * place is taken the step fails, naming what is in the way of each and how to clear it.
     *
     * <p>The run's site is the place taken, so everything a script derives from the site (where her plate is
     * assembled, where her pads would go, every frame read from her afterwards) follows it. A match never uses this:
     * its arena is fixed for its ledger, its bounds and its crash sweep (ADR-0124 D1).
     *
     * @param dimension the arena's dimension
     * @param centre the configured place; a ship's plate offset {@code (dx, dz)} is built at the place taken
     *     {@code + (dx, 0, dz)}
     * @param plan the play volume as offsets from the place
     * @param footprints the world blocks each ship will cover when the arena is at {@code centre}
     * @return the step
     */
    public static ScenarioStep openSpaceArena(DimensionKey dimension, BlockCell centre, ArenaPlan plan,
            List<BlockRegion> footprints) {
        return arenaAt(dimension, openSpaceSpots(centre, footprints), centre, plan, footprints);
    }

    /**
     * The places {@link #openSpaceArena} tries, in the order it tries them: {@code centre}, then the eight round it, a
     * spacing apart along x and z. The spacing is twice the span of the spawns' clear regions plus
     * {@value #SPOT_MARGIN}, rounded up to a whole chunk, so between two places' clear regions there is more room than
     * the largest ship the scenario builds (a ship that large parked in one place is not in the next), and no chunk is
     * forced for two places.
     *
     * @param centre the configured place
     * @param footprints the world blocks each ship covers at {@code centre}
     * @return the {@value #OPEN_SPACE_SPOTS} places, {@code centre} first
     */
    static List<BlockCell> openSpaceSpots(BlockCell centre, List<BlockRegion> footprints) {
        List<BlockRegion> clear = clearances(footprints);
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockRegion region : clear) {
            minX = Math.min(minX, region.min().x());
            maxX = Math.max(maxX, region.max().x());
            minZ = Math.min(minZ, region.min().z());
            maxZ = Math.max(maxZ, region.max().z());
        }
        int span = clear.isEmpty() ? 0 : Math.max(maxX - minX + 1, maxZ - minZ + 1);
        int spacing = (2 * span + SPOT_MARGIN + 15) & ~15;
        List<BlockCell> spots = new ArrayList<>();
        for (int[] step : SPOT_ORDER) {
            spots.add(centre.offset(step[0] * spacing, 0, step[1] * spacing));
        }
        return List.copyOf(spots);
    }

    /** Each footprint and {@value #SPAWN_CLEARANCE} blocks round it. */
    private static List<BlockRegion> clearances(List<BlockRegion> footprints) {
        List<BlockRegion> clear = new ArrayList<>();
        for (BlockRegion print : footprints) {
            clear.add(BlockRegion.between(print.min().offset(-SPAWN_CLEARANCE, -SPAWN_CLEARANCE, -SPAWN_CLEARANCE),
                    print.max().offset(SPAWN_CLEARANCE, SPAWN_CLEARANCE, SPAWN_CLEARANCE)));
        }
        return List.copyOf(clear);
    }

    /** What is in the way of one place: the line to fail with, and the thing itself, as the stage named it. */
    private record Refusal(String line, String what, boolean occupied) {
    }

    /**
     * The arena step: the first of {@code spots} whose spawns are clear. With one spot it is {@link #fixedArena}, and
     * it fails as it always has; with more it is {@link #openSpaceArena}.
     */
    private static ScenarioStep arenaAt(DimensionKey dimension, List<BlockCell> spots, BlockCell centre,
            ArenaPlan plan, List<BlockRegion> footprints) {
        List<BlockRegion> clear = clearances(footprints);
        Holder<Integer> index = new Holder<>();
        List<Refusal> refusals = new ArrayList<>();
        boolean moves = spots.size() > 1;
        return ScenarioStep.of(ScenarioLifecycle.SETUP, "arena", moves
                ? "take the arena, or the first clear place round it, and check every spawn is clear"
                : "take the fixed arena and check every spawn is clear",
                SURVEY_TIMEOUT,
                run -> {
                    ScenarioContext ctx = run.context();
                    index.value = 0;
                    refusals.clear();
                    ctx.site(siteAt(dimension, spots.get(0), plan));
                    ctx.resources().hold("arena force-load", () -> {
                        ctx.arenaChunks().forEach(ctx.stage()::release);
                        ctx.arenaChunks(List.of());
                    });
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    BlockCell spot = spots.get(index.value);
                    List<BlockRegion> here = moved(clear, spot.x() - centre.x(), spot.z() - centre.z());
                    List<ScenarioStage.ForcedChunks> forced = new ArrayList<>(ctx.arenaChunks());
                    if (forced.size() < here.size()) {
                        // One spawn after another, and a part of it a tick: with the chunks round them they are over a
                        // thousand (Issue #473).
                        BlockRegion region = here.get(forced.size());
                        if (ctx.stage().readyToForceLoad(dimension, region.min().x(), region.min().z(),
                                region.max().x(), region.max().z())) {
                            forced.add(ctx.stage().forceLoadInBackground(dimension, region.min().x(),
                                    region.min().z(), region.max().x(), region.max().z()));
                            ctx.arenaChunks(forced);
                        }
                        return StepOutcome.PROGRESS;
                    }
                    for (BlockRegion region : here) {
                        // Finished by this step, not left to the server's spare time: a busy server has none.
                        if (!ctx.stage().finishLoading(dimension, region.min().x(), region.min().z(),
                                region.max().x(), region.max().z())) {
                            return StepOutcome.CONTINUE;
                        }
                    }
                    Optional<Refusal> refused = judge(ctx.stage(), dimension, here);
                    if (refused.isPresent()) {
                        refusals.add(refused.orElseThrow());
                        int chunks = ctx.arenaChunks().stream().mapToInt(each -> each.chunks().size()).sum();
                        ctx.arenaChunks().forEach(ctx.stage()::release);
                        ctx.arenaChunks(List.of());
                        index.value++;
                        if (index.value >= spots.size()) {
                            return StepOutcome.fail(refusedEverywhere(spots, refusals));
                        }
                        ctx.site(siteAt(dimension, spots.get(index.value), plan));
                        run.note("the arena at " + place(spot) + " is not clear (" + refused.orElseThrow().line()
                                + "); its " + chunks + " chunks let go; trying " + place(spots.get(index.value))
                                + ", place " + (index.value + 1) + " of " + spots.size());
                        return StepOutcome.PROGRESS;
                    }
                    int chunks = ctx.arenaChunks().stream().mapToInt(each -> each.chunks().size()).sum();
                    String aside = index.value == 0 ? "" : ": its own place, " + place(spots.get(0))
                            + ", is not clear (" + refusals.get(0).what()
                            + "), so it is built at the first clear place round it, " + (index.value + 1) + " of "
                            + spots.size() + ", and nothing in the way is touched";
                    run.beat("Arena: " + ctx.requireSite() + " in " + dimension + aside
                            + (aside.isEmpty() ? ", " : "; ") + here.size() + " spawns clear (" + chunks
                            + " chunks loaded to check them)");
                    return StepOutcome.DONE;
                },
                run -> "the spawns' chunks have not all loaded" + (moves && index.value != null
                        ? " (place " + (index.value + 1) + " of " + spots.size() + ")" : "")).asStaging();
    }

    private static ArenaSite siteAt(DimensionKey dimension, BlockCell spot, ArenaPlan plan) {
        return new ArenaSite(dimension, spot.x(), spot.y() - 1, spot.z(), plan);
    }

    private static List<BlockRegion> moved(List<BlockRegion> regions, int dx, int dz) {
        if (dx == 0 && dz == 0) {
            return regions;
        }
        List<BlockRegion> moved = new ArrayList<>();
        for (BlockRegion region : regions) {
            moved.add(BlockRegion.between(region.min().offset(dx, 0, dz), region.max().offset(dx, 0, dz)));
        }
        return moved;
    }

    /** The first thing in the way of one place's spawns, every chunk under them loaded. */
    private static Optional<Refusal> judge(ScenarioStage stage, DimensionKey dimension, List<BlockRegion> spawns) {
        for (BlockRegion region : spawns) {
            Optional<String> content = stage.reservedContent(dimension, region);
            if (content.isPresent()) {
                return Optional.of(new Refusal("ARENA_SPAWN_RESERVED: " + content.orElseThrow()
                        + " would be built into the spawn " + region, content.orElseThrow(), false));
            }
            Optional<String> inTheWay = stage.obstruction(dimension, region, Optional.empty());
            if (inTheWay.isPresent()) {
                return Optional.of(new Refusal("ARENA_SPAWN_OCCUPIED: " + inTheWay.orElseThrow()
                        + " is in the spawn " + region, inTheWay.orElseThrow(), true));
            }
        }
        return Optional.empty();
    }

    private static String place(BlockCell spot) {
        return "x=" + spot.x() + " z=" + spot.z();
    }

    /**
     * Why no place would do, in words a player can act on: what is in the way of each, and how to clear it. One place
     * (a fixed arena) fails with its own line as it always has, and is told how to clear it too.
     */
    private static String refusedEverywhere(List<BlockCell> spots, List<Refusal> refusals) {
        // Space content due to be built in a place is nobody's to clear; only what stands in one is.
        List<String> standing = refusals.stream().filter(Refusal::occupied).map(Refusal::what).toList();
        String advice = standing.isEmpty() ? "" : " " + howToClear(standing);
        if (spots.size() == 1) {
            return refusals.get(0).line() + "." + advice;
        }
        Map<String, List<String>> where = new LinkedHashMap<>();
        for (int i = 0; i < refusals.size(); i++) {
            where.computeIfAbsent(refusals.get(i).what(), each -> new ArrayList<>()).add(place(spots.get(i)));
        }
        List<String> parts = new ArrayList<>();
        where.forEach((thing, places) -> parts.add(thing + " at " + String.join(", ", places)));
        boolean occupied = refusals.stream().anyMatch(Refusal::occupied);
        return (occupied ? "ARENA_SPAWN_OCCUPIED" : "ARENA_SPAWN_RESERVED") + ": all " + spots.size()
                + " places this scenario can be built in are taken: " + String.join("; ", parts) + "." + advice;
    }

    /** A ship {@code /voidcraftdev ship spawn} or {@code ship copy} built, by the engine name it is given. */
    private static final Pattern SPAWNED = Pattern.compile(
            Pattern.quote("voidcraft-" + ShipSpawnService.SCOPE) + "(\\d+)-");

    /**
     * What the player can do about what is in the way: the command that takes a spawned ship away, which names it by
     * its number, and plain words for anything else. Nothing here removes it: a ship in the way is somebody's.
     *
     * @param inTheWay what the stage named in the way, one per refused place
     * @return the advice
     */
    static String howToClear(List<String> inTheWay) {
        SortedSet<Integer> spawned = new TreeSet<>();
        boolean other = false;
        for (String thing : inTheWay) {
            Matcher name = SPAWNED.matcher(thing);
            boolean found = false;
            while (name.find()) {
                spawned.add(Integer.parseInt(name.group(1)));
                found = true;
            }
            other |= !found;
        }
        List<String> ways = new ArrayList<>();
        if (!spawned.isEmpty()) {
            List<String> commands = spawned.stream().map(number -> "/voidcraftdev ship despawn " + number).toList();
            ways.add(spawned.size() == 1
                    ? commands.get(0) + " takes spawned ship " + spawned.first() + " away"
                    : String.join(", ", commands) + " take those spawned ships away (/voidcraftdev ship despawn all"
                            + " takes every one)");
        }
        if (other) {
            ways.add("fly or move " + (spawned.isEmpty() ? "what is" : "anything else") + " in the way out of it");
        }
        return "To clear it: " + String.join("; ", ways) + "; then start again.";
    }

    /**
     * Lets go of the chunks {@link #fixedArena} forced to check the spawns, once every ship stands: she keeps what
     * her own physics needs loaded (ADR-0030), so the match holds no arena chunk of its own while it is fought.
     *
     * @return the step
     */
    public static ScenarioStep releaseSpawns() {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, "arena-release", "let go of the spawns' chunks", run -> {
            ScenarioContext ctx = run.context();
            int chunks = ctx.arenaChunks().stream().mapToInt(each -> each.chunks().size()).sum();
            ctx.arenaChunks().forEach(ctx.stage()::release);
            ctx.arenaChunks(List.of());
            run.note("released the " + chunks + " chunks the spawns were checked in; each ship keeps her own loaded");
        }).asStaging();
    }

    /**
     * Moves the observer, remembering where they were the first time.
     *
     * @param label the step label
     * @param eye where to put the camera
     * @param lookAt what it faces
     * @return the step
     */
    public static ScenarioStep watch(
            String label, Function<ScenarioRun, WorldPoint> eye, Function<ScenarioRun, WorldPoint> lookAt) {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, label, "move the observer's camera", run -> place(run, eye,
                lookAt));
    }

    /**
     * {@link #watch} during the engagement.
     *
     * @param label the step label
     * @param eye where to put the camera
     * @param lookAt what it faces
     * @return the step
     */
    public static ScenarioStep watchRunning(
            String label, Function<ScenarioRun, WorldPoint> eye, Function<ScenarioRun, WorldPoint> lookAt) {
        return ScenarioStep.act(ScenarioLifecycle.RUNNING, label, "move the observer's camera",
                run -> place(run, eye, lookAt));
    }

    static void place(
            ScenarioRun run, Function<ScenarioRun, WorldPoint> eye, Function<ScenarioRun, WorldPoint> lookAt) {
        ScenarioContext ctx = run.context();
        if (ctx.request().player().isEmpty()) {
            return;
        }
        var player = ctx.request().player().orElseThrow();
        if (!ctx.observed()) {
            Optional<ScenarioStage.ObserverSnapshot> snapshot = ctx.stage().captureObserver(player);
            if (snapshot.isEmpty()) {
                return;
            }
            ctx.observed(true);
            ScenarioStage.ObserverSnapshot before = snapshot.orElseThrow();
            ctx.resources().hold("observer camera (" + before.gameMode() + ")", () -> {
                if (!ctx.stage().restoreObserver(before)) {
                    throw new ScenarioStageException("the observer is offline; they will be put back in "
                            + before.gameMode() + " where they started when they rejoin");
                }
            });
        }
        ctx.stage().placeObserver(player, ctx.dimension(), eye.apply(run), lookAt.apply(run));
    }

    /**
     * Lays a pad for a ship to stand on.
     *
     * @param phase setup or running
     * @param label the step label
     * @param region where, in the world
     * @return the step
     */
    public static ScenarioStep pad(ScenarioLifecycle phase, String label, Function<ScenarioRun, BlockRegion> region) {
        return ScenarioStep.act(phase, label, "lay a packed-ice pad", run -> {
            ScenarioContext ctx = run.context();
            BlockRegion volume = region.apply(run);
            ScenarioStage.LaidPad laid;
            try {
                laid = ctx.stage().layPad(ctx.dimension(), volume, PAD_BLOCK);
            } catch (ScenarioStageException refused) {
                throw new ScenarioException(refused.getMessage());
            }
            ctx.resources().hold("pad " + volume.min() + ".." + volume.max(), () -> ctx.stage().removePad(laid));
            ctx.laidGround(volume);
        }).asStaging();
    }

    /** Chunks kept loaded round each pad or pylon once the arena is narrowed: one each side. */
    static final int GROUND_MARGIN_BLOCKS = 16;

    /** Keeps the whole surveyed arena loaded instead ({@code -Dvoidcraft.scenario.keepWholeArena=true}). */
    static final String KEEP_WHOLE_ARENA_PROPERTY = "voidcraft.scenario.keepWholeArena";

    /**
     * Narrows what the run holds loaded, once everything is built, from the whole surveyed arena to the ground
     * its ships stand on: every pad and pylon it laid, a chunk each side (task #54).
     *
     * <p>Every force-loaded chunk ticks every server tick: vanilla random-ticks it and runs its spawning checks,
     * and Valkyrien Skies walks it in its own post-tick. The fleet's arena round the USS Cosco is 2,436 chunks,
     * and live those were most of the server's tick. Nothing in the fight reads the open ground between the
     * ships: a weapon's trace and a round's flight read ship blocks only ({@code ShipBlockPort}). What must
     * stay is what a ship rests on, or she falls when her pad's chunk unloads; the rest loads as players go
     * near it, as any world does.
     *
     * @return the step
     */
    public static ScenarioStep keepGroundLoaded() {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, "arena-narrow",
                "keep loaded only the ground the ships stand on", run -> {
                    ScenarioContext ctx = run.context();
                    List<ScenarioStage.ForcedChunks> arena = ctx.arenaChunks();
                    if (arena.isEmpty() || ctx.ground().isEmpty()) {
                        return;
                    }
                    if (keepWholeArena(run)) {
                        run.note("arena kept whole (" + KEEP_WHOLE_ARENA_PROPERTY + ")");
                        return;
                    }
                    int before = arena.stream().mapToInt(forced -> forced.chunks().size()).sum();
                    java.util.Set<Long> held = new java.util.HashSet<>();
                    arena.forEach(forced -> held.addAll(forced.chunks()));
                    // Released first: a stage forces only a chunk it does not already hold, so a pad's chunks
                    // would otherwise be left out of the new hold and unloaded with the arena.
                    arena.forEach(ctx.stage()::release);
                    List<ScenarioStage.ForcedChunks> kept = new ArrayList<>();
                    try {
                        Optional<BlockRegion> surveyed = ctx.site().map(ArenaSite::volume);
                        for (BlockRegion ground : ctx.ground()) {
                            for (BlockRegion strip : heldRuns(groundHold(ground, surveyed), ground, held)) {
                                kept.add(ctx.stage().forceLoad(ctx.dimension(),
                                        strip.min().x(), strip.min().z(), strip.max().x(), strip.max().z()));
                            }
                        }
                    } finally {
                        ctx.arenaChunks(kept);
                    }
                    int after = kept.stream().mapToInt(forced -> forced.chunks().size()).sum();
                    run.note("arena narrowed from " + before + " chunks to " + after + " under " + ctx.ground().size()
                            + " pads and pylons");
                    run.beat("Arena: " + after + " of its " + before + " chunks kept loaded, under the pads and pylons"
                            + " the ships stand on; the rest loads as you go near it");
                }).asStaging();
    }

    /**
     * The ground one pad or pylon is held by once the arena is narrowed: it, and {@value #GROUND_MARGIN_BLOCKS} blocks
     * round it that lie in the surveyed arena.
     *
     * <p>The margin is clipped to the arena on x and z because narrowing must never hold more than the arena held: a
     * pad laid near the arena's edge grew its margin past it, and the Aeternum's three pads were held in 247 chunks
     * where her whole arena was 221. Nothing beyond the arena was loaded while she was built and stood, so nothing
     * there is needed once she is narrowed. The pad itself is always held whole, even where it reaches past the edge.
     *
     * @param ground the pad or pylon
     * @param arena the surveyed arena, when the run has one
     * @return the region to hold
     */
    static BlockRegion groundHold(BlockRegion ground, Optional<BlockRegion> arena) {
        int minX = ground.min().x() - GROUND_MARGIN_BLOCKS;
        int minZ = ground.min().z() - GROUND_MARGIN_BLOCKS;
        int maxX = ground.max().x() + GROUND_MARGIN_BLOCKS;
        int maxZ = ground.max().z() + GROUND_MARGIN_BLOCKS;
        if (arena.isPresent()) {
            BlockRegion surveyed = arena.get();
            minX = Math.min(ground.min().x(), Math.max(surveyed.min().x(), minX));
            minZ = Math.min(ground.min().z(), Math.max(surveyed.min().z(), minZ));
            maxX = Math.max(ground.max().x(), Math.min(surveyed.max().x(), maxX));
            maxZ = Math.max(ground.max().z(), Math.min(surveyed.max().z(), maxZ));
        }
        return BlockRegion.between(new BlockCell(minX, ground.min().y(), minZ),
                new BlockCell(maxX, ground.max().y(), maxZ));
    }

    /**
     * The chunks of one pad's {@link #groundHold} to force again once the arena is released: those the run held, and
     * every chunk of the pad itself, as runs of whole chunks along x, one row of chunks at a time. What the run held
     * need not be its surveyed arena (a spawn in open space holds only its clearance boxes), so this, and not the
     * survey, is what makes "never more than it held" true by construction.
     *
     * @param hold the pad's hold, from {@link #groundHold}
     * @param ground the pad or pylon
     * @param held the packed chunks the run held, {@code (x & 0xffffffffL) | ((long) z << 32)}
     * @return chunk-aligned regions, at the pad's height
     */
    static List<BlockRegion> heldRuns(BlockRegion hold, BlockRegion ground, java.util.Set<Long> held) {
        List<BlockRegion> runs = new ArrayList<>();
        int y = ground.min().y();
        for (int cz = hold.min().z() >> 4; cz <= hold.max().z() >> 4; cz++) {
            int start = Integer.MIN_VALUE;
            for (int cx = hold.min().x() >> 4; cx <= (hold.max().x() >> 4) + 1; cx++) {
                boolean keep = cx <= hold.max().x() >> 4
                        && (held.contains((cx & 0xffffffffL) | ((long) cz << 32))
                                || (cx >= ground.min().x() >> 4 && cx <= ground.max().x() >> 4
                                        && cz >= ground.min().z() >> 4 && cz <= ground.max().z() >> 4));
                if (keep && start == Integer.MIN_VALUE) {
                    start = cx;
                } else if (!keep && start != Integer.MIN_VALUE) {
                    runs.add(BlockRegion.between(new BlockCell(start << 4, y, cz << 4),
                            new BlockCell(((cx - 1) << 4) + 15, y, (cz << 4) + 15)));
                    start = Integer.MIN_VALUE;
                }
            }
        }
        return runs;
    }

    /**
     * What discovery must have authored on a fitted ship before it counts as built.
     *
     * @param components the least number of each live component type
     * @param stations the console roles that must be bound
     */
    public record Fitted(Map<ComponentTypeId, Integer> components, List<StationRole> stations) {
        public Fitted {
            components = Map.copyOf(components);
            stations = List.copyOf(stations);
        }

        /** @return the same with this many of one component type in place of what it had */
        Fitted with(ComponentTypeId type, int count) {
            Map<ComponentTypeId, Integer> more = new LinkedHashMap<>(components);
            more.put(type, count);
            return new Fitted(more, stations);
        }

        /** @return the same with one more console role */
        Fitted with(StationRole role) {
            List<StationRole> more = new ArrayList<>(stations);
            more.add(role);
            return new Fitted(components, more);
        }
    }

    /**
     * Assembles a ship on a plate, fits it with a blueprint, and waits until discovery has authored
     * what the blueprint promises. Her blocks go in with one plan, or in a scenario that asks for
     * {@link ScenarioDefinition#hullBlocksPerTick()}, over several ticks as {@link #streamedShip}'s do.
     *
     * @param phase setup or running
     * @param name the ship's scenario name
     * @param plate the world cell of the plate's centre
     * @param origin where the blueprint's origin goes, from the assembled ship's plate centre
     * @param blueprint the blocks, which may depend on where the ship ended up
     * @param fitted what discovery must author
     * @return the steps
     */
    public static List<ScenarioStep> ship(
            ScenarioLifecycle phase,
            String name,
            Function<ScenarioRun, BlockCell> plate,
            BiFunction<ScenarioRun, ScenarioShip, BlockCell> origin,
            BiFunction<ScenarioRun, ScenarioShip, Blueprint> blueprint,
            Fitted fitted) {
        String key = ScenarioShip.keyOf(name);
        Holder<ScenarioStage.PlateTicket> ticket = new Holder<>();
        Holder<Integer> commits = new Holder<>();
        Holder<ScenarioStage.ForcedChunks> shipyard = new Holder<>();
        StreamCursor cursor = new StreamCursor();
        Holder<ShipKey> unfinished = new Holder<>();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.of(phase, key + "-assemble", "Valkyrien Skies to assemble " + name
                + "'s plate and Voidcraft to discover it", 600,
                run -> {
                    ScenarioContext ctx = run.context();
                    BlockCell at = plate.apply(run);
                    try {
                        ticket.value = ctx.stage().spawnPlate(ctx.dimension(), at.x(), at.y(), at.z());
                    } catch (ScenarioStageException refused) {
                        throw new ScenarioException(name + ": " + refused.getMessage());
                    }
                    ScenarioStage.PlateTicket held = ticket.value;
                    // Held from the moment the engine created it, so a stop before discovery still
                    // deletes it.
                    // Deleted by the engine's own id, so a stop before discovery or naming still
                    // deletes exactly this ship.
                    ctx.resources().hold(name + " (engine ship " + held.engineShipId() + ")", () -> {
                        if (!ctx.stage().deleteShip(held)) {
                            throw new ScenarioStageException("still present after /vs delete @v[id="
                                    + held.engineShipId() + "]");
                        }
                    });
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    Optional<ShipKey> discovered = ctx.stage().shipOf(ticket.value);
                    if (discovered.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    ShipKey ship = discovered.orElseThrow();
                    Optional<ShipHandle> handle = handle(ctx, ship);
                    if (handle.isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    var extent = ctx.systems().blocks().extentOf(handle.orElseThrow());
                    if (!extent.isAvailable()) {
                        return StepOutcome.CONTINUE;
                    }
                    BlockRegion plateExtent = extent.orElseThrow();
                    BlockCell centre = new BlockCell(plateExtent.min().x()
                            + (plateExtent.max().x() - plateExtent.min().x()) / 2,
                            plateExtent.min().y(),
                                    plateExtent.min().z() + (plateExtent.max().z() - plateExtent.min().z()) / 2);
                    ScenarioShip built = new ScenarioShip(name, ship, centre);
                    dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost.created(ship,
                            dev.voidcraft.domain.ownership.ShipOrigin.SYSTEM);
                    built.ticket(ticket.value);
                    ctx.addShip(built);
                    ctx.stage().nameShip(ship, "voidcraft-" + ctx.scope() + "-" + key);
                    if (hullBlocksPerTick(run).isEmpty()) {
                        forceShipyard(ctx, name, centre, shipyard, false);
                    }
                    run.note(name + " assembled as " + built + ", plate centre " + centre);
                    return StepOutcome.DONE;
                },
                run -> "engine ship " + (ticket.value == null ? "?" : ticket.value.engineShipId())
                        + " has not become an active Voidcraft ship").asStaging());
        steps.add(ScenarioStep.of(phase, key + "-fit", "fit " + name + " with its blocks", 200,
                run -> commits.value = 0,
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioShip ship = ctx.ship(name);
                    Optional<ShipHandle> handle = handle(ctx, ship.key());
                    if (handle.isEmpty()) {
                        return awaitReturn(ctx, ship);
                    }
                    commits.value++;
                    OptionalInt perTick = hullBlocksPerTick(run);
                    if (perTick.isPresent()) {
                        if (unfinished.value == null) {
                            ship.hullOrigin(origin.apply(run, ship));
                            cursor.start(blueprint.apply(run, ship).asSource());
                            cursor.startTick = ctx.now().tick();
                            // Not in the tick that found her, which is long already (Issue #473), nor in one that puts
                            // blocks in. Nothing waits for the chunks to load: a plan whose chunks are not there does.
                            forceShipyard(ctx, name, ship.plateCentre(), shipyard, true);
                            holdUnfinished(ctx, name, ship.key(), unfinished);
                            return StepOutcome.CONTINUE;
                        }
                        StepOutcome streamed = stream(run, name, handle.orElseThrow(), ship.hullOrigin(), cursor,
                                perTick.getAsInt(), true, 0L);
                        if (!cursor.hasNext()) {
                            BlockCell from = ship.hullOrigin();
                            cursor.source.rooms().forEach((cell, room) -> ctx.systems().rooms().name(ship.key(),
                                    new BlockCell(from.x() + cell.x(), from.y() + cell.y(), from.z() + cell.z()),
                                    room));
                            run.note(name + ": committed " + cursor.blocks + " blocks at hull origin " + from + ": "
                                    + cursor.summary(ctx.now().tick()));
                        }
                        return streamed;
                    }
                    BlockCell at = origin.apply(run, ship);
                    ship.hullOrigin(at);
                    Blueprint blocks = blueprint.apply(run, ship);
                    var committed = ctx.systems().blocks().commit(new BlockMutationPlan(
                            handle.orElseThrow(), new PlanId(PLAN_ID - ctx.runNumber()), blocks.mutationsAt(at)));
                    if (committed.isAvailable()) {
                        // Plan section 7.3, step 4: the rooms her generator named, for the transporter's markers.
                        blocks.roomsAt(at).forEach((cell, room) -> ctx.systems().rooms().name(ship.key(), cell, room));
                        run.note(name + ": committed " + blocks.size() + " blocks at hull origin " + at);
                        return StepOutcome.DONE;
                    }
                    FaultCode code = committed.fault().orElseThrow().code();
                    return code == FaultCode.REGION_NOT_RESIDENT ? StepOutcome.CONTINUE
                            : StepOutcome.fail(name + "'s blocks were refused: " + code);
                },
                run -> unlessUnloaded(run, name, "its shipyard region never became resident after " + commits.value
                        + " attempts") + (unfinished.value == null ? "" : ", with " + cursor.blocks + " of "
                                + cursor.source.blockCount() + " blocks committed")).asStaging());
        steps.add(ScenarioStep.of(phase, key + "-discovered",
                "discovery to author " + name + "'s components and consoles", 400,
                run -> { },
                run -> {
                    ScenarioShip ship = run.context().ship(name);
                    if (handle(run.context(), ship.key()).isEmpty()) {
                        return awaitReturn(run.context(), ship);
                    }
                    if (!missing(run.context(), name, fitted).isEmpty()) {
                        return StepOutcome.CONTINUE;
                    }
                    new ScenarioReadouts(run.context().systems()).frame(ship).ifPresent(ship::fitted);
                    keepOnlyHerExtent(run, name, shipyard);
                    letGoFinished(run.context(), unfinished);
                    return StepOutcome.DONE;
                },
                run -> unlessUnloaded(run, name, "still missing " + missing(run.context(), name, fitted)))
                .asStaging());
        return steps;
    }

    /**
     * Turns a ship that is still her plate so her bow faces {@code bow}, then waits until her own frame says she does,
     * within {@link SpawnOrientation#TOLERANCE_DEGREES} (Issue #315's spawn layout). Placed between her assembly and
     * her fitting, so the turn moves 49 plate blocks rather than a hull, and every block committed after it lands in
     * her own frame, bow along ship-local {@code +Z}, as every other build does.
     *
     * <p>A ship already facing south (yaw 0) is not turned; her orientation is still checked.
     *
     * @param phase setup or running
     * @param label the step's label
     * @param name the ship's scenario name
     * @param bow where her bow should point
     * @return the step
     */
    public static ScenarioStep turn(ScenarioLifecycle phase, String label, String name, BlockFacing bow) {
        double yaw = SpawnOrientation.yawDegrees(bow);
        Holder<Double> error = new Holder<>();
        return ScenarioStep.of(phase, label, "turn " + name + " so her bow faces " + bow.name().toLowerCase(
                java.util.Locale.ROOT), 200,
                run -> {
                    ScenarioContext ctx = run.context();
                    error.value = null;
                    if (yaw != 0.0 && !ctx.stage().turnShip(ctx.ship(name).key(), yaw)) {
                        throw new ScenarioException(name + " could not be turned to face " + bow
                                + ": the engine did not have her to turn");
                    }
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioShip ship = ctx.ship(name);
                    Optional<ShipHandle> handle = handle(ctx, ship.key());
                    if (handle.isEmpty()) {
                        return awaitReturn(ctx, ship);
                    }
                    var frame = ctx.systems().state().frameOf(handle.orElseThrow());
                    if (!frame.isAvailable()) {
                        return StepOutcome.CONTINUE;
                    }
                    error.value = SpawnOrientation.errorDegrees(
                            frame.orElseThrow().toWorld(dev.voidcraft.model.helm.FlightController.FORWARD), bow);
                    if (error.value > SpawnOrientation.TOLERANCE_DEGREES) {
                        return StepOutcome.CONTINUE;
                    }
                    run.note(String.format(java.util.Locale.ROOT, "%s faces %s, %.2f degrees off", name, bow,
                            error.value));
                    return StepOutcome.DONE;
                },
                run -> name + " never faced " + bow + (error.value == null ? " (no frame read)"
                        : String.format(java.util.Locale.ROOT, " (%.1f degrees off)", error.value))).asStaging();
    }

    /** Force-loads {@value #SHIPYARD_MARGIN} blocks round a plate's centre, until the hull in it is known. */
    private static void forceShipyard(ScenarioContext ctx, String name, BlockCell centre,
            Holder<ScenarioStage.ForcedChunks> shipyard, boolean inBackground) {
        int minX = centre.x() - SHIPYARD_MARGIN;
        int minZ = centre.z() - SHIPYARD_MARGIN;
        int maxX = centre.x() + SHIPYARD_MARGIN;
        int maxZ = centre.z() + SHIPYARD_MARGIN;
        shipyard.value = inBackground ? ctx.stage().forceLoadInBackground(ctx.dimension(), minX, minZ, maxX, maxZ)
                : ctx.stage().forceLoad(ctx.dimension(), minX, minZ, maxX, maxZ);
        ctx.resources().hold(name + " shipyard force-load", () -> {
            if (shipyard.value != null) {
                ctx.stage().release(shipyard.value);
                shipyard.value = null;
            }
        });
    }

    /**
     * Narrows a built ship's shipyard force-load from the margin she was built in to the chunks her blocks stand
     * in (task #54, ADR-0097 D3). The margin was room to build a blueprint of any size round her plate; a corvette
     * of twenty blocks kept 49 chunks ticking for it, and every forced chunk costs every server tick.
     */
    private static void keepOnlyHerExtent(ScenarioRun run, String name, Holder<ScenarioStage.ForcedChunks> shipyard) {
        ScenarioContext ctx = run.context();
        if (shipyard.value == null || keepWholeArena(run)) {
            return;
        }
        Optional<ShipHandle> handle = handle(ctx, ctx.ship(name).key());
        if (handle.isEmpty()) {
            return;
        }
        var extent = ctx.systems().blocks().extentOf(handle.orElseThrow());
        if (!extent.isAvailable()) {
            return;
        }
        BlockRegion blocks = extent.orElseThrow();
        int before = shipyard.value.chunks().size();
        // Released first, as the arena is: a stage forces only a chunk it does not already hold.
        ctx.stage().release(shipyard.value);
        shipyard.value = ctx.stage().forceLoad(ctx.dimension(), blocks.min().x(), blocks.min().z(), blocks.max().x(),
                blocks.max().z());
        run.note(name + " shipyard narrowed from " + before + " chunks to " + shipyard.value.chunks().size());
    }

    /**
     * {@link #keepOnlyHerExtent(ScenarioRun, String, Holder)} for a hull streamed into a {@link ChunkLoad}: the
     * {@value #STREAMED_SHIPYARD_MARGIN} blocks round her bounds were room to stream her into, and every one of their
     * chunks, forced, ticked every tick after she was built. Her own chunks are loaded already, so they are forced in
     * this tick.
     */
    private static void keepOnlyHerExtent(ScenarioRun run, String name, ChunkLoad shipyard) {
        ScenarioContext ctx = run.context();
        if (shipyard == null || keepWholeArena(run)) {
            return;
        }
        Optional<ShipHandle> handle = handle(ctx, ctx.ship(name).key());
        if (handle.isEmpty()) {
            return;
        }
        var extent = ctx.systems().blocks().extentOf(handle.orElseThrow());
        if (!extent.isAvailable()) {
            return;
        }
        BlockRegion blocks = extent.orElseThrow();
        int before = shipyard.narrowTo(ctx.stage(), ctx.dimension(), blocks.min().x(), blocks.min().z(),
                blocks.max().x(), blocks.max().z());
        run.note(name + " shipyard narrowed from " + before + " chunks to " + shipyard.chunks());
    }

    /**
     * The most block mutations a streamed build commits in one server tick, unless the server was
     * started with {@code -Dvoidcraft.scenario.buildMutationsPerTick=N}. One plan is always
     * committed whole, so a tick may run over by at most one plan.
     */
    static final int DEFAULT_BUILD_MUTATIONS_PER_TICK = 16_384;

    /** The most mutations one streamed plan carries: a plan is sections grouped up to this size. */
    static final int STREAMED_PLAN_MUTATIONS = 4_096;

    /** How long a streamed build may go without progress before it fails. */
    static final int STREAMED_STALL_TICKS = 600;

    /** Extra shipyard force-loaded around a streamed hull's own bounds. */
    static final int STREAMED_SHIPYARD_MARGIN = 16;

    /**
     * The most chunks a {@link ChunkLoad} forces in one tick. Each new chunk costs the world's chunk system about
     * 2 ms of the server thread to schedule (2,436 at once took 4.9 s live, task #54), so this keeps the tick that
     * forces them near 64 ms.
     */
    static final int CHUNKS_FORCED_PER_TICK = 32;

    /**
     * A box of chunks forced a strip a tick, in the background, and then waited on until every chunk under it has
     * loaded (task #54). Forcing thousands at once had stalled one server tick for seconds; this spreads the same
     * work over the ticks the step was going to wait through anyway.
     */
    static final class ChunkLoad {

        private final DimensionlessBox box;
        private final List<int[]> pending = new ArrayList<>();
        private final List<ScenarioStage.ForcedChunks> forced = new ArrayList<>();
        private final int total;
        private boolean loaded;
        private int loadedChunks;
        private boolean progressed;

        /**
         * @param minX lowest block x
         * @param minZ lowest block z
         * @param maxX highest block x
         * @param maxZ highest block z
         */
        ChunkLoad(int minX, int minZ, int maxX, int maxZ) {
            this.box = new DimensionlessBox(minX, minZ, maxX, maxZ);
            this.total = ((maxX >> 4) - (minX >> 4) + 1) * ((maxZ >> 4) - (minZ >> 4) + 1);
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                for (int cx = minX >> 4; cx <= maxX >> 4; cx += CHUNKS_FORCED_PER_TICK) {
                    int toX = Math.min(maxX >> 4, cx + CHUNKS_FORCED_PER_TICK - 1);
                    pending.add(new int[] {cx << 4, cz << 4, (toX << 4) + 15, (cz << 4) + 15});
                }
            }
        }

        /**
         * One tick's share: the next strip forced, or, once every strip is, a bounded share of this tick given to the
         * chunk system to finish the box ({@link ScenarioStage#finishLoading}) and whether it has loaded. Left to the
         * server's spare time, a busy server never finished one: the gallery's Tempest of 2026-12-28 waited 600 ticks
         * with 218 of her 228 shipyard chunks half made.
         *
         * <p>Whether the call moved the load on (a strip forced, or more of the box loaded than ever before) is
         * {@link #progressed()}, so a wait on it can measure ticks without progress and not ticks in all: how fast a
         * shipyard loads depends on the machine and on everything else the server is doing.
         *
         * @param stage the world
         * @param dimension where
         * @return true once every chunk is forced and loaded
         * @throws ScenarioStageException when the stage refuses a strip; the caller releases what was forced
         */
        boolean advance(ScenarioStage stage, DimensionKey dimension) {
            progressed = false;
            if (!pending.isEmpty()) {
                int[] strip = pending.get(0);
                forced.add(stage.forceLoadInBackground(dimension, strip[0], strip[1], strip[2], strip[3]));
                pending.remove(0);
                progressed = true;
                return false;
            }
            loaded = stage.finishLoading(dimension, box.minX(), box.minZ(), box.maxX(), box.maxZ());
            int now = loaded ? total : stage.loadedChunks(dimension, box.minX(), box.minZ(), box.maxX(), box.maxZ());
            if (now > loadedChunks) {
                loadedChunks = now;
                progressed = true;
            }
            return loaded;
        }

        /** @return whether the last {@link #advance} forced a strip or found more of the box loaded than before */
        boolean progressed() {
            return progressed;
        }

        /** @return what has been forced so far, for whoever keeps it */
        List<ScenarioStage.ForcedChunks> forced() {
            return List.copyOf(forced);
        }

        /** @return how many chunks this load forced that were not already forced */
        int chunks() {
            return forced.stream().mapToInt(slice -> slice.chunks().size()).sum();
        }

        /**
         * Un-forces everything this load forced and forces one box in its place, all in this tick, a strip of
         * {@value #CHUNKS_FORCED_PER_TICK} chunks a call (a stage forces no more than 512 at once): for chunks that are
         * loaded already, so in the background, which loads nothing. Released first, as {@code keepOnlyHerExtent}
         * does, because a stage forces only a chunk it does not already hold.
         *
         * @param stage the world
         * @param dimension where
         * @param minX lowest block x
         * @param minZ lowest block z
         * @param maxX highest block x
         * @param maxZ highest block z
         * @return how many chunks it forced before
         */
        int narrowTo(ScenarioStage stage, DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
            int before = chunks();
            release(stage);
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                for (int cx = minX >> 4; cx <= maxX >> 4; cx += CHUNKS_FORCED_PER_TICK) {
                    int toX = Math.min(maxX >> 4, cx + CHUNKS_FORCED_PER_TICK - 1);
                    forced.add(stage.forceLoadInBackground(dimension, cx << 4, cz << 4, (toX << 4) + 15,
                            (cz << 4) + 15));
                }
            }
            return before;
        }

        /**
         * Un-forces everything this load forced, and forces nothing more.
         *
         * @param stage the world
         */
        void release(ScenarioStage stage) {
            forced.forEach(stage::release);
            forced.clear();
            pending.clear();
        }

        @Override
        public String toString() {
            if (!pending.isEmpty()) {
                return pending.size() + " strips still to force";
            }
            return chunks() + " chunks forced, " + loadedChunks + " of " + total + " chunks loaded";
        }
    }

    /**
     * What a streamed ship's assembly is still waiting for, by the first of its three conditions not yet met: the
     * engine has not made her a Voidcraft ship, her construction has not been admitted, or her shipyard has not
     * loaded. Before Fault 3 every one of them read "has not become an active Voidcraft ship", which in the gallery of
     * 2026-12-28 hid a shipyard that never loaded behind a ship that was already active.
     */
    static String assemblyWait(ScenarioStage.PlateTicket ticket, ScenarioShip ship, ChunkLoad shipyard) {
        String engine = "engine ship " + (ticket == null ? "?" : ticket.engineShipId());
        if (ship == null) {
            return engine + " has not become an active Voidcraft ship";
        }
        if (shipyard == null) {
            return engine + " is " + ship + ", but her construction was not admitted";
        }
        return engine + " is " + ship + ", but her shipyard has not loaded (" + shipyard + ")";
    }

    /** A block rectangle, without the dimension a {@link ChunkLoad} is told each tick. */
    private record DimensionlessBox(int minX, int minZ, int maxX, int maxZ) {
    }

    /**
     * Assembles a ship on a plate and streams a {@link HullSource} into it a slab at a time, then
     * waits until discovery has authored what the hull promises.
     *
     * <p>{@link #ship} commits one plan in one tick and force-loads {@value #SHIPYARD_MARGIN}
     * blocks around the plate, which is right for a patrol hull and cannot hold a capital one: the
     * shipyard it needs is not resident, and a plan of hundreds of thousands of blocks would be one
     * tick of hundreds of thousands of block writes. Here the hull's whole shipyard footprint is
     * force-loaded a strip a tick in the background ({@link ChunkLoad}), and sections are committed in keel-up order
     * as plans of up to {@value #STREAMED_PLAN_MUTATIONS} blocks, at most
     * {@link #buildMutationsPerTick()} a tick. Every plan still commits whole or not at all, through
     * the same Ship API block commit damage and repair use, so discovery authors the ship from its
     * blocks exactly as it would a hand-built one. The fit and discovery watchdogs measure time
     * without progress ({@link StepOutcome#PROGRESS}), not time since the step began.
     *
     * @param phase setup or running
     * @param name the ship's scenario name
     * @param plate the world cell of the plate's centre
     * @param origin where the hull origin goes, from the assembled ship's plate centre
     * @param hull the blocks, which may depend on where the ship ended up
     * @param fitted what discovery must author
     * @return the steps
     */
    public static List<ScenarioStep> streamedShip(
            ScenarioLifecycle phase,
            String name,
            Function<ScenarioRun, BlockCell> plate,
            BiFunction<ScenarioRun, ScenarioShip, BlockCell> origin,
            BiFunction<ScenarioRun, ScenarioShip, HullSource> hull,
            Fitted fitted) {
        return streamedShip(phase, name, plate, origin, hull, run -> fitted);
    }

    /**
     * {@link #streamedShip(ScenarioLifecycle, String, Function, BiFunction, BiFunction, Fitted)}, for a
     * hull whose fitting is only known once the run has planned it.
     *
     * @param phase setup or running
     * @param name the ship's scenario name
     * @param plate the world cell of the plate's centre
     * @param origin where the hull origin goes, from the assembled ship's plate centre
     * @param hull the blocks, which may depend on where the ship ended up
     * @param fitted what discovery must author, asked for once the blocks are streamed
     * @return the steps
     */
    public static List<ScenarioStep> streamedShip(
            ScenarioLifecycle phase,
            String name,
            Function<ScenarioRun, BlockCell> plate,
            BiFunction<ScenarioRun, ScenarioShip, BlockCell> origin,
            BiFunction<ScenarioRun, ScenarioShip, HullSource> hull,
            Function<ScenarioRun, Fitted> fitted) {
        String key = ScenarioShip.keyOf(name);
        Holder<ScenarioStage.PlateTicket> ticket = new Holder<>();
        Holder<HullSource> source = new Holder<>();
        Holder<BlockCell> at = new Holder<>();
        StreamCursor cursor = new StreamCursor();
        Holder<ChunkLoad> shipyard = new Holder<>();
        Holder<ScenarioShip> assembledShip = new Holder<>();
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.of(phase, key + "-assemble", "Valkyrien Skies to assemble " + name
                + "'s plate and Voidcraft to discover it", STREAMED_STALL_TICKS,
                run -> {
                    ScenarioContext ctx = run.context();
                    BlockCell cell = plate.apply(run);
                    try {
                        ticket.value = ctx.stage().spawnPlate(ctx.dimension(), cell.x(), cell.y(), cell.z());
                    } catch (ScenarioStageException refused) {
                        throw new ScenarioException(name + ": " + refused.getMessage());
                    }
                    ScenarioStage.PlateTicket held = ticket.value;
                    ctx.resources().hold(name + " (engine ship " + held.engineShipId() + ")", () -> {
                        if (!ctx.stage().deleteShip(held)) {
                            throw new ScenarioStageException("still present after /vs delete @v[id="
                                    + held.engineShipId() + "]");
                        }
                    });
                },
                run -> {
                    ScenarioContext ctx = run.context();
                    // She is registered with the run once; the ticks her shipyard loads over use her as she is.
                    if (assembledShip.value == null) {
                        Optional<ScenarioShip> built = assembled(ctx, name, ticket.value);
                        if (built.isEmpty()) {
                            return StepOutcome.CONTINUE;
                        }
                        assembledShip.value = built.orElseThrow();
                        return StepOutcome.PROGRESS;
                    }
                    ScenarioShip ship = assembledShip.value;
                    if (shipyard.value == null) {
                        if (source.value == null) {
                            at.value = origin.apply(run, ship);
                            ship.hullOrigin(at.value);
                            source.value = hull.apply(run, ship);
                        }
                        Optional<ShipHandle> preparing = handle(ctx, ship.key());
                        if (preparing.isEmpty() || !ctx.systems().blocks().prepareConstruction(
                                preparing.orElseThrow(), source.value.blockCount())) {
                            return StepOutcome.CONTINUE;
                        }
                        BlockCell named = at.value;
                        source.value.rooms().forEach((cell, room) -> ctx.systems().rooms().name(ship.key(),
                                new BlockCell(named.x() + cell.x(), named.y() + cell.y(), named.z() + cell.z()),
                                room));
                        BlockRegion bounds = source.value.bounds();
                        // Her shipyard is forced a few chunks a tick and loaded in the background, and nothing is
                        // streamed into it until it has loaded (task #54: forced in one tick it stalled for 3.9 s).
                        ChunkLoad load = new ChunkLoad(
                                at.value.x() + bounds.min().x() - STREAMED_SHIPYARD_MARGIN,
                                at.value.z() + bounds.min().z() - STREAMED_SHIPYARD_MARGIN,
                                at.value.x() + bounds.max().x() + STREAMED_SHIPYARD_MARGIN,
                                at.value.z() + bounds.max().z() + STREAMED_SHIPYARD_MARGIN);
                        shipyard.value = load;
                        ctx.resources().hold(name + " shipyard force-load", () -> load.release(ctx.stage()));
                        // Task #54: held still while she is streamed in. Half built, her weight is wherever her
                        // sections have arrived, and on her drydock she can tip: live she slid 22 m and dropped 8,
                        // and in the owner's world her nacelles rose past the build limit. Her script lets her go
                        // once she is whole; a run stopped before then lets her go as it ends.
                        ShipKey held = ship.key();
                        ctx.stage().holdStill(held, true);
                        ctx.resources().hold(name + " held still", () -> ctx.stage().holdStill(held, false));
                        return StepOutcome.PROGRESS;
                    }
                    try {
                        // Judged by progress: each tick the shipyard forces a strip or loads more of itself starts
                        // the stall clock again, and only STREAMED_STALL_TICKS with neither fails her.
                        if (!shipyard.value.advance(ctx.stage(), ctx.dimension())) {
                            return shipyard.value.progressed() ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
                        }
                    } catch (ScenarioStageException refused) {
                        return StepOutcome.fail(name + "'s shipyard could not be kept loaded: " + refused.getMessage());
                    }
                    int chunks = shipyard.value.chunks();
                    cursor.start(source.value);
                    // Her rooms are given their air once she has arrived, not whenever the compartment
                    // topology happens to be clean mid-stream (Issue #279): a server that falls behind
                    // the stream would otherwise seed only the rooms enclosed so far, and every room
                    // closed after it would be vacuum behind doors the pressure interlock will not open.
                    ShipKey arriving = ship.key();
                    ctx.systems().atmosphere().holdArrival(arriving);
                    ctx.resources().hold(name + " atmosphere arrival hold",
                            () -> ctx.systems().atmosphere().arrived(arriving));
                    run.note(name + " assembled as " + ship + ", plate centre " + ship.plateCentre()
                            + "; streaming " + source.value.blockCount() + " blocks in "
                            + source.value.sections().size() + " sections, " + chunks + " shipyard chunks forced");
                    return StepOutcome.DONE;
                },
                run -> assemblyWait(ticket.value, assembledShip.value, shipyard.value)).asStaging());
        steps.add(new ScenarioStep(key + "-fit", "stream " + name + "'s blocks into her shipyard", phase,
                STREAMED_STALL_TICKS,
                run -> cursor.startTick = run.context().now().tick(),
                run -> {
                    ScenarioContext ctx = run.context();
                    ScenarioShip ship = ctx.ship(name);
                    Optional<ShipHandle> handle = handle(ctx, ship.key());
                    if (handle.isEmpty()) {
                        return awaitReturn(ctx, ship);
                    }
                    StepOutcome streamed = stream(run, name, handle.orElseThrow(), at.value, cursor,
                            tunedMutationsPerTick(run), false, tunedNanosPerTick(run));
                    if (!cursor.hasNext()) {
                        run.beat(name + " built: " + cursor.summary(ctx.now().tick()));
                    }
                    return streamed;
                },
                run -> "committed " + cursor.blocks + " of " + (source.value == null ? "?" : source.value.blockCount())
                        + " blocks; " + unlessUnloaded(run, name, "the next section's shipyard was never resident ("
                                + cursor.stalls + " waits)"),
                true));
        steps.add(new ScenarioStep(key + "-discovered", "discovery to author " + name + "'s components and consoles",
                phase, STREAMED_STALL_TICKS,
                run -> cursor.lastMissing = null,
                run -> {
                    ScenarioShip ship = run.context().ship(name);
                    if (handle(run.context(), ship.key()).isEmpty()) {
                        return awaitReturn(run.context(), ship);
                    }
                    List<String> missing = missing(run.context(), name, fitted.apply(run));
                    if (missing.isEmpty()) {
                        new ScenarioReadouts(run.context().systems()).frame(ship).ifPresent(ship::fitted);
                        // Every block is in and discovery has authored her: the next clean topology
                        // reconciles her whole, and every room she has gets its air at once.
                        run.context().systems().atmosphere().arrived(ship.key());
                        keepOnlyHerExtent(run, name, shipyard.value);
                        return StepOutcome.DONE;
                    }
                    String summary = String.join(", ", missing);
                    if (!summary.equals(cursor.lastMissing)) {
                        cursor.lastMissing = summary;
                        return StepOutcome.PROGRESS;
                    }
                    return StepOutcome.CONTINUE;
                },
                run -> unlessUnloaded(run, name, "still missing " + missing(run.context(), name, fitted.apply(run))),
                true));
        return steps;
    }

    /**
     * One tick's share of a hull that is built over several: plans of whole sections, keel up, each committed whole or
     * not at all. A plan whose shipyard is not resident is tried again next tick, so no block is skipped.
     *
     * @param run the run
     * @param name the ship's scenario name
     * @param ship the ship
     * @param at where the hull's origin is
     * @param cursor how far the build has come
     * @param perTick how many blocks a tick may commit
     * @param exactly whether that is never passed, for which a section is split if it has to be; if not, the last plan
     *     of a tick may run over it
     * @param nanosPerTick how long the tick may spend here before it leaves its next plan to the next tick, or zero for
     *     no time budget; at least one plan goes in every tick. Only for a build that is not {@code exactly}: there
     *     a plan's size depends on nothing but the cursor, so a time budget changes how many plans go in a tick and
     *     never which blocks a plan holds or their order
     * @return done once every block is in
     */
    private static StepOutcome stream(ScenarioRun run, String name, ShipHandle ship, BlockCell at, StreamCursor cursor,
            int perTick, boolean exactly, long nanosPerTick) {
        ScenarioContext ctx = run.context();
        int committedThisTick = 0;
        ScenarioStage clock = ctx.stage();
        long tickStarted = nanosPerTick == 0 ? 0L : clock.nanoTime();
        while (committedThisTick < perTick && cursor.hasNext()
                && (committedThisTick == 0 || nanosPerTick == 0 || clock.nanoTime() - tickStarted < nanosPerTick)) {
            List<BlockMutation> mutations = cursor.peekPlan(at, exactly
                    ? Math.min(STREAMED_PLAN_MUTATIONS, perTick - committedThisTick) : STREAMED_PLAN_MUTATIONS);
            long started = System.nanoTime();
            var committed = ctx.systems().blocks().commit(new BlockMutationPlan(
                    ship, new PlanId(PLAN_ID - ctx.runNumber()), mutations));
            long nanos = System.nanoTime() - started;
            if (!committed.isAvailable()) {
                FaultCode code = committed.fault().orElseThrow().code();
                if (code == FaultCode.REGION_NOT_RESIDENT) {
                    cursor.stalls++;
                    break;
                }
                return StepOutcome.fail(name + "'s blocks were refused: " + code + " at section "
                        + cursor.currentSection());
            }
            cursor.accept(mutations.size(), nanos);
            committedThisTick += mutations.size();
        }
        if (!cursor.hasNext()) {
            return StepOutcome.DONE;
        }
        return committedThisTick > 0 ? StepOutcome.PROGRESS : StepOutcome.CONTINUE;
    }

    /** How many blocks of a hull {@link #ship} may commit in one tick, or empty when it commits her whole. */
    private static OptionalInt hullBlocksPerTick(ScenarioRun run) {
        OptionalInt asked = run.definition().hullBlocksPerTick();
        return asked.isEmpty() ? asked
                : OptionalInt.of(Math.max(1, Math.min(asked.getAsInt(), tunedMutationsPerTick(run))));
    }

    /** The server's time budget for a streamed hull's tick, or none (zero) on a stage without server tuning. */
    private static long tunedNanosPerTick(ScenarioRun run) {
        return run.context().stage().buildTuning().map(ScenarioStage.BuildTuning::nanosPerTick).orElse(0L);
    }

    private static int tunedMutationsPerTick(ScenarioRun run) {
        return run.context().stage().buildTuning().map(ScenarioStage.BuildTuning::mutationsPerTick)
                .orElseGet(ScenarioBuild::buildMutationsPerTick);
    }

    /**
     * Holds a ship still, and her rooms' first air back, while only some of her blocks are in: half built she can tip,
     * and a room closed after the others were given their air would be a vacuum. A run that ends first undoes both.
     */
    private static void holdUnfinished(ScenarioContext ctx, String name, ShipKey ship, Holder<ShipKey> unfinished) {
        unfinished.value = ship;
        ctx.stage().holdStill(ship, true);
        ctx.systems().atmosphere().holdArrival(ship);
        ctx.resources().hold(name + " held still while unfinished", () -> letGoFinished(ctx, unfinished));
    }

    /** Undoes {@link #holdUnfinished} once; a ship committed whole was never held, and is left alone. */
    private static void letGoFinished(ScenarioContext ctx, Holder<ShipKey> unfinished) {
        ShipKey ship = unfinished.value;
        if (ship == null) {
            return;
        }
        unfinished.value = null;
        ctx.systems().atmosphere().arrived(ship);
        ctx.stage().holdStill(ship, false);
    }

    private static boolean keepWholeArena(ScenarioRun run) {
        return run.context().stage().buildTuning().map(ScenarioStage.BuildTuning::keepWholeArena)
                .orElseGet(() -> Boolean.getBoolean(KEEP_WHOLE_ARENA_PROPERTY));
    }

    /**
     * The per-tick mutation budget of a streamed build: {@value #DEFAULT_BUILD_MUTATIONS_PER_TICK}, or
     * {@code -Dvoidcraft.scenario.buildMutationsPerTick} when it is a positive number.
     *
     * @return the budget
     */
    static int buildMutationsPerTick() {
        String configured = System.getProperty("voidcraft.scenario.buildMutationsPerTick");
        if (configured != null) {
            try {
                int value = Integer.parseInt(configured.trim());
                if (value > 0) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
                // Fall through to the default: a typo must not make a build unbounded.
            }
        }
        return DEFAULT_BUILD_MUTATIONS_PER_TICK;
    }

    /**
     * The ship a plate became, once the engine has assembled it and Voidcraft has made it active:
     * named, recorded on the context, and with its plate centre known.
     */
    private static Optional<ScenarioShip> assembled(
            ScenarioContext ctx, String name, ScenarioStage.PlateTicket ticket) {
        Optional<ShipKey> discovered = ctx.stage().shipOf(ticket);
        if (discovered.isEmpty()) {
            return Optional.empty();
        }
        ShipKey ship = discovered.orElseThrow();
        Optional<ShipHandle> handle = handle(ctx, ship);
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        var extent = ctx.systems().blocks().extentOf(handle.orElseThrow());
        if (!extent.isAvailable()) {
            return Optional.empty();
        }
        BlockRegion plateExtent = extent.orElseThrow();
        BlockCell centre = new BlockCell(plateExtent.min().x() + (plateExtent.max().x() - plateExtent.min().x()) / 2,
                plateExtent.min().y(),
                plateExtent.min().z() + (plateExtent.max().z() - plateExtent.min().z()) / 2);
        ScenarioShip built = new ScenarioShip(name, ship, centre);
        dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost.created(ship,
                dev.voidcraft.domain.ownership.ShipOrigin.SYSTEM);
        built.ticket(ticket);
        ctx.addShip(built);
        ctx.stage().nameShip(ship, "voidcraft-" + ctx.scope() + "-" + ScenarioShip.keyOf(name));
        return Optional.of(built);
    }

    /** Where a streamed build has got to, and what its commits cost. */
    static final class StreamCursor {
        private List<HullSource.SectionKey> sections = List.of();
        private HullSource source;
        private int next;
        /** How many blocks of the next section are in already, when a plan ended inside it. */
        private int within;
        private int planSections;
        private int planWithin;
        /** The last section a plan generated, by index and origin, kept because the next plan starts with it. */
        private int keptIndex = -1;
        private BlockCell keptOrigin;
        private List<BlockMutation> keptSection = List.of();
        private final List<Long> commitNanos = new ArrayList<>();
        long blocks;
        int plans;
        int stalls;
        long startTick;
        String lastMissing;

        void start(HullSource hull) {
            source = hull;
            sections = hull.sections();
            next = 0;
            within = 0;
            planSections = 0;
            planWithin = 0;
            keptIndex = -1;
            keptOrigin = null;
            keptSection = List.of();
            blocks = 0;
            plans = 0;
            stalls = 0;
            commitNanos.clear();
        }

        boolean hasNext() {
            return next < sections.size();
        }

        HullSource.SectionKey currentSection() {
            return next < sections.size() ? sections.get(next) : null;
        }

        /**
         * The next plan's mutations: whole sections from the cursor until the plan would pass {@code limit} blocks. A
         * section that is over the limit by itself is taken in parts; at {@value #STREAMED_PLAN_MUTATIONS}, all a
         * section can hold, none is. Not consumed until {@link #accept}. The last section generated is kept: a plan
         * that stops before it, or inside it, leaves it for the next plan, which then does not generate it again.
         */
        List<BlockMutation> peekPlan(BlockCell origin, int limit) {
            List<BlockMutation> mutations = new ArrayList<>();
            int taken = 0;
            int index = next;
            while (index < sections.size()) {
                List<BlockMutation> section = index == keptIndex && origin.equals(keptOrigin)
                        ? keptSection : generate(index, origin);
                List<BlockMutation> left = index == next ? section.subList(within, section.size()) : section;
                if (taken > 0 && mutations.size() + left.size() > limit) {
                    break;
                }
                if (left.size() > limit) {
                    planSections = 0;
                    planWithin = within + limit;
                    return List.copyOf(left.subList(0, limit));
                }
                mutations.addAll(left);
                taken++;
                index++;
            }
            planSections = taken;
            planWithin = 0;
            return mutations;
        }

        private List<BlockMutation> generate(int index, BlockCell origin) {
            List<BlockMutation> section = new ArrayList<>();
            source.fillSection(sections.get(index), new HullSource.Sink() {
                @Override
                public void place(int x, int y, int z, BlockTypeId type, Optional<BlockFacing> facing) {
                    place(x, y, z, type, facing, BlockProperties.NONE);
                }

                @Override
                public void place(int x, int y, int z, BlockTypeId type, Optional<BlockFacing> facing,
                        BlockProperties properties) {
                    section.add(new BlockMutation.SetBlock(
                            new BlockCell(origin.x() + x, origin.y() + y, origin.z() + z), type, facing,
                            properties));
                }
            });
            keptIndex = index;
            keptOrigin = origin;
            keptSection = section;
            return section;
        }

        void accept(int mutations, long nanos) {
            next += planSections;
            within = planWithin;
            planSections = 0;
            blocks += mutations;
            plans++;
            commitNanos.add(nanos);
        }

        String summary(long nowTick) {
            List<Long> sorted = new ArrayList<>(commitNanos);
            java.util.Collections.sort(sorted);
            return String.format(Locale.ROOT,
                    "%d blocks in %d plans over %d ticks; commit ms per plan p50 %.1f, p95 %.1f, max %.1f;"
                            + " %d residency waits",
                    blocks, plans, nowTick - startTick, percentile(sorted, 0.50) / 1e6,
                    percentile(sorted, 0.95) / 1e6, sorted.isEmpty() ? 0.0 : sorted.get(sorted.size() - 1) / 1e6,
                    stalls);
        }

        private static double percentile(List<Long> sorted, double p) {
            if (sorted.isEmpty()) {
                return 0.0;
            }
            int index = (int) Math.min(sorted.size() - 1, Math.max(0, Math.ceil(p * sorted.size()) - 1));
            return sorted.get(index);
        }
    }

    /**
     * What a ship still lacks against what its blueprint promised.
     *
     * @param ctx the context
     * @param name the ship
     * @param fitted the promise
     * @return one entry per shortfall
     */
    static List<String> missing(ScenarioContext ctx, String name, Fitted fitted) {
        ScenarioShip ship = ctx.ship(name);
        List<String> missing = new ArrayList<>();
        // One pass over the ship's records, not one per type: a capital hull holds tens of thousands.
        Map<ComponentTypeId, Integer> live = new java.util.HashMap<>();
        for (var record : ctx.systems().registry().recordsOf(ship.key())) {
            if (record.operatingState() != dev.voidcraft.model.component.ComponentOperatingState.DESTROYED
                    && fitted.components().containsKey(record.typeId())) {
                live.merge(record.typeId(), 1, Integer::sum);
            }
        }
        for (Map.Entry<ComponentTypeId, Integer> wanted : fitted.components().entrySet()) {
            int have = live.getOrDefault(wanted.getKey(), 0);
            if (have < wanted.getValue()) {
                missing.add(wanted.getKey() + " " + have + "/" + wanted.getValue());
            }
        }
        for (StationRole role : fitted.stations()) {
            if (ctx.systems().stations().stationsOf(ship.key(), role).isEmpty()) {
                missing.add(role.path() + " console unbound");
            }
        }
        return missing;
    }

    /**
     * Builds a {@link Fitted} from pairs.
     *
     * @param stations the console roles
     * @param counts type, count, type, count, ...
     * @return the promise
     */
    public static Fitted fitted(List<StationRole> stations, Object... counts) {
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>();
        for (int i = 0; i < counts.length; i += 2) {
            components.put((ComponentTypeId) counts[i], (Integer) counts[i + 1]);
        }
        return new Fitted(components, stations);
    }

    private static Optional<ShipHandle> handle(ScenarioContext ctx, ShipKey ship) {
        var resolved = ctx.systems().directory().resolve(ship);
        return resolved.isAvailable() ? Optional.of(resolved.orElseThrow()) : Optional.empty();
    }

    /**
     * What a step answers while the ship it is building is not in the loaded world. One that only unloaded comes back
     * and is waited for. One the physics engine no longer has, as after {@code /vs delete}, never does, and the run
     * fails at once. The directory holds both as suspended, for hours, so the engine is asked (Issue #473).
     */
    private static StepOutcome awaitReturn(ScenarioContext ctx, ScenarioShip ship) {
        boolean lost = ship.ticket().filter(ticket -> ctx.stage().shipyardOf(ticket).isEmpty()).isPresent();
        return lost ? StepOutcome.fail(ship.name() + " was lost while she was being built") : StepOutcome.CONTINUE;
    }

    /** Why a build step timed out: its ship is not loaded, or else what the step itself was waiting for. */
    private static String unlessUnloaded(ScenarioRun run, String name, String otherwise) {
        return handle(run.context(), run.context().ship(name).key()).isEmpty() ? name + " is not loaded" : otherwise;
    }

    /** A mutable cell a step's enter and poll share. */
    static final class Holder<T> {
        T value;
    }

    /**
     * Requires a value.
     *
     * @param value the value
     * @param what what it is
     * @param <T> its type
     * @return the value
     */
    static <T> T require(T value, String what) {
        return Objects.requireNonNull(value, what);
    }
}
