package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * ADR-0187's scenario, {@code /voidcraftdev scenario chase}: a slipstream chase that runs by itself. In open space off
 * Sol the Kestrel, an Endeavour, goes to warp for Alpha Centauri at warp factor 1; the player is on the bridge of the
 * Endeavour behind her, among the chasers (one to five, two by default: {@code scenario chase 4}). As soon as their
 * warp scanners read her forming field, each chaser's Helm orders SLIPSTREAM on her (the order a crew presses: it plans
 * the route to the end of her lane and arms the drive), they charge, and they go after her together once she is under
 * way.
 * At their own top factor they come up on her, and break into her bubble as one group, each on her own side; then they
 * ride her field to Alpha Centauri and come out with her. Nobody has a page to find.
 *
 * <p>{@code scenario chase-quarry} is the same chase from the Kestrel's bridge: the player is aboard the ship that is
 * chased and sees the wall give from inside her. {@code scenario transwarp-chase} and {@code riptide-chase} (each with
 * its {@code -quarry} form) go by Transwarp and Riptide: every ship goes the same way.
 *
 * <p>The hulls are the warp scenarios' own Endeavours. Each chaser carries a capital warp scanner in place of her
 * standard one, the one change to her: a standard scanner reads no lane, and SLIPSTREAM needs the lane (ADR-0186 B6).
 * Light coils and light drive cores reach warp factor 3, so the Kestrel is set to factor 1 and the chasers fly their
 * top; on Warp a chaser counts one higher (ADR-0187: "your warp has to be higher than theirs").
 *
 * <p>The scenario gives the orders a crew would, through the same station commands ({@link WarpScenario.Orders}); the
 * production drive and the chase decide what happens. One start is one chase.
 */
public final class ChaseScenario implements ScenarioDefinition {

    /** The ship chased. */
    static final String QUARRY = "Kestrel";
    /** How many chasers: the number after the scenario's name. */
    static final ScenarioSize SIZE = new ScenarioSize("chasers", 1, 5, 2);
    /** The factor the Kestrel is set to: slow enough that any of the chasers' factors catches her. */
    static final int QUARRY_FACTOR = 1;
    /** How far ahead of the chasers' front rank she is built, metres. */
    static final int LEAD_METRES = 150;
    /** Each chaser's side, in turn: the player's own breaks in behind her. */
    static final List<String> SIDES = List.of("behind", "above", "below");
    /** How long the running step lasts before it renews itself. */
    private static final int HOLD_TICKS = 5_000;
    /** What the player is told when it is over. */
    static final String AGAIN = "The ships are yours now, and none will go again by itself. To chase again, start the"
            + " scenario again.";

    private final boolean aboardQuarry;
    private final Warp.Kind kind;
    private final WarpScenario.Orders orders;

    /**
     * @param aboardQuarry whether the player is aboard the Kestrel rather than the chasers' lead
     * @param kind how every ship goes to warp
     * @param orders how the ships are ordered
     */
    public ChaseScenario(boolean aboardQuarry, Warp.Kind kind, WarpScenario.Orders orders) {
        this.aboardQuarry = aboardQuarry;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.orders = Objects.requireNonNull(orders, "orders");
    }

    @Override
    public String id() {
        return (kind == Warp.Kind.NORMAL ? "" : kind.name().toLowerCase(Locale.ROOT) + "-") + "chase"
                + (aboardQuarry ? "-quarry" : "");
    }

    @Override
    public String title() {
        return "SLIPSTREAM CHASE" + (kind == Warp.Kind.NORMAL ? "" : " BY " + kind.name()) + (aboardQuarry
                ? ", ABOARD THE " + QUARRY.toUpperCase(Locale.ROOT) : "");
    }

    @Override
    public String summary() {
        return aboardQuarry
                ? "the " + QUARRY + "'s bridge: she goes to warp, and the chasers come after her and break into her"
                        + " bubble by themselves"
                : "the Endeavour's bridge behind the " + QUARRY + ": she goes to warp, and you and the others go after"
                        + " her and break into her bubble by yourselves";
    }

    @Override
    public Optional<ScenarioSize> size() {
        return Optional.of(SIZE);
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-16, 16, -24, 36, 26);
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        int minX = 0;
        int maxX = 0;
        int minZ = 0;
        int maxZ = 0;
        for (BlockCell place : places(run.context().size())) {
            minX = Math.min(minX, place.x());
            maxX = Math.max(maxX, place.x());
            minZ = Math.min(minZ, place.z());
            maxZ = Math.max(maxZ, place.z());
        }
        return new ArenaPlan(minX - 16, maxX + 16, minZ - 24, maxZ + 36, 26 + 2 * (int) WarpFormation.RISE);
    }

    @Override
    public boolean guardsArena() {
        return false;
    }

    /** They can only go to warp in space, so they are built there wherever the player stands. */
    @Override
    public ScenarioStartRequest settle(ScenarioStartRequest request) {
        BlockCell centre = WarpScenario.CENTRE;
        return new ScenarioStartRequest(SpaceDimension.KEY, new WorldPoint(centre.x() + 0.5, centre.y(),
                centre.z() + 0.5), 0, request.player(), request.size(), request.ship(), request.cast());
    }

    /**
     * Where each ship is built, as an offset from the lead chaser's: the chasers in the warp formation, laid out from
     * the lane's heading, and the Kestrel ahead of their front rank on it. The Kestrel is last.
     *
     * @param chasers how many chasers
     * @return the chasers' places in order, then hers
     */
    List<BlockCell> places(int chasers) {
        int count = Math.max(SIZE.min(), Math.min(SIZE.max(), chasers));
        WorldVector lane = orders.lane(WarpScenario.ORIGIN, WarpScenario.DESTINATION).orElse(new WorldVector(0, 0, 1));
        List<BlockCell> places = new ArrayList<>();
        places.add(new BlockCell(0, 0, 0));
        for (int i = 1; i < count; i++) {
            places.add(WarpFormation.cell(i, lane.x(), lane.z()));
        }
        double ahead = WarpFormation.AHEAD * (count / 2) + LEAD_METRES;
        places.add(new BlockCell((int) Math.round(lane.x() * ahead), 0, (int) Math.round(lane.z() * ahead)));
        return List.copyOf(places);
    }

    /**
     * A chaser: the Endeavour, block for block, with a capital warp scanner in place of her standard one, so that she
     * reads the lane SLIPSTREAM needs.
     *
     * @return her blocks
     */
    static Blueprint chaserBlueprint() {
        return EndeavourHull.blueprint().set(EndeavourHull.WARP_SCANNER_CELL,
                GradedBlocks.variant(WarpScannerTypes.WARP_SCANNER_BLOCK, ComponentGrade.CAPITAL), BlockFacing.SOUTH);
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        List<BlockCell> places = places(run.context().size());
        int chasers = places.size() - 1;
        List<CrewedShip> ships = new ArrayList<>();
        List<BlockRegion> footprints = new ArrayList<>();
        for (int i = 0; i < places.size(); i++) {
            ships.add(new CrewedShip(i == chasers ? QUARRY : WarpScenario.shipName(i)));
            BlockCell at = places.get(i);
            footprints.add(BlockRegion.between(WarpScenario.FOOTPRINT.min().offset(at.x(), at.y(), at.z()),
                    WarpScenario.FOOTPRINT.max().offset(at.x(), at.y(), at.z())));
        }
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.openSpaceArena(SpaceDimension.KEY, WarpScenario.CENTRE, arena(run), footprints));
        // The Kestrel first, so she is ready to go while the chasers are built; then the chasers, one after another.
        BlockCell hers = places.get(chasers);
        steps.addAll(SandboxScenario.endeavour(ships.get(chasers), ScenarioShip.keyOf(QUARRY), hers.x(), hers.y(),
                hers.z(), BlockFacing.SOUTH, false, EndeavourHull.blueprint(), SandboxScenario.fitted(),
                PresetDroneBays.ENDEAVOUR));
        for (int i = 0; i < chasers; i++) {
            BlockCell at = places.get(i);
            steps.addAll(SandboxScenario.endeavour(ships.get(i), i == 0 ? "" : ScenarioShip.keyOf(ships.get(i).name()),
                    at.x(), at.y(), at.z(), BlockFacing.SOUTH, false, chaserBlueprint(), SandboxScenario.fitted(),
                    PresetDroneBays.ENDEAVOUR));
        }
        steps.add(ScenarioBuild.releaseSpawns());
        List<String> names = new ArrayList<>();
        for (int i = 0; i < chasers; i++) {
            names.add(ships.get(i).name());
        }
        Hunt hunt = new Hunt(orders, kind, aboardQuarry, names);
        CrewedShip player = aboardQuarry ? ships.get(chasers) : ships.get(0);
        steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "aboard", "bring the player aboard",
                r -> bring(r, player, hunt.opening())));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "chase", "the chase", HOLD_TICKS + 1, r -> { }, r -> {
            List<ShipKey> keys = new ArrayList<>();
            for (int i = 0; i < chasers; i++) {
                keys.add(ships.get(i).ship(r.context()).key());
            }
            hunt.tick(ships.get(chasers).ship(r.context()).key(), keys, r.elapsedTicks(), r::beat, r::note);
            return r.stepElapsedTicks() >= HOLD_TICKS ? StepOutcome.goTo("chase") : StepOutcome.CONTINUE;
        }, r -> "the chase runs by itself; /voidcraftdev scenario stop takes the ships away"));
        return steps;
    }

    /** Puts the player on the bridge of the ship they ride, facing her bow, and tells them what comes. */
    private static void bring(ScenarioRun run, CrewedShip aboard, String line) {
        ScenarioContext ctx = run.context();
        if (ctx.request().player().isEmpty()) {
            run.note("no player to bring aboard: the chase runs by itself");
            return;
        }
        UUID player = ctx.request().player().orElseThrow();
        ScenarioShip ship = aboard.ship(ctx);
        ScenarioReadouts readouts = new ScenarioReadouts(ctx.systems());
        WorldPoint stand = readouts.world(ship, ship.local(EndeavourHull.BRIDGE_STANDING)).orElseThrow(
                () -> new ScenarioException(ship.name() + " has no readable frame"));
        WorldPoint bow = readouts.world(ship, ship.local(EndeavourHull.BRIDGE_STANDING.offset(0, 1, 60))).orElseThrow(
                () -> new ScenarioException(ship.name() + " has no readable frame"));
        WorldPoint feet = new WorldPoint(stand.x(), stand.y() - 0.5, stand.z());
        ScenarioStage.ObserverSnapshot before = ctx.stage().boardPlayerAcross(player, SpaceDimension.KEY, feet, bow)
                .orElseThrow(() -> new ScenarioException("the player has left"));
        ctx.resources().hold("the player, brought aboard", () -> {
            if (!ctx.stage().returnPlayerAcross(before)) {
                throw new ScenarioStageException("the player is offline; they will be put back where they started"
                        + " when they rejoin");
            }
        });
        run.beat(line);
    }

    /**
     * One run's chase, without the world: the Kestrel's one warp, the chasers' SLIPSTREAM orders and their one warp
     * together, and what the player is told. Each ship's orders go through her own {@link WarpScenario.Leg}, so its
     * limits hold: an order is given again no sooner than a few seconds later, at most ten times, and one whose
     * checklist holds her is waited for. Pure, but for the orders given.
     */
    static final class Hunt {
        /** The longest the first chaser ready waits for the others, ticks: half a minute. */
        static final int WAIT_TICKS = WarpAutopilot.HOLD_TICKS;

        private final WarpScenario.Orders orders;
        private final boolean aboardQuarry;
        private final List<String> names;
        private final WarpScenario.Leg quarry;
        private final List<WarpScenario.Leg> legs = new ArrayList<>();
        /** Each chaser's handle for the Kestrel, once her scanner has read her. */
        private final Map<Integer, Integer> handles = new HashMap<>();
        /** The chasers left behind before the others went, and why. */
        private final Map<Integer, String> stayed = new LinkedHashMap<>();
        private final Set<Integer> went = new LinkedHashSet<>();
        private final Set<Integer> done = new LinkedHashSet<>();
        private final Map<Integer, Warp.ChaseJoin> was = new HashMap<>();
        private final Set<Integer> in = new LinkedHashSet<>();
        private final Map<Integer, String> failed = new LinkedHashMap<>();
        private boolean factored;
        private boolean readTold;
        private boolean sent;
        private boolean breakingTold;
        private boolean inTold;
        private long firstPoised = -1;
        private boolean over;

        /**
         * @param orders how each ship is ordered
         * @param kind how every ship goes
         * @param aboardQuarry whether the player rides the Kestrel
         * @param names each chaser's name, the lead's first
         */
        Hunt(WarpScenario.Orders orders, Warp.Kind kind, boolean aboardQuarry, List<String> names) {
            this.orders = Objects.requireNonNull(orders, "orders");
            this.aboardQuarry = aboardQuarry;
            this.names = List.copyOf(names);
            this.quarry = new WarpScenario.Leg(orders, true, kind);
            for (int i = 0; i < names.size(); i++) {
                int index = i;
                WarpScenario.Leg leg = new WarpScenario.Leg(orders, true, kind, ship -> orders.drive(ship.value()
                        + " slipstream " + handles.get(index) + " " + SIDES.get(index % SIDES.size())));
                leg.holdForTheOthers(true);
                legs.add(leg);
            }
        }

        /** @return what the player is told when they are brought aboard */
        String opening() {
            int count = names.size();
            String them = count == 1 ? "one ship comes" : count + " ships come";
            return aboardQuarry
                    ? "You have the " + QUARRY + "'s bridge. She is going to warp for " + WarpScenario.Leg.FAR
                            + " by herself, and " + them + " after her. Stay aboard: when they break into her"
                            + " bubble, you see her wall give from inside."
                    : "You have the Endeavour's bridge, behind the " + QUARRY + ". She is going to warp for "
                            + WarpScenario.Leg.FAR + "; when your warp scanner reads her field, your Helm orders"
                            + " SLIPSTREAM on her, and " + (count == 1 ? "you go" : "all " + count + " of you go")
                            + " after her and break into her bubble. It all runs by itself.";
        }

        /**
         * One look at every ship, once a tick.
         *
         * @param kestrel the Kestrel's key
         * @param chasers each chaser's key, in the order of the names
         * @param now the run's clock, ticks
         * @param beat what the player is told in chat
         * @param note what only the log is told
         */
        void tick(ShipKey kestrel, List<ShipKey> chasers, long now, Consumer<String> beat, Consumer<String> note) {
            if (over) {
                return;
            }
            if (!factored) {
                // By itself on its tick: a second order to her Helm in the same tick would take its place.
                factored = true;
                note.accept(QUARRY + ": factor: " + String.join(" / ", orders.drive(kestrel.value() + " factor "
                        + QUARRY_FACTOR)));
                return;
            }
            Warp.Progress hers = orders.progress(kestrel);
            WarpAutopilot.News herNews = quarry.tick(kestrel, hers, now, line -> { },
                    line -> note.accept(QUARRY + ": " + line));
            if (!sent && (herNews == WarpAutopilot.News.CALLED_OFF || herNews == WarpAutopilot.News.GAVE_UP)) {
                over = true;
                beat.accept("The " + QUARRY + " never went to warp (" + (herNews == WarpAutopilot.News.GAVE_UP
                        ? lower(quarry.gaveUp(hers)) : "her warp was called off") + "), so there is nobody to chase. "
                        + AGAIN);
                return;
            }
            for (int i = 0; i < legs.size(); i++) {
                if (stayed.containsKey(i) || done.contains(i)) {
                    continue;
                }
                if (!handles.containsKey(i) && !read(i, kestrel, chasers.get(i), hers, beat, note)) {
                    continue;
                }
                int index = i;
                Warp.Progress progress = orders.progress(chasers.get(i));
                WarpAutopilot.News news = legs.get(i).tick(chasers.get(i), progress, now, line -> { },
                        line -> note.accept(names.get(index) + ": " + line));
                if (!went.contains(i)) {
                    if (news == WarpAutopilot.News.GAVE_UP || news == WarpAutopilot.News.CALLED_OFF) {
                        stay(i, news == WarpAutopilot.News.GAVE_UP ? lower(legs.get(i).gaveUp(progress))
                                : "her warp was called off", beat);
                    } else if (progress.state().inWarp()) {
                        // Somebody sent her by hand: she is not waited for.
                        went.add(i);
                    }
                } else if (legs.get(i).over()) {
                    done.add(i);
                }
            }
            if (!sent) {
                send(hers, chasers, now, beat, note);
            }
            if (sent) {
                news(chasers, beat);
            }
            if (sent && quarry.over() && done.containsAll(went)) {
                over = true;
                beat.accept(ending(hers));
            }
        }

        /** Whether chaser {@code i}'s scanner has read the Kestrel; while it cannot any more, she stays behind. */
        private boolean read(int i, ShipKey kestrel, ShipKey chaser, Warp.Progress hers, Consumer<String> beat,
                Consumer<String> note) {
            OptionalInt handle = orders.scanHandle(chaser, kestrel);
            if (handle.isPresent()) {
                handles.put(i, handle.getAsInt());
                note.accept(names.get(i) + ": her warp scanner reads the " + QUARRY + "'s field as handle "
                        + handle.getAsInt() + "; SLIPSTREAM " + SIDES.get(i % SIDES.size()));
                if (!readTold) {
                    readTold = true;
                    beat.accept(aboardQuarry ? "Their warp scanners have read her field: they order SLIPSTREAM on her."
                            : "Your warp scanner reads the " + QUARRY + "'s field, bound for " + WarpScenario.Leg.FAR
                                    + ": your Helm orders SLIPSTREAM behind her.");
                }
                return true;
            }
            if (hers.state().inWarp() || quarry.over()) {
                // Her field formed and went, and this scanner never read it: there is nothing to pursue.
                stay(i, "her warp scanner never read the " + QUARRY + "'s field", beat);
            }
            return false;
        }

        private void stay(int i, String why, Consumer<String> beat) {
            stayed.put(i, why);
            beat.accept(names.get(i) + " stays behind: " + why + ".");
        }

        /** Before they have gone: sends them together once she is on her way and every one still in it is poised. */
        private void send(Warp.Progress hers, List<ShipKey> chasers, long now, Consumer<String> beat,
                Consumer<String> note) {
            List<Integer> running = new ArrayList<>();
            List<Integer> poised = new ArrayList<>();
            for (int i = 0; i < legs.size(); i++) {
                if (!stayed.containsKey(i) && !went.contains(i)) {
                    running.add(i);
                    if (legs.get(i).poised()) {
                        poised.add(i);
                    }
                }
            }
            if (running.isEmpty()) {
                sent = true;
                return;
            }
            if (!poised.isEmpty() && firstPoised < 0) {
                firstPoised = now;
            }
            // A chaser who went before her would be ahead of her, and could never come up on her.
            boolean sheIsGoing = hers.state() == Warp.State.ENGAGING || hers.state() == Warp.State.TRANSIT;
            boolean all = poised.size() == running.size();
            if (!sheIsGoing || poised.isEmpty() || !all && now - firstPoised < WAIT_TICKS) {
                return;
            }
            for (int i : running) {
                if (!poised.contains(i)) {
                    legs.get(i).standDown(chasers.get(i), line -> note.accept(names.get(i) + ": " + line));
                    stay(i, "her drive was still not ready when the others went", beat);
                }
            }
            went.addAll(poised);
            sent = true;
            beat.accept(aboardQuarry
                    ? (poised.size() == 1 ? "A ship goes" : poised.size() + " ships go") + " to warp after her."
                    : (poised.size() == 1 ? "You go" : "All " + poised.size() + " of you go") + " to warp after the "
                            + QUARRY + ".");
            for (int i : poised) {
                legs.get(i).holdForTheOthers(false);
                legs.get(i).engage(chasers.get(i), now, line -> note.accept(names.get(i) + ": " + line));
            }
        }

        /** What the chasers' pursuits do, told once a step for the group. */
        private void news(List<ShipKey> chasers, Consumer<String> beat) {
            for (int i : went) {
                Warp.ChaseJoin join = orders.chase(chasers.get(i));
                Warp.ChaseJoin before = was.getOrDefault(i, Warp.ChaseJoin.NONE);
                if (join == before) {
                    continue;
                }
                was.put(i, join);
                if (join == Warp.ChaseJoin.BREAKING_IN && !breakingTold) {
                    breakingTold = true;
                    beat.accept(aboardQuarry ? "They are breaking into her bubble: her wall gives in a few seconds."
                            : "Breaking in: the " + QUARRY + "'s wall gives in a few seconds.");
                } else if (join == Warp.ChaseJoin.IN_BUBBLE) {
                    in.add(i);
                } else if (join == Warp.ChaseJoin.FAILED && !failed.containsKey(i)) {
                    String why = orders.chaseWhy(chasers.get(i)).text();
                    failed.put(i, why);
                    beat.accept(names.get(i) + "'s chase came to nothing: " + why + ".");
                }
            }
            if (!inTold && !in.isEmpty() && in.size() + failed.size() == went.size()) {
                inTold = true;
                List<String> who = new ArrayList<>();
                in.forEach(i -> who.add(names.get(i)));
                beat.accept((aboardQuarry ? list(who) + (who.size() == 1 ? " is" : " are") + " in her bubble"
                        : (who.contains(names.get(0)) ? "You are in her bubble" + (who.size() > 1 ? ", with "
                                + list(who.subList(1, who.size())) : "") : list(who) + (who.size() == 1 ? " is"
                                        : " are") + " in her bubble"))
                        + ": " + (who.size() == 1 && !aboardQuarry && who.contains(names.get(0)) ? "you ride"
                                : "they ride") + " the " + QUARRY + "'s field to " + WarpScenario.Leg.FAR + ".");
            }
        }

        private String ending(Warp.Progress hers) {
            String out = hers.dropCause() == Warp.DropCause.NONE
                    ? "The " + QUARRY + " is out of warp at " + WarpScenario.Leg.FAR
                    : "The " + QUARRY + " dropped out of warp short of " + WarpScenario.Leg.FAR + " ("
                            + hers.dropCause() + ")";
            String with = in.isEmpty() ? ", and nobody caught her" : ", with " + in.size() + " of "
                    + names.size() + (names.size() == 1 ? " chaser" : " chasers") + " out beside her";
            return out + with + ". " + AGAIN;
        }

        /** @return whether the chase is over, and the ships are the player's */
        boolean over() {
            return over;
        }

        private static String lower(String line) {
            return line.isEmpty() ? line : Character.toLowerCase(line.charAt(0)) + line.substring(1);
        }

        private static String list(List<String> names) {
            if (names.size() == 1) {
                return names.get(0);
            }
            return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
        }
    }
}
