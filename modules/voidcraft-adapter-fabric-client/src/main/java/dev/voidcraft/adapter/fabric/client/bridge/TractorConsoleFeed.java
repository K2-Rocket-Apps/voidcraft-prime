package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.OperationsConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.OperationsGroupButtons;
import dev.voidcraft.adapter.fabric.bridge.OperationsMasterButtons;
import dev.voidcraft.adapter.fabric.bridge.TacticalTractorButtons;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Blip;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Cone;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Key;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Level;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Relation;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Role;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.contract.tactical.TractorCatchReadiness;
import dev.voidcraft.contract.tactical.TractorCycleReadiness;
import dev.voidcraft.contract.tactical.TractorEmitterReadiness;
import dev.voidcraft.contract.tactical.TractorGroupReadiness;
import dev.voidcraft.contract.tactical.TractorShipReadiness;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorOrderRefusal;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4dc;
import org.joml.Vector3d;

/**
 * What the Tractor console shows and sends (tractor v2, plan 6.2), worked out from what this seat is told: the
 * ship's readiness report (rows, cycles, level, catch list and group rows), her emitters' own samples, this seat's
 * contacts and the beams this client draws. Pure: {@link TractorConsoleLink} gathers the inputs on the client thread,
 * and this class turns them into a {@link TractorConsoleView} and an order into the console's button ids.
 *
 * <p>Every number is the server's. Nothing here decides an outcome: a key that is live may still be refused, and the
 * server says why.
 */
final class TractorConsoleFeed {

    /** How long "T2 came in" stays news, client ticks. */
    static final long CAME_IN_TICKS = 60;

    /** The map's ranges, metres: the smallest that holds every blip and every emitter's reach is shown. */
    static final double[] MAP_RANGES = {250, 500, 1000, 2000, 5000, 10_000, 20_000};

    /** Ticks a second, for the sync's seconds. */
    private static final double TICKS_PER_SECOND = 20.0;

    private TractorConsoleFeed() {
    }

    /**
     * One emitter as this client knows it, in slot order (T1 first).
     *
     * @param sample its newest sample, when this client was sent one
     * @param progress how far through its timed phase, 0 to 1, counted on by this client's clock
     * @param seconds how long its timed phase still takes
     * @param place where it sits and faces in the ship's own frame, when the client has her blocks
     */
    record Emitter(Optional<TractorEmitterSample> sample, double progress, double seconds, Optional<Place> place) {
        Emitter {
            Objects.requireNonNull(sample, "sample");
            Objects.requireNonNull(place, "place");
        }
    }

    /**
     * Where something is in the ship's own frame, seen from above, and how high.
     *
     * @param right metres to starboard of the middle of the ship
     * @param ahead metres ahead of it
     * @param bearing where it faces, radians clockwise from the bow; 0 for a contact
     * @param up metres above the middle of the ship
     * @param rise for an emitter facing straight up 1, straight down -1, else 0
     */
    record Place(double right, double ahead, double bearing, double up, int rise) {

        /** A place level with the middle of the ship, facing along the deck. */
        Place(double right, double ahead, double bearing) {
            this(right, ahead, bearing, 0.0, 0);
        }
    }

    /**
     * One of this seat's own contacts.
     *
     * @param token its number to this seat
     * @param place where it is, metres from the middle of the ship in her own frame
     * @param relation what the seat was told she is; empty is unknown
     * @param designated whether it is this seat's designation
     * @param designatable whether Next Target can reach it: plotted and scanned
     */
    record Contact(long token, Place place, Optional<IffRelation> relation, boolean designated,
            boolean designatable) {
        Contact {
            Objects.requireNonNull(place, "place");
            Objects.requireNonNull(relation, "relation");
        }
    }

    /**
     * Everything the console is made from, one moment.
     *
     * @param readiness this seat's own readiness report for its ship, empty while none has come
     * @param emitters her emitters as samples tell them, in slot order; may be shorter than the rows
     * @param contacts this seat's own contacts, with a position
     * @param beams each drawn beam's emitter cell and the ship it holds, by the client's ship id
     * @param groupTargets each group's hull from the newest cue that named one
     * @param cameIn the cell of the emitter that last came in to help, with the client tick it did
     * @param clientTick now
     */
    record Inputs(Optional<TacticalReadinessProjection> readiness, List<Emitter> emitters, List<Contact> contacts,
            Map<BlockCell, Long> beams, Map<Integer, Long> groupTargets, Optional<Heard> cameIn, long clientTick) {
        Inputs {
            Objects.requireNonNull(readiness, "readiness");
            emitters = List.copyOf(emitters);
            contacts = List.copyOf(contacts);
            beams = Map.copyOf(beams);
            groupTargets = Map.copyOf(groupTargets);
            Objects.requireNonNull(cameIn, "cameIn");
        }

        static final Inputs NONE = new Inputs(Optional.empty(), List.of(), List.of(), Map.of(), Map.of(),
                Optional.empty(), 0);
    }

    /**
     * An emitter that came in to help.
     *
     * @param cell its cell
     * @param clientTick when this client heard it
     */
    record Heard(BlockCell cell, long clientTick) {
    }

    // ---------------------------------------------------------------------------------------------------------
    // The view
    // ---------------------------------------------------------------------------------------------------------

    /**
     * The console's view.
     *
     * @param in what this seat was told
     * @param pickedGroup the group number the seat picked
     * @param pickedEmitter the emitter number the seat picked
     */
    static TractorConsoleView view(Inputs in, OptionalInt pickedGroup, OptionalInt pickedEmitter) {
        if (in.readiness().isEmpty()) {
            return TractorConsoleView.NO_SIGNAL;
        }
        TacticalReadinessProjection report = in.readiness().get();
        List<TractorEmitterReadiness> rows = report.tractors();
        TractorShipReadiness strip = report.tractorShip();
        List<Tile> tiles = new ArrayList<>(rows.size());
        for (int index = 0; index < rows.size(); index++) {
            tiles.add(tileOf(rows.get(index), emitterAt(in, rows, index)));
        }
        List<Group> groups = groupsOf(in, rows, strip, tiles);
        boolean designation = in.contacts().stream().anyMatch(Contact::designated);
        int group = pickedPlace(groups, pickedGroup).orElseGet(() -> defaultGroup(groups, rows, strip, designation));
        Optional<Group> picked = group >= 0 ? Optional.of(groups.get(group)) : Optional.empty();
        int tile = -1;
        if (pickedEmitter.isPresent()) {
            for (int i = 0; i < tiles.size(); i++) {
                if (tiles.get(i).number() == pickedEmitter.getAsInt()) {
                    tile = i;
                }
            }
        }
        Optional<Tile> pickedTile = tile >= 0 ? Optional.of(tiles.get(tile)) : Optional.empty();
        List<Integer> acting = acting(tiles, picked, pickedTile);

        List<Blip> blips = blipsOf(in, groups, strip);
        Optional<Contact> aimed = in.contacts().stream().filter(Contact::designated).findFirst();
        Optional<Component> aimedAt = aimed.map(contact -> tokenName(contact.token()));
        int reaching = reaching(in, rows, aimed);
        Optional<Component> refusal = strip.refusal().map(TractorConsoleFeed::refusalWords);
        List<Cone> cones = new ArrayList<>();
        double reach = 0.0;
        for (int index = 0; index < rows.size(); index++) {
            Optional<Place> place = emitterAt(in, rows, index).flatMap(Emitter::place);
            double range = TractorTuning.forGrade(rows.get(index).grade()).rangeMetres();
            if (place.isPresent()) {
                int at = index;
                cones.add(new Cone(place.get().right(), place.get().ahead(), place.get().bearing(), range,
                        picked.map(g -> g.members().contains(at)).orElse(false)));
                reach = Math.max(reach, range);
            }
        }
        double far = reach;
        for (Blip blip : blips) {
            far = Math.max(far, Math.hypot(blip.right(), blip.ahead()));
        }
        double mapRange = MAP_RANGES[MAP_RANGES.length - 1];
        for (double range : MAP_RANGES) {
            if (far <= range) {
                mapRange = range;
                break;
            }
        }

        Optional<TractorEmitterReadiness> setting = (pickedTile.isPresent() ? Optional.of(pickedTile.get().number())
                : picked.map(g -> tiles.get(g.members().get(0)).number())).map(n -> rows.get(n - 1))
                .or(() -> rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0)));
        int strength = setting.map(row -> (int) Math.round(row.strengthPermille() / 10.0)).orElse(100);
        OptionalInt length = setting.filter(row -> row.towMetres() > 0
                && (row.linkMode().orElse(TractorMode.RELEASE) == TractorMode.TOW
                        || pickedMode(picked, pickedTile) == TractorMode.TOW))
                .map(row -> OptionalInt.of(row.towMetres())).orElse(OptionalInt.empty());

        OptionalInt cameIn = OptionalInt.empty();
        if (in.cameIn().isPresent() && in.clientTick() - in.cameIn().get().clientTick() < CAME_IN_TICKS) {
            for (int index = 0; index < rows.size(); index++) {
                Optional<TractorEmitterSample> sample = emitterAt(in, rows, index).flatMap(Emitter::sample);
                if (sample.isPresent() && sample.get().cell().equals(in.cameIn().get().cell())) {
                    cameIn = OptionalInt.of(rows.get(index).slot());
                }
            }
        }

        boolean designated = designation;
        boolean anyOperational = rows.stream().anyMatch(TractorEmitterReadiness::operational);
        Set<Key> live = EnumSet.noneOf(Key.class);
        Set<Key> lit = EnumSet.noneOf(Key.class);
        if (anyOperational && (designated || holds(picked, tiles))) {
            live.addAll(EnumSet.of(Key.HOLD, Key.PULL, Key.PUSH, Key.TOW, Key.DOCK));
        }
        // With no group picked and a designation, Release is the group key on her: it ends what reaches for her.
        if (pickedTile.map(TractorConsoleFeed::busy).orElse(false) || picked.isPresent()
                || designated && tiles.stream().anyMatch(TractorConsoleFeed::busy)) {
            live.add(Key.RELEASE);
        }
        if (tiles.stream().anyMatch(TractorConsoleFeed::busy)) {
            live.add(Key.RELEASE_ALL);
        }
        if (in.contacts().stream().anyMatch(Contact::designatable)) {
            live.add(Key.NEXT_TARGET);
        }
        if (designated) {
            live.add(Key.DROP_TARGET);
        }
        if (!rows.isEmpty()) {
            if (strength > TractorEmitterReadiness.STRENGTH_STEP_PERMILLE / 10) {
                live.add(Key.WEAKER);
            }
            if (strength < 100) {
                live.add(Key.STRONGER);
            }
        }
        if (length.isPresent()) {
            live.add(Key.SHORTER);
            live.add(Key.LONGER);
        }
        if (anyOperational) {
            live.addAll(EnumSet.of(Key.ARM, Key.DISARM, Key.STAY_ARMED, Key.AUTO_RELATCH));
        }
        TractorMode mode = pickedMode(picked, pickedTile);
        keyOf(mode).ifPresent(lit::add);
        if (!acting.isEmpty() && acting.stream().allMatch(i -> tiles.get(i).stayArmed())) {
            lit.add(Key.STAY_ARMED);
        }
        if (!acting.isEmpty() && acting.stream().allMatch(i -> tiles.get(i).autoRelatch())) {
            lit.add(Key.AUTO_RELATCH);
        }

        boolean watching = target(in, groups, group).isPresent()
                && (pickedTile.isPresent() ? showsBeam(pickedTile.get())
                        : picked.map(g -> g.members().stream().anyMatch(i -> showsBeam(tiles.get(i))))
                                .orElse(false));
        if (watching) {
            live.add(Key.FULL_SCREEN);
        }
        // REPLAY stays dark: no replay is kept yet, so there is nothing to show.
        return new TractorConsoleView(levelOf(strip.level()), groups, group, tiles, tile, 0, blips, cones, mapRange,
                strength, length, cameIn, live, lit, true, watching, false, aimedAt, reaching, refusal,
                rows.size() + report.omittedTractors(), strip.refusal().map(TractorOrderRefusal::count).orElse(0));
    }

    /**
     * How many of her emitters the server would send at the seat's designation now: within reach and inside the
     * engage cone, the test it makes before it sends one (the owner's Aeternum bug), from where this client knows
     * they sit and face and where it plots her; and, by what their rows say, free to go, as {@link #free} decides.
     * Only the rows the seat was sent are counted: of the emitters past them the report says nothing.
     *
     * @return the count, or -1 when it cannot tell: no designated contact with a place, or no emitter's place known
     */
    static int reaching(Inputs in, List<TractorEmitterReadiness> rows, Optional<Contact> aimed) {
        if (aimed.isEmpty()) {
            return -1;
        }
        int known = 0;
        int bearing = 0;
        for (int index = 0; index < rows.size(); index++) {
            Optional<Place> at = emitterAt(in, rows, index).flatMap(Emitter::place);
            if (at.isEmpty()) {
                continue;
            }
            known++;
            TractorEmitterReadiness row = rows.get(index);
            TractorTuning tuning = TractorTuning.forGrade(row.grade());
            TractorEmitterPhase phase = emitterAt(in, rows, index).flatMap(Emitter::sample)
                    .map(TractorEmitterSample::phase).orElse(row.cycle().phase());
            if (free(row, phase) && bears(at.get(), aimed.get().place(), tuning.rangeMetres(),
                    tuning.behaviour().engageConeDegrees())) {
                bearing++;
            }
        }
        return known == 0 ? -1 : bearing;
    }

    /**
     * Whether the server would send this emitter at the designation, by what its row says: it works, it is switched
     * on, not tripped, fed, and not holding or on its way to another hull. One already on her counts: it reaches her.
     * WARM and CLOSING count, as the server's lead takes them; the rows carry no rotation heat, so that is not asked.
     */
    static boolean free(TractorEmitterReadiness row, TractorEmitterPhase phase) {
        if (!row.operational()) {
            return false;
        }
        boolean onHer = row.relation() == FireTargetRelation.DESIGNATED;
        return switch (phase) {
            case OFFLINE, TRIPPED, NO_POWER -> false;
            case BOOTING, CHARGING, LATCHING, HOLDING -> onHer;
            default -> onHer || !row.engaging() && row.linkMode().isEmpty();
        };
    }

    /**
     * Whether an emitter at one place bears on another: no farther than its reach, and no more than the cone's half
     * angle off the way it faces.
     */
    static boolean bears(Place emitter, Place target, double range, double coneDegrees) {
        double right = target.right() - emitter.right();
        double up = target.up() - emitter.up();
        double ahead = target.ahead() - emitter.ahead();
        double distance = Math.sqrt(right * right + up * up + ahead * ahead);
        if (!(distance > 0.0) || distance > range) {
            return false;
        }
        double faceRight = emitter.rise() == 0 ? Math.sin(emitter.bearing()) : 0.0;
        double faceUp = emitter.rise();
        double faceAhead = emitter.rise() == 0 ? Math.cos(emitter.bearing()) : 0.0;
        double cosine = (faceRight * right + faceUp * up + faceAhead * ahead) / distance;
        return Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosine)))) <= coneDegrees;
    }

    /** A refused order in the console's words. */
    static Component refusalWords(TractorOrderRefusal refusal) {
        String key = "voidcraft.tactical.tractor.order." + refusal.reason().name().toLowerCase(java.util.Locale.ROOT);
        if (refusal.reason() != TractorOrderRefusal.Reason.OUT_OF_RANGE) {
            return Component.translatable(key);
        }
        // Measured when it was refused; a refusal the server could not measure again says so without numbers.
        return refusal.reachMetres() > 0 ? Component.translatable(key, refusal.metres(), refusal.reachMetres())
                : Component.translatable(key + ".unmeasured");
    }

    /**
     * The ship the picked group holds or is about to, as this client knows her: a drawn beam of one of its
     * emitters, else the newest cue that named her.
     *
     * @param in what this seat was told
     * @param view the view it was made of
     */
    static OptionalLong target(Inputs in, TractorConsoleView view) {
        return target(in, view.groups(), view.group());
    }

    private static OptionalLong target(Inputs in, List<Group> groups, int group) {
        if (group < 0 || group >= groups.size() || in.readiness().isEmpty()) {
            return OptionalLong.empty();
        }
        List<TractorEmitterReadiness> rows = in.readiness().get().tractors();
        for (int member : groups.get(group).members()) {
            Optional<TractorEmitterSample> sample = emitterAt(in, rows, member).flatMap(Emitter::sample);
            if (sample.isPresent()) {
                Long held = in.beams().get(sample.get().cell());
                if (held != null) {
                    return OptionalLong.of(held);
                }
            }
        }
        Long cued = in.groupTargets().get(groups.get(group).number());
        return cued == null ? OptionalLong.empty() : OptionalLong.of(cued);
    }

    private static Optional<Emitter> emitterAt(Inputs in, List<TractorEmitterReadiness> rows, int index) {
        // The samples ride in the same slot order as the rows, and the rows are the first emitters aboard: a set at
        // least as long as the rows is joined to them by place. A ship with more emitters than the report's rows sends
        // more samples than rows, and is joined all the same; a shorter, partial set is not.
        return in.emitters().size() >= rows.size() && index < in.emitters().size()
                ? Optional.of(in.emitters().get(index)) : Optional.empty();
    }

    private static Tile tileOf(TractorEmitterReadiness row, Optional<Emitter> seen) {
        TractorCycleReadiness cycle = row.cycle();
        Optional<TractorEmitterSample> sample = seen.flatMap(Emitter::sample);
        TractorEmitterPhase phase = sample.map(TractorEmitterSample::phase).orElse(cycle.phase());
        int flags = sample.map(TractorEmitterSample::flags).orElse(cycle.flags());
        int heat = sample.map(TractorEmitterSample::heat).orElse(cycle.heat());
        double progress = seen.isPresent() && sample.isPresent() ? seen.get().progress()
                : cycle.progressPercent() / 100.0;
        double seconds = seen.isPresent() && sample.isPresent() ? seen.get().seconds() : 0.0;
        TractorMode mode = row.linkMode().orElse(sample.map(TractorEmitterSample::mode).orElse(TractorMode.RELEASE));
        int strain = sample.map(TractorEmitterSample::strainTwentieths)
                .orElse((int) Math.round(row.strainPermille() * TractorEmitterSample.STRAIN_SCALE / 1000.0));
        boolean quick = (flags & TractorEmitterSample.QUICK) != 0;
        boolean relatch = (flags & TractorEmitterSample.AUTO_RELATCH) != 0;
        Role role = (flags & TractorEmitterSample.LEAD) != 0 ? Role.LEAD
                : (flags & TractorEmitterSample.STANDBY) != 0 ? Role.STANDBY
                : (flags & TractorEmitterSample.CALLED) != 0 ? Role.CALLED
                : cycle.groupId() > 0 && (phase == TractorEmitterPhase.HOLDING
                        || phase == TractorEmitterPhase.LATCHING) ? Role.LINKED : Role.NONE;
        Optional<Component> fault = row.lastFault().map(code -> Component.translatable(
                "voidcraft.tactical.tractor.fault." + code.name().toLowerCase(java.util.Locale.ROOT)));
        return new Tile(row.slot(), row.grade().ordinal(), phase, clamp(progress), Math.max(0.0, seconds), quick,
                phase == TractorEmitterPhase.LATCHING && quick && relatch, mode, Math.min(20, Math.max(0, strain)),
                heat, role, (flags & TractorEmitterSample.STAY_ARMED) != 0, relatch, fault);
    }

    private static double clamp(double value) {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }

    private static List<Group> groupsOf(Inputs in, List<TractorEmitterReadiness> rows, TractorShipReadiness strip,
            List<Tile> tiles) {
        Map<Integer, List<Integer>> members = new TreeMap<>();
        for (int index = 0; index < rows.size(); index++) {
            int id = groupIdOf(in, rows, index);
            if (id > 0) {
                members.computeIfAbsent(id, key -> new ArrayList<>()).add(index);
            }
        }
        Map<Integer, TractorGroupReadiness> told = new LinkedHashMap<>();
        for (TractorGroupReadiness row : strip.groups()) {
            told.put(row.id(), row);
            members.computeIfAbsent(row.id(), key -> new ArrayList<>());
        }
        List<Group> groups = new ArrayList<>();
        for (Map.Entry<Integer, List<Integer>> entry : members.entrySet()) {
            List<Integer> places = new ArrayList<>(entry.getValue());
            if (places.isEmpty()) {
                continue;
            }
            places.sort((a, b) -> Boolean.compare(tiles.get(b).role() == Role.LEAD, tiles.get(a).role() == Role.LEAD));
            Optional<TractorGroupReadiness> row = Optional.ofNullable(told.get(entry.getKey()));
            Tile lead = tiles.get(places.get(0));
            int linked = 0;
            int strain = 0;
            int heat = 0;
            boolean cantHold = false;
            boolean syncHold = false;
            for (int place : places) {
                Tile tile = tiles.get(place);
                linked += tile.phase() == TractorEmitterPhase.HOLDING ? 1 : 0;
                strain = Math.max(strain, tile.strain());
                heat = Math.max(heat, tile.heat());
                int flags = flagsOf(in, rows, place);
                cantHold |= (flags & TractorEmitterSample.CANT_HOLD) != 0;
                syncHold |= (flags & TractorEmitterSample.SYNC_HOLD) != 0;
            }
            int force = row.map(TractorGroupReadiness::forceKilonewtons).orElse(0);
            int need = row.map(TractorGroupReadiness::needKilonewtons).orElse(0);
            int syncTicks = row.map(TractorGroupReadiness::syncTicks).orElse(0);
            Status status = cantHold ? Status.CANT_HOLD
                    : syncTicks > 0 || syncHold ? Status.SYNC
                    : linked > 0 && need > force ? Status.UNDER_CAP : Status.NONE;
            groups.add(new Group(entry.getKey(), groupName(row, rows, places), modeOf(places, tiles), linked,
                    places.size(), force, need, strain, heat, status, syncTicks / TICKS_PER_SECOND,
                    List.copyOf(places), onDesignation(row, rows, places)));
        }
        return groups;
    }

    private static int groupIdOf(Inputs in, List<TractorEmitterReadiness> rows, int index) {
        return emitterAt(in, rows, index).flatMap(Emitter::sample).map(TractorEmitterSample::groupId)
                .orElse(rows.get(index).cycle().groupId());
    }

    private static int flagsOf(Inputs in, List<TractorEmitterReadiness> rows, int index) {
        return emitterAt(in, rows, index).flatMap(Emitter::sample).map(TractorEmitterSample::flags)
                .orElse(rows.get(index).cycle().flags());
    }

    private static TractorMode modeOf(List<Integer> places, List<Tile> tiles) {
        for (int place : places) {
            if (tiles.get(place).mode() != TractorMode.RELEASE) {
                return tiles.get(place).mode();
            }
        }
        return TractorMode.RELEASE;
    }

    /** The hull as this seat knows her: the group row's, else a member's own row's. */
    private static Component groupName(Optional<TractorGroupReadiness> row, List<TractorEmitterReadiness> rows,
            List<Integer> places) {
        if (row.isPresent() && row.get().contact().isPresent()) {
            return tokenName(row.get().contact().get().value());
        }
        for (int place : places) {
            Optional<ContactToken> contact = rows.get(place).contact();
            if (contact.isPresent()) {
                return tokenName(contact.get().value());
            }
        }
        return Component.translatable("voidcraft.tactical.tractor.held.unidentified");
    }

    static Component tokenName(long token) {
        return Component.translatable("voidcraft.tactical.holo.token", token);
    }

    private static OptionalInt pickedPlace(List<Group> groups, OptionalInt number) {
        if (number.isPresent()) {
            for (int i = 0; i < groups.size(); i++) {
                if (groups.get(i).number() == number.getAsInt()) {
                    return OptionalInt.of(i);
                }
            }
        }
        return OptionalInt.empty();
    }

    /**
     * A seat that picked no group is shown the one on its designation. With a designation no group holds it is
     * shown none: its keys then ask for her, as the server's do, and no other hull's group is mistaken for hers.
     * With no designation it is shown the first.
     */
    private static int defaultGroup(List<Group> groups, List<TractorEmitterReadiness> rows,
            TractorShipReadiness strip, boolean designation) {
        for (int i = 0; i < groups.size(); i++) {
            if (toldOnDesignation(groups.get(i), rows, strip)) {
                return i;
            }
        }
        return designation || groups.isEmpty() ? -1 : 0;
    }

    /** Whether the seat was told the group holds its designation, by its group row or a member's own. */
    private static boolean toldOnDesignation(Group group, List<TractorEmitterReadiness> rows,
            TractorShipReadiness strip) {
        for (TractorGroupReadiness row : strip.groups()) {
            if (row.id() == group.number() && row.relation() == FireTargetRelation.DESIGNATED) {
                return true;
            }
        }
        return group.members().stream().anyMatch(i -> rows.get(i).relation() == FireTargetRelation.DESIGNATED);
    }

    /**
     * Whether a group holds the seat's designation, as far as it can tell: its group row's word, else a member's. A
     * member that holds a hull the seat knows otherwise, or cannot name, says she is not; with nothing held it is
     * taken to, since its group key asks for the designation.
     */
    private static boolean onDesignation(Optional<TractorGroupReadiness> row, List<TractorEmitterReadiness> rows,
            List<Integer> places) {
        if (row.isPresent()) {
            return row.get().relation() == FireTargetRelation.DESIGNATED;
        }
        boolean other = false;
        for (int place : places) {
            FireTargetRelation relation = rows.get(place).relation();
            if (relation == FireTargetRelation.DESIGNATED) {
                return true;
            }
            other |= relation != FireTargetRelation.NONE;
        }
        return !other;
    }

    /** The emitters a key acts for: the picked one, else the picked group's, else every one. */
    private static List<Integer> acting(List<Tile> tiles, Optional<Group> group, Optional<Tile> tile) {
        if (tile.isPresent()) {
            return List.of(tile.get().number() - 1);
        }
        if (group.isPresent()) {
            return group.get().members();
        }
        List<Integer> all = new ArrayList<>();
        for (int i = 0; i < tiles.size(); i++) {
            all.add(i);
        }
        return all;
    }

    private static TractorMode pickedMode(Optional<Group> group, Optional<Tile> tile) {
        return tile.map(Tile::mode).orElseGet(() -> group.map(Group::mode).orElse(TractorMode.RELEASE));
    }

    private static Optional<Key> keyOf(TractorMode mode) {
        return switch (mode) {
            case HOLD -> Optional.of(Key.HOLD);
            case PULL -> Optional.of(Key.PULL);
            case PUSH -> Optional.of(Key.PUSH);
            case TOW -> Optional.of(Key.TOW);
            case DOCK -> Optional.of(Key.DOCK);
            case RELEASE -> Optional.empty();
        };
    }

    private static boolean holds(Optional<Group> group, List<Tile> tiles) {
        return group.map(g -> g.members().stream().anyMatch(i -> tiles.get(i).phase() == TractorEmitterPhase.HOLDING))
                .orElse(false);
    }

    /** Whether an emitter has something under way that Release would end. */
    private static boolean busy(Tile tile) {
        return switch (tile.phase()) {
            case BOOTING, CHARGING, LATCHING, HOLDING, WARM -> true;
            default -> false;
        };
    }

    /** Whether the live picture has a beam or a charge of it to show. */
    private static boolean showsBeam(Tile tile) {
        return switch (tile.phase()) {
            case BOOTING, CHARGING, LATCHING, HOLDING -> true;
            default -> false;
        };
    }

    private static Level levelOf(TractorAutoLevel level) {
        return switch (level) {
            case MANUAL -> Level.MANUAL;
            case AUTO_GROUP -> Level.GROUP;
            case AUTO_CATCH -> Level.CATCH;
        };
    }

    private static TractorAutoLevel autoLevelOf(Level level) {
        return switch (level) {
            case MANUAL -> TractorAutoLevel.MANUAL;
            case GROUP -> TractorAutoLevel.AUTO_GROUP;
            case CATCH -> TractorAutoLevel.AUTO_CATCH;
        };
    }

    private static List<Blip> blipsOf(Inputs in, List<Group> groups, TractorShipReadiness strip) {
        Map<Long, Integer> heldBy = new LinkedHashMap<>();
        for (TractorGroupReadiness row : strip.groups()) {
            row.contact().ifPresent(token -> heldBy.put(token.value(), row.id()));
        }
        List<TractorEmitterReadiness> rows = in.readiness().orElseThrow().tractors();
        for (Group group : groups) {
            for (int member : group.members()) {
                rows.get(member).contact().ifPresent(token -> heldBy.putIfAbsent(token.value(), group.number()));
            }
        }
        java.util.Set<Long> listed = new java.util.HashSet<>();
        for (TractorCatchReadiness listedShip : strip.catches()) {
            listedShip.contact().ifPresent(token -> listed.add(token.value()));
        }
        List<Blip> blips = new ArrayList<>(in.contacts().size());
        for (Contact contact : in.contacts()) {
            blips.add(new Blip(tokenName(contact.token()), contact.place().right(), contact.place().ahead(),
                    relationOf(contact.relation()), heldBy.getOrDefault(contact.token(), 0), contact.designated(),
                    listed.contains(contact.token())));
        }
        return blips;
    }

    private static Relation relationOf(Optional<IffRelation> relation) {
        if (relation.isEmpty()) {
            return Relation.UNKNOWN;
        }
        return switch (relation.get()) {
            case FRIENDLY -> Relation.FRIEND;
            case NEUTRAL -> Relation.NEUTRAL;
            case HOSTILE, SUSPECT -> Relation.HOSTILE;
        };
    }

    // ---------------------------------------------------------------------------------------------------------
    // The ship's own frame
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Where a world point is in the ship's own frame, seen from above: her bow is her model's {@code +Z} and her
     * starboard {@code -X}, as the Helm and the radar read her heading.
     *
     * @param shipToWorld her render transform
     * @param centreX the middle of her blocks, model space
     * @param centreY the middle of her blocks, model space
     * @param centreZ the middle of her blocks, model space
     * @param worldX the point
     * @param worldY the point
     * @param worldZ the point
     */
    static Place inShipFrame(Matrix4dc shipToWorld, double centreX, double centreY, double centreZ, double worldX,
            double worldY, double worldZ) {
        Vector3d model = shipToWorld.invert(new org.joml.Matrix4d()).transformPosition(
                new Vector3d(worldX, worldY, worldZ));
        return new Place(-(model.x - centreX), model.z - centreZ, 0.0, model.y - centreY, 0);
    }

    /**
     * Where an emitter is and faces in the ship's own frame.
     *
     * @param cell its cell, model space
     * @param facing the way its block faces, model space; a facing straight up or down faces the bow on the map
     * @param centreX the middle of her blocks
     * @param centreZ the middle of her blocks
     */
    static Place emitterPlace(BlockCell cell, int facingX, int facingZ, double centreX, double centreZ) {
        double right = -(cell.x() + 0.5 - centreX);
        double ahead = cell.z() + 0.5 - centreZ;
        double bearing = facingX == 0 && facingZ == 0 ? 0.0 : Math.atan2(-facingX, facingZ);
        return new Place(right, ahead, bearing);
    }

    /**
     * Where an emitter is and faces in the ship's own frame, and how high: what {@link #reaching} needs.
     *
     * @param cell its cell, model space
     * @param facingY the way its block faces, up or down, model space
     * @param centreY the middle of her blocks, model space
     */
    static Place emitterPlace(BlockCell cell, int facingX, int facingY, int facingZ, double centreX, double centreY,
            double centreZ) {
        Place flat = emitterPlace(cell, facingX, facingZ, centreX, centreZ);
        int rise = facingX == 0 && facingZ == 0 ? Integer.signum(facingY) : 0;
        return new Place(flat.right(), flat.ahead(), flat.bearing(), cell.y() + 0.5 - centreY, rise);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Orders
    // ---------------------------------------------------------------------------------------------------------

    /**
     * What one order is on the wire: the console's button ids in the order they must reach the server, and the
     * emitter page the server's menu is on after them.
     *
     * @param ids the presses
     * @param pageAfter the menu's emitter page once they are taken
     * @param aim a contact to step Next Target to, for an Aim order
     */
    record Presses(List<Integer> ids, int pageAfter, OptionalLong aim) {
        static Presses none(int page) {
            return new Presses(List.of(), page, OptionalLong.empty());
        }
    }

    /**
     * The presses an order takes.
     *
     * @param order what the seat wants
     * @param view the view it was given on
     * @param in what the view was made of
     * @param page the emitter page the server's menu is on now
     */
    static Presses presses(TractorConsoleDesk.Order order, TractorConsoleView view, Inputs in, int page) {
        if (order instanceof TractorConsoleDesk.Order.Raise raise) {
            return new Presses(List.of(OperationsGroupButtons.levelId(autoLevelOf(raise.level()))), page,
                    OptionalLong.empty());
        }
        if (order instanceof TractorConsoleDesk.Order.Aim aim) {
            if (aim.place() < 0 || aim.place() >= in.contacts().size()) {
                return Presses.none(page);
            }
            return new Presses(List.of(), page, OptionalLong.of(in.contacts().get(aim.place()).token()));
        }
        TractorConsoleDesk.Order.Press press = (TractorConsoleDesk.Order.Press) order;
        if (!view.live().contains(press.key())) {
            return Presses.none(page);
        }
        List<Tile> tiles = view.tiles();
        Optional<Group> group = press.group().isPresent()
                ? view.groups().stream().filter(g -> g.number() == press.group().getAsInt()).findFirst()
                : Optional.empty();
        Optional<Tile> tile = press.emitter().isPresent()
                ? tiles.stream().filter(t -> t.number() == press.emitter().getAsInt()).findFirst()
                : Optional.empty();
        Pager pager = new Pager(page, tiles.size());
        List<Integer> slots = new ArrayList<>();
        for (int place : acting(tiles, group, tile)) {
            slots.add(tiles.get(place).number());
        }
        boolean onDesignation = group.isEmpty() || group.get().designated();
        switch (press.key()) {
            case HOLD, PULL, PUSH, TOW, DOCK, RELEASE -> {
                TractorMode mode = TractorMode.valueOf(press.key().name());
                if (tile.isPresent()) {
                    pager.emitterKey(tile.get().number(), keyFor(mode));
                } else if (onDesignation) {
                    pager.add(OperationsGroupButtons.groupId(mode));
                } else {
                    // The picked group holds a hull the seat has not designated: its group key would aim at the
                    // designation, so each of its beams is told instead, as a held link takes a mode change.
                    for (int place : group.get().members()) {
                        if (busy(tiles.get(place))) {
                            pager.emitterKey(tiles.get(place).number(), keyFor(mode));
                        }
                    }
                }
            }
            case RELEASE_ALL -> pager.add(OperationsMasterButtons.id(TractorMode.RELEASE));
            case NEXT_TARGET -> pager.add(BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT);
            case DROP_TARGET -> pager.add(BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET);
            case WEAKER, STRONGER, SHORTER, LONGER -> {
                TacticalTractorButtons.Key key = TacticalTractorButtons.Key.valueOf(press.key().name());
                for (int slot : slots) {
                    pager.emitterKey(slot, key);
                }
            }
            case ARM, DISARM -> switched(pager, slots, tile, group, TractorEmitterSwitch.ARM,
                    press.key() == Key.ARM);
            case STAY_ARMED -> switched(pager, slots, tile, group, TractorEmitterSwitch.STAY_ARMED,
                    !view.lit().contains(Key.STAY_ARMED));
            case AUTO_RELATCH -> switched(pager, slots, tile, group, TractorEmitterSwitch.AUTO_RELATCH,
                    !view.lit().contains(Key.AUTO_RELATCH));
            case REPLAY, FULL_SCREEN -> {
                // The screen's own: nothing for the ship.
            }
        }
        return new Presses(List.copyOf(pager.ids), pager.page, OptionalLong.empty());
    }

    private static void switched(Pager pager, List<Integer> slots, Optional<Tile> tile, Optional<Group> group,
            TractorEmitterSwitch which, boolean on) {
        if (tile.isEmpty() && group.isEmpty()) {
            pager.add(OperationsGroupButtons.shipSwitchId(which, on));
            return;
        }
        for (int slot : slots) {
            pager.rowSwitch(slot, which, on);
        }
    }

    private static TacticalTractorButtons.Key keyFor(TractorMode mode) {
        return switch (mode) {
            case HOLD -> TacticalTractorButtons.Key.HOLD;
            case PULL -> TacticalTractorButtons.Key.PULL;
            case PUSH -> TacticalTractorButtons.Key.PUSH;
            case TOW -> TacticalTractorButtons.Key.TOW;
            case DOCK -> TacticalTractorButtons.Key.DOCK;
            case RELEASE -> TacticalTractorButtons.Key.RELEASE;
        };
    }

    /**
     * Steps the server's emitter page to the one an emitter's keys are on. The Operations menu names a key by its
     * row on the page ({@code OperationsConsoleMenu}): T1 and T2 on page 0, T3 and T4 on page 1, and so on, and
     * Next Emitters is the only way to turn it. The server takes a player's presses in the order they are sent.
     */
    private static final class Pager {
        private final List<Integer> ids = new ArrayList<>();
        private final int pages;
        private int page;

        Pager(int page, int emitters) {
            this.pages = Math.max(1, (Math.min(TacticalReadinessProjection.MAXIMUM_TRACTORS, emitters) + 1)
                    / TacticalTractorButtons.SLOTS);
            this.page = Math.floorMod(page, pages);
        }

        void add(int id) {
            ids.add(id);
        }

        private int turnTo(int slot) {
            int want = (slot - 1) / TacticalTractorButtons.SLOTS;
            while (page != want) {
                ids.add(OperationsConsoleMenu.BUTTON_NEXT_EMITTERS);
                page = (page + 1) % pages;
            }
            return (slot - 1) % TacticalTractorButtons.SLOTS;
        }

        void emitterKey(int slot, TacticalTractorButtons.Key key) {
            int row = turnTo(slot);
            ids.add(TacticalTractorButtons.id(row + 1, key));
        }

        void rowSwitch(int slot, TractorEmitterSwitch which, boolean on) {
            int row = turnTo(slot);
            ids.add(OperationsGroupButtons.rowSwitchId(row, which, on));
        }
    }
}
