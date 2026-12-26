package dev.voidcraft.bootstrap.defense;

import dev.voidcraft.adapter.fabric.defense.HullFieldNetworking;
import dev.voidcraft.application.hullfield.ShipOccupancy;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.contract.hullfield.HullFieldEventProjection;
import dev.voidcraft.contract.hullfield.HullFieldStateProjection;
import dev.voidcraft.contract.hullfield.HullFieldWire;
import dev.voidcraft.contract.hullfield.OccupancyProjection;
import dev.voidcraft.contract.hullfield.StealthListProjection;
import dev.voidcraft.domain.hullfield.HullFieldSystem;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.hullfield.HullFieldBand;
import dev.voidcraft.model.hullfield.HullFieldEvent;
import dev.voidcraft.model.hullfield.HullFieldPresentation;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides who is told what about ADR-0148's hull fields, every server tick, and hands the bytes to the Fabric
 * transport ({@link HullFieldNetworking}). It is the one place the server decides that a client may know a ship is
 * cloaked, where her fields are, or that a player is aboard her.
 *
 * <ul>
 *   <li><b>Stealth list</b>: per dimension, every stealthed ship's engine id and phase. Sent to every player in the
 *       dimension whenever its membership or a phase changes, and to one player when they join or arrive from another
 *       dimension ({@link #onArrived}), so their client knows a ship is hidden before Valkyrien Skies first sends it
 *       to them.</li>
 *   <li><b>Occupancy</b>: {@link ShipOccupancy}'s answer, sent to the player it is about whenever it changes. Judged
 *       every tick for players in a dimension where a ship is stealthed, and every {@value #IDLE_OCCUPANCY_TICKS} ticks
 *       otherwise, so who has recently been aboard is known before a cloak is raised.</li>
 *   <li><b>State</b>: each ship's {@link HullFieldPresentation}, to players within {@value #STATE_RANGE} m in her
 *       dimension, when it changes and every {@value #STATE_HEARTBEAT_TICKS} ticks. Its sections, emitters and breach
 *       fields are withheld from a player not aboard her while she is camouflaged or cloaked.</li>
 *   <li><b>Events</b>: within {@value #EVENT_RANGE} m of where they happened. While she is stealthed a player not
 *       aboard is sent only the brief ripple a hit leaves on her field.</li>
 * </ul>
 */
public final class HullFieldReplicationHook {

    /** How far a ship's state is told. */
    public static final double STATE_RANGE = 512.0;
    /** How far an event is told. */
    public static final double EVENT_RANGE = 192.0;
    /** How often an unchanged state is told again. */
    public static final int STATE_HEARTBEAT_TICKS = 40;
    /** How often occupancy is judged where nothing is stealthed. */
    public static final int IDLE_OCCUPANCY_TICKS = 10;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final HullFieldSystem fields;
    private final ShipOccupancy occupancy;
    /** The stealth list last sent to each dimension, by its {@code namespace:path}. */
    private final Map<String, List<StealthListProjection.Entry>> sentStealth = new HashMap<>();
    /** How often each player's outline set is compared with what they were last told, in ticks. */
    static final long OUTLINE_CHECK_TICKS = 20L;
    /** The outline set each player was last sent. */
    private final Map<UUID, Set<ShipKey>> sentOutline = new HashMap<>();
    /** What each player was last sent of each ship: the version and the tick. */
    private final Map<UUID, Map<ShipKey, long[]>> sentState = new HashMap<>();
    private final Set<UUID> arrived = new HashSet<>();
    private long bytesSent;
    /** Payload bytes by channel: state, event, stealth list, occupancy. */
    private final long[] channelBytes = new long[4];
    private boolean failedOnce;

    /**
     * @param server the running server
     * @param ships the Ship API's Valkyrien Skies adapter: engine ids, frames and which ship carries a player
     * @param fields the hull field system
     * @param occupancy who is aboard which ship
     */
    public HullFieldReplicationHook(MinecraftServer server, ReplicatedShips ships, HullFieldSystem fields,
            ShipOccupancy occupancy) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.fields = Objects.requireNonNull(fields, "fields");
        this.occupancy = Objects.requireNonNull(occupancy, "occupancy");
        ships.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == dev.voidcraft.model.ship.ShipLifecycleState.RETIRED) {
                ShipKey gone = transition.after().ship();
                occupancy.forgetShip(gone);
                for (Map<ShipKey, long[]> sent : sentState.values()) {
                    sent.remove(gone);
                }
            }
        });
    }

    /**
     * A player joined or arrived from another dimension: they are sent their dimension's stealth list at once.
     *
     * @param player the player
     */
    public void onArrived(ServerPlayer player) {
        arrived.add(player.getUUID());
        sentState.remove(player.getUUID());
        sendStealthTo(player, stealthByDimension().getOrDefault(dimensionOf(player), List.of()));
    }

    /**
     * Whether a ship is hidden from a player: stealthed (engaging, active or disengaging) and the player is not
     * aboard her. The other replication hooks (plumes, sparks, vents) ask this before telling a client anything
     * about her.
     *
     * @param ship the ship
     * @param player the player
     * @return true when nothing of her exterior may be sent to them
     */
    /**
     * The ship the server last counted a player aboard (ADR-0148 D9), for ADR-0149: a handheld shot fired aboard a
     * hidden ship is not shown to anyone she is hidden from.
     *
     * @param player the player
     * @return the ship, if any
     */
    public Optional<ShipKey> aboard(UUID player) {
        return occupancy.aboard(player);
    }

    /**
     * Where the server last counted a player: the ship and, when known, her room (ADR-0148 D9, widened by ADR-0155
     * D1 to personnel sensing and interior disclosure).
     *
     * @param player the player
     * @return the answer
     */
    public ShipOccupancy.Answer answer(UUID player) {
        return occupancy.answer(player);
    }

    /**
     * Whether a ship is hidden from a player: stealthed (engaging, active or disengaging) and the player is not
     * aboard her.
     *
     * @param ship the ship
     * @param player the player
     * @return true when nothing of her exterior may be sent to them
     */
    public boolean hiddenFrom(ShipKey ship, UUID player) {
        if (fields.hidingMode(ship) == dev.voidcraft.model.hullfield.StealthMode.OFF) {
            return false;
        }
        return !occupancy.aboard(player).equals(Optional.of(ship));
    }

    /**
     * What the server decides about one ship for each player online, for {@code inspect defense}: whether each is
     * aboard her and why, whether they may see her outline, and whether her exterior is hidden from them.
     *
     * @param ship the ship
     * @return one line a player, and the bytes sent so far
     */
    public List<String> describe(ShipKey ship) {
        List<String> lines = new ArrayList<>();
        long tick = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ShipOccupancy.Answer answer = occupancy.answer(player.getUUID());
            boolean aboard = answer.aboard().equals(Optional.of(ship));
            boolean outline = occupancy.outlineAuthorised(player.getUUID(), tick).contains(ship);
            lines.add(String.format(java.util.Locale.ROOT, "  player %s %s%s%s hidden=%s",
                    player.getGameProfile().getName(), aboard ? "ABOARD " + answer.why() : "outside",
                    answer.room().map(room -> " room=" + room.value()).orElse(""), outline ? " outline" : "",
                    hiddenFrom(ship, player.getUUID())));
        }
        lines.add(String.format(java.util.Locale.ROOT,
                "  hull field replication bytes sent=%d state=%d event=%d stealth=%d occupancy=%d tick=%d", bytesSent,
                channelBytes[0], channelBytes[1], channelBytes[2], channelBytes[3], tick));
        return lines;
    }

    /** @return payload bytes sent since the server started, on every hull field channel but the console's */
    public long bytesSent() {
        return bytesSent;
    }

    /**
     * One server tick.
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        try {
            run(tick);
        } catch (RuntimeException failure) {
            if (!failedOnce) {
                failedOnce = true;
                LOG.error("hull field replication failed; it will keep trying every tick", failure);
            }
        }
    }

    private void run(long tick) {
        Map<String, List<StealthListProjection.Entry>> stealth = stealthByDimension();
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        Set<UUID> online = new HashSet<>();
        for (ServerPlayer player : players) {
            online.add(player.getUUID());
        }
        occupancy.retain(online);
        sentState.keySet().retainAll(online);
        sentOutline.keySet().retainAll(online);
        arrived.retainAll(online);

        // The stealth list, to whole dimensions whose list changed in membership or phase.
        Set<String> dimensions = new HashSet<>(stealth.keySet());
        dimensions.addAll(sentStealth.keySet());
        for (String dimension : dimensions) {
            List<StealthListProjection.Entry> now = stealth.getOrDefault(dimension, List.of());
            if (!sameMembership(now, sentStealth.getOrDefault(dimension, List.of()))) {
                for (ServerPlayer player : players) {
                    if (dimensionOf(player).equals(dimension)) {
                        sendStealthTo(player, now);
                    }
                }
            }
            if (now.isEmpty()) {
                sentStealth.remove(dimension);
            } else {
                sentStealth.put(dimension, now);
            }
        }

        // Occupancy.
        List<ShipOccupancy.Sample> samples = new ArrayList<>();
        for (ServerPlayer player : players) {
            boolean stealthHere = stealth.containsKey(dimensionOf(player));
            if (stealthHere || (tick + player.getId()) % IDLE_OCCUPANCY_TICKS == 0) {
                samples.add(sample(player));
            }
        }
        occupancy.step(samples, tick);
        Set<UUID> changed = new HashSet<>(occupancy.drainChanged());
        changed.addAll(arrived);
        if (tick % OUTLINE_CHECK_TICKS == 0) {
            // The outline permission lapses ten minutes after a player left her: told again when their set changes.
            for (ServerPlayer player : players) {
                Set<ShipKey> outline = occupancy.outlineAuthorised(player.getUUID(), tick);
                if (!outline.equals(sentOutline.getOrDefault(player.getUUID(), Set.of()))) {
                    changed.add(player.getUUID());
                }
            }
        }
        for (ServerPlayer player : players) {
            if (changed.contains(player.getUUID())) {
                sendOccupancy(player, tick);
            }
        }
        arrived.clear();

        // State, ship by ship, to the players near her.
        for (ShipKey ship : fields.ships()) {
            Optional<HullFieldPresentation> presentation = fields.presentation(ship);
            Optional<Long> engineId = ships.engineIdFor(ship);
            Optional<ShipFrame> frame = frameOf(ship);
            if (presentation.isEmpty() || engineId.isEmpty() || frame.isEmpty()) {
                continue;
            }
            long version = fields.presentationVersion(ship);
            String dimension = frame.orElseThrow().dimension().namespace() + ":"
                    + frame.orElseThrow().dimension().path();
            WorldPoint anchor = frame.orElseThrow().worldAnchor();
            for (ServerPlayer player : players) {
                if (!dimensionOf(player).equals(dimension) || distance(player, anchor) > STATE_RANGE) {
                    continue;
                }
                Map<ShipKey, long[]> sent = sentState.computeIfAbsent(player.getUUID(), k -> new HashMap<>());
                long[] last = sent.get(ship);
                boolean aboard = occupancy.aboard(player.getUUID()).equals(Optional.of(ship));
                long told = aboard ? version * 2 + 1 : version * 2;
                if (last != null && last[0] == told && tick - last[1] < STATE_HEARTBEAT_TICKS) {
                    continue;
                }
                boolean detail = !presentation.orElseThrow().hidesHull() || aboard;
                byte[] bytes = HullFieldWire.encodeState(state(engineId.orElseThrow(), presentation.orElseThrow(),
                        detail));
                if (HullFieldNetworking.send(player, HullFieldNetworking.STATE, bytes)) {
                    bytesSent += bytes.length;
                    channelBytes[0] += bytes.length;
                }
                sent.put(ship, new long[] {told, tick});
            }
        }

        // Events.
        for (HullFieldEvent event : fields.drainEvents()) {
            Optional<Long> engineId = ships.engineIdFor(event.ship());
            Optional<ShipFrame> frame = frameOf(event.ship());
            if (engineId.isEmpty() || frame.isEmpty()) {
                continue;
            }
            HullFieldEventProjection projected = project(engineId.orElseThrow(), event);
            WorldPoint at = frame.orElseThrow().toWorld(projected.point());
            String dimension = frame.orElseThrow().dimension().namespace() + ":"
                    + frame.orElseThrow().dimension().path();
            byte[] bytes = HullFieldWire.encodeEvent(projected);
            for (ServerPlayer player : players) {
                if (!dimensionOf(player).equals(dimension) || distance(player, at) > EVENT_RANGE) {
                    continue;
                }
                // An outsider is told only what the stealth field itself shows them: the ripple a hit leaves on
                // it and, under camouflage, the shimmer at a muzzle that gives her away when she fires (ADR-0148
                // D5). Nothing that places her hull, her fields or her emitters.
                if (hiddenFrom(event.ship(), player.getUUID())
                        && !visibleThroughStealth(projected.kind(), fields.hidingMode(event.ship()))) {
                    continue;
                }
                if (HullFieldNetworking.send(player, HullFieldNetworking.EVENT, bytes)) {
                    bytesSent += bytes.length;
                    channelBytes[1] += bytes.length;
                }
            }
        }
    }

    /**
     * Whether an event of this kind is shown to an outsider while the stealth field hides her.
     *
     * @param kind the event
     * @param mode how she is hidden
     * @return true for a cloaked hit's ripple always, and for the fire exposure under camouflage
     */
    static boolean visibleThroughStealth(HullFieldEventProjection.Kind kind,
            dev.voidcraft.model.hullfield.StealthMode mode) {
        return kind == HullFieldEventProjection.Kind.CLOAKED_HIT
                || (kind == HullFieldEventProjection.Kind.FIRE_EXPOSURE
                        && mode == dev.voidcraft.model.hullfield.StealthMode.CAMOUFLAGE);
    }

    private Map<String, List<StealthListProjection.Entry>> stealthByDimension() {
        Map<String, List<StealthListProjection.Entry>> out = new LinkedHashMap<>();
        for (ShipKey ship : fields.ships()) {
            Optional<HullFieldPresentation> presentation = fields.presentation(ship);
            if (presentation.isEmpty() || !presentation.orElseThrow().hidesHull()) {
                continue;
            }
            Optional<Long> engineId = ships.engineIdFor(ship);
            Optional<ShipFrame> frame = frameOf(ship);
            if (engineId.isEmpty() || frame.isEmpty()) {
                continue;
            }
            HullFieldPresentation value = presentation.orElseThrow();
            String dimension = frame.orElseThrow().dimension().namespace() + ":"
                    + frame.orElseThrow().dimension().path();
            List<StealthListProjection.Entry> list = out.computeIfAbsent(dimension, k -> new ArrayList<>());
            if (list.size() < StealthListProjection.MAX_ENTRIES) {
                list.add(new StealthListProjection.Entry(engineId.orElseThrow(), value.stealthMode(),
                        value.stealthPhase(), HullFieldStateProjection.age(fields.now() - value.phaseStartTick()),
                        value.phaseTicks()));
            }
        }
        return out;
    }

    private static boolean sameMembership(List<StealthListProjection.Entry> a, List<StealthListProjection.Entry> b) {
        if (a.size() != b.size()) {
            return false;
        }
        Map<Long, StealthListProjection.Entry> byShip = new HashMap<>();
        for (StealthListProjection.Entry entry : b) {
            byShip.put(entry.engineId(), entry);
        }
        for (StealthListProjection.Entry entry : a) {
            StealthListProjection.Entry other = byShip.get(entry.engineId());
            if (other == null || other.mode() != entry.mode() || other.phase() != entry.phase()) {
                return false;
            }
        }
        return true;
    }

    private void sendStealthTo(ServerPlayer player, List<StealthListProjection.Entry> entries) {
        byte[] bytes = HullFieldWire.encodeStealth(new StealthListProjection(entries));
        if (HullFieldNetworking.send(player, HullFieldNetworking.STEALTH, bytes)) {
            bytesSent += bytes.length;
            channelBytes[2] += bytes.length;
        }
    }

    private void sendOccupancy(ServerPlayer player, long tick) {
        OptionalLong aboard = occupancy.aboard(player.getUUID())
                .flatMap(ships::engineIdFor).map(OptionalLong::of).orElse(OptionalLong.empty());
        List<Long> outline = new ArrayList<>();
        for (ShipKey ship : occupancy.outlineAuthorised(player.getUUID(), tick)) {
            ships.engineIdFor(ship).ifPresent(id -> {
                if (outline.size() < OccupancyProjection.MAX_OUTLINE) {
                    outline.add(id);
                }
            });
        }
        sentOutline.put(player.getUUID(), occupancy.outlineAuthorised(player.getUUID(), tick));
        byte[] bytes = HullFieldWire.encodeOccupancy(new OccupancyProjection(aboard, outline));
        if (HullFieldNetworking.send(player, HullFieldNetworking.OCCUPANCY, bytes)) {
            bytesSent += bytes.length;
            channelBytes[3] += bytes.length;
        }
        // What they are told of each ship changes with where they stand: tell them again.
        sentState.remove(player.getUUID());
    }

    private ShipOccupancy.Sample sample(ServerPlayer player) {
        Optional<ShipHandle> seated = ships.shipMountedBy(player).flatMap(this::handleOf);
        Optional<ShipHandle> candidate = ships.shipCarrying(player).flatMap(this::handleOf);
        return new ShipOccupancy.Sample(player.getUUID(), seated, candidate, bodyOf(player));
    }

    private Optional<ShipHandle> handleOf(ShipKey ship) {
        ShipResult<ShipHandle> handle = ships.directory().resolve(ship);
        return handle.isAvailable() ? Optional.of(handle.orElseThrow()) : Optional.empty();
    }

    private Optional<ShipFrame> frameOf(ShipKey ship) {
        Optional<ShipHandle> handle = handleOf(ship);
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        ShipResult<ShipFrame> frame = ships.state().frameOf(handle.orElseThrow());
        return frame.isAvailable() ? Optional.of(frame.orElseThrow()) : Optional.empty();
    }

    private HullFieldStateProjection state(long engineId, HullFieldPresentation value, boolean detail) {
        long now = fields.now();
        Optional<HullFieldStateProjection.Detail> details = Optional.empty();
        if (detail) {
            Map<dev.voidcraft.model.shield.ShieldRegion, HullFieldStateProjection.Section> sections =
                    new EnumMap<>(dev.voidcraft.model.shield.ShieldRegion.class);
            value.sections().forEach((region, section) -> sections.put(region,
                    new HullFieldStateProjection.Section(section.state(), section.band())));
            List<HullFieldStateProjection.Emitter> emitters = new ArrayList<>();
            for (HullFieldPresentation.Emitter emitter : value.emitters()) {
                if (emitters.size() == HullFieldStateProjection.MAX_EMITTERS) {
                    break;
                }
                emitters.add(new HullFieldStateProjection.Emitter(emitter.cell(), emitter.grade(), emitter.online(),
                        emitter.activationTick() < 0 ? HullFieldStateProjection.MAX_AGE
                                : HullFieldStateProjection.age(now - emitter.activationTick()),
                        Math.min(255, emitter.radius())));
            }
            List<HullFieldStateProjection.Field> fieldList = new ArrayList<>();
            int cellBudget = HullFieldStateProjection.MAX_TOTAL_FIELD_CELLS;
            for (HullFieldPresentation.Field field : value.fields()) {
                if (fieldList.size() == HullFieldStateProjection.MAX_FIELDS) {
                    break;
                }
                Map<BlockCell, Integer> cells = new LinkedHashMap<>();
                for (Map.Entry<BlockCell, Integer> cell : field.cells().entrySet()) {
                    if (cells.size() == HullFieldStateProjection.MAX_FIELD_CELLS || cellBudget == 0) {
                        break;
                    }
                    cellBudget--;
                    cells.put(cell.getKey(), Math.max(0, Math.min(255, cell.getValue())));
                }
                int formTicks = Math.max(0, Math.min(255, field.formTicks()));
                fieldList.add(new HullFieldStateProjection.Field(field.id(), field.nonce(), field.phase(),
                        field.band(), field.emitter(), field.arrival(),
                        HullFieldStateProjection.age(now - field.formStartTick()), formTicks,
                        Math.max(0, Math.min(formTicks, field.projectionTicks())), cells));
            }
            details = Optional.of(new HullFieldStateProjection.Detail(sections, emitters, fieldList));
        }
        return new HullFieldStateProjection(engineId, value.stealthMode(), value.stealthPhase(),
                HullFieldStateProjection.age(now - value.phaseStartTick()),
                Math.max(0, Math.min(HullFieldStateProjection.MAX_AGE, value.phaseTicks())), value.polarized(),
                details);
    }

    private static HullFieldEventProjection project(long engineId, HullFieldEvent event) {
        if (event instanceof HullFieldEvent.PolarizedImpact impact) {
            return new HullFieldEventProjection(engineId, HullFieldEventProjection.Kind.POLARIZED_IMPACT,
                    impact.point(), -1, impact.absorbed(), impact.band(), Optional.of(impact.section()));
        }
        if (event instanceof HullFieldEvent.FieldHit hit) {
            return new HullFieldEventProjection(engineId, HullFieldEventProjection.Kind.FIELD_HIT, hit.point(),
                    hit.cluster(), hit.absorbed(), hit.band(), Optional.empty());
        }
        if (event instanceof HullFieldEvent.FieldCollapse collapse) {
            return new HullFieldEventProjection(engineId, HullFieldEventProjection.Kind.FIELD_COLLAPSE,
                    centre(collapse.anchor()), collapse.cluster(), 0, HullFieldBand.DEPLETED, Optional.empty());
        }
        if (event instanceof HullFieldEvent.CellRepaired repaired) {
            return new HullFieldEventProjection(engineId, HullFieldEventProjection.Kind.CELL_REPAIRED,
                    centre(repaired.cell()), repaired.cluster(), 0, HullFieldBand.DEPLETED, Optional.empty());
        }
        if (event instanceof HullFieldEvent.CloakedHit hit) {
            return new HullFieldEventProjection(engineId, HullFieldEventProjection.Kind.CLOAKED_HIT, hit.point(), -1,
                    0, HullFieldBand.DEPLETED, Optional.empty());
        }
        if (event instanceof HullFieldEvent.FireExposure exposure) {
            return new HullFieldEventProjection(engineId, HullFieldEventProjection.Kind.FIRE_EXPOSURE,
                    centre(exposure.cell()), -1, 0, HullFieldBand.DEPLETED, Optional.empty());
        }
        HullFieldEvent.EmitterFailure failure = (HullFieldEvent.EmitterFailure) event;
        return new HullFieldEventProjection(engineId, HullFieldEventProjection.Kind.EMITTER_FAILURE,
                centre(failure.cell()), -1, 0, HullFieldBand.DEPLETED, Optional.empty());
    }

    private static ModelPoint centre(BlockCell cell) {
        return new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
    }

    private static String dimensionOf(ServerPlayer player) {
        return player.level().dimension().location().toString();
    }

    private static double distance(ServerPlayer player, WorldPoint point) {
        double dx = player.getX() - point.x();
        double dy = player.getY() - point.y();
        double dz = player.getZ() - point.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** The eye and the box's corners at head and knee height: every cell the body is in (as ADR-0107's probe). */
    private static List<WorldPoint> bodyOf(ServerPlayer player) {
        AABB box = player.getBoundingBox().deflate(0.05);
        List<WorldPoint> points = new ArrayList<>(9);
        points.add(new WorldPoint(player.getX(), player.getEyeY(), player.getZ()));
        for (double y : new double[] {player.getEyeY(), box.minY + 0.4}) {
            points.add(new WorldPoint(box.minX, y, box.minZ));
            points.add(new WorldPoint(box.minX, y, box.maxZ));
            points.add(new WorldPoint(box.maxX, y, box.minZ));
            points.add(new WorldPoint(box.maxX, y, box.maxZ));
        }
        return points;
    }
}
