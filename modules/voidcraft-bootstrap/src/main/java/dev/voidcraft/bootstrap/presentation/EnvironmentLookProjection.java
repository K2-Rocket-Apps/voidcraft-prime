package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.fabric.environment.EnvironmentNetworking;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.bootstrap.environment.EnvironmentHost;
import dev.voidcraft.contract.environment.EnvironmentLookWire;
import dev.voidcraft.model.environment.ExposureContext;
import dev.voidcraft.model.environment.FlareStatus;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Issue #1055: what the environment looks like, sent to the clients that may see it.
 *
 * <p>Every {@link #SEND_EVERY_TICKS} ticks each ship whose plating is hot, who is driving a re-entry sheath, or who
 * carries scorch marks is told to the players in her dimension within {@link #RANGE_METRES} of her who are not kept
 * from her by her stealth field (the hull field events' rule). Her scorch list travels only when it changed for that
 * player. Each player aboard a ship is told, alone, the dose rate reaching them and the flare in their sky, and told
 * once more when it falls to nothing. Every value is the engine's committed state; nothing here changes it.
 */
public final class EnvironmentLookProjection {

    /** How often looks are sent, ticks. */
    public static final int SEND_EVERY_TICKS = 10;

    /** How far from a ship a player is told her look. */
    public static final double RANGE_METRES = 512.0;

    /** A face cooler than this neither glows nor shimmers, so a ship at comfort sends nothing. */
    public static final double VISIBLE_CELSIUS = 120.0;

    /** Sunlight at which a re-entry sheath is full, solar constants. */
    public static final double FULL_PLASMA_SOLAR = 20.0;

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final Supplier<EnvironmentHost> host;
    private final BiPredicate<ShipKey, UUID> hidden;
    private final Function<ServerPlayer, Optional<ShipKey>> carrying;
    private final BiPredicate<ShipKey, ServerPlayer> exposed;
    private final Map<UUID, Map<ShipKey, Integer>> scorchSent = new HashMap<>();
    private final Map<UUID, Boolean> crewSent = new HashMap<>();
    private long looksSent;
    private long crewSentCount;
    private long bytes;

    /**
     * @param server the server
     * @param ships frames and client-facing ids
     * @param host the running engine, null while it is off
     * @param hidden whether a ship is hidden from a player
     * @param carrying the ship carrying a player
     * @param exposed whether a player aboard a ship stands outside every sealed room of hers
     */
    public EnvironmentLookProjection(MinecraftServer server, VsShipAdapter ships, Supplier<EnvironmentHost> host,
            BiPredicate<ShipKey, UUID> hidden, Function<ServerPlayer, Optional<ShipKey>> carrying,
            BiPredicate<ShipKey, ServerPlayer> exposed) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.host = Objects.requireNonNull(host, "host");
        this.hidden = Objects.requireNonNull(hidden, "hidden");
        this.carrying = Objects.requireNonNull(carrying, "carrying");
        this.exposed = Objects.requireNonNull(exposed, "exposed");
    }

    /**
     * One server tick.
     *
     * @param tick the server tick count
     */
    public void tick(long tick) {
        if (tick % SEND_EVERY_TICKS != 0L) {
            return;
        }
        EnvironmentHost engine = host.get();
        if (engine == null || !engine.running()) {
            return;
        }
        List<Placed> visible = new ArrayList<>();
        for (ShipHandle ship : ships.directory().activeShips()) {
            place(engine, ship).ifPresent(visible::add);
        }
        Map<UUID, List<EnvironmentLookWire.ShipLook>> batches = new HashMap<>();
        Map<UUID, ServerPlayer> recipients = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            String dimension = player.level().dimension().location().toString();
            List<Placed> near = new ArrayList<>();
            for (Placed placed : visible) {
                if (!placed.dimension().equals(dimension) || hidden.test(placed.ship(), player.getUUID())) {
                    continue;
                }
                double dx = player.getX() - placed.at().x();
                double dy = player.getY() - placed.at().y();
                double dz = player.getZ() - placed.at().z();
                double distance = dx * dx + dy * dy + dz * dz;
                if (distance <= RANGE_METRES * RANGE_METRES) {
                    near.add(placed.withDistance(distance));
                }
            }
            near.sort(Comparator.comparingDouble(Placed::distance));
            if (near.size() > EnvironmentLookWire.MAX_SHIPS) {
                near = near.subList(0, EnvironmentLookWire.MAX_SHIPS);
            }
            Map<ShipKey, Integer> sent = scorchSent.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
            // A ship this player no longer sees is forgotten here as the client forgets her, so her scorch list
            // travels again when she is back in sight.
            java.util.Set<ShipKey> inSight = new java.util.HashSet<>();
            near.forEach(placed -> inSight.add(placed.ship()));
            sent.keySet().retainAll(inSight);
            List<EnvironmentLookWire.ShipLook> looks = new ArrayList<>();
            for (Placed placed : near) {
                boolean withScorch = !Objects.equals(sent.get(placed.ship()), placed.scorchVersion());
                looks.add(placed.look(withScorch));
                if (withScorch) {
                    sent.put(placed.ship(), placed.scorchVersion());
                }
            }
            if (!looks.isEmpty()) {
                batches.put(player.getUUID(), looks);
                recipients.put(player.getUUID(), player);
            }
            crew(engine, player);
        }
        for (var entry : batches.entrySet()) {
            try {
                byte[] encoded = EnvironmentLookWire.encodeLooks(entry.getValue());
                if (EnvironmentNetworking.sendLook(recipients.get(entry.getKey()), encoded)) {
                    looksSent += entry.getValue().size();
                    bytes += encoded.length;
                }
            } catch (IllegalArgumentException tooLarge) {
                // The scorch lists of sixteen ships together can pass the packet ceiling: send them one at a time.
                for (EnvironmentLookWire.ShipLook look : entry.getValue()) {
                    byte[] single = EnvironmentLookWire.encodeLooks(List.of(look));
                    if (EnvironmentNetworking.sendLook(recipients.get(entry.getKey()), single)) {
                        looksSent++;
                        bytes += single.length;
                    }
                }
            }
        }
        scorchSent.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
        crewSent.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
    }

    private void crew(EnvironmentHost engine, ServerPlayer player) {
        Optional<ShipKey> aboard = carrying.apply(player);
        Optional<StellarExposure> exposure = aboard.flatMap(engine::exposure);
        double rate = aboard.isPresent() ? engine.crewRate(aboard, exposed.test(aboard.get(), player)) : 0.0;
        EnvironmentLookWire.CrewLook look = EnvironmentLookWire.CrewLook.NONE;
        if (exposure.isPresent()) {
            ExposureContext context = exposure.get().context();
            Optional<FlareStatus> flare = context.flare();
            boolean air = context.ambientCelsius().isPresent();
            look = new EnvironmentLookWire.CrewLook(
                    (int) Math.min(Integer.MAX_VALUE, Math.round(Math.max(0.0, rate))),
                    flare.map(status -> status.stage() == FlareStatus.Stage.ACTIVE ? 2 : 1).orElse(0),
                    (int) Math.min(Integer.MAX_VALUE, flare.map(FlareStatus::ticksRemaining).orElse(0L)),
                    flare.filter(status -> status.stage() == FlareStatus.Stage.ACTIVE)
                            .map(status -> Math.max(0, Math.min(1_000, (status.radiationPermille() - 1_000) / 3)))
                            .orElse(0),
                    air ? 0f : (float) context.towardX(), air ? 0f : (float) context.towardY(),
                    air ? 0f : (float) context.towardZ(),
                    air ? 0f : (float) exposure.get().solarMultiples());
        }
        boolean something = look.doseRateNanoGrayPerSecond() > 0 || look.flareStage() > 0;
        boolean wasSomething = crewSent.getOrDefault(player.getUUID(), false);
        if (!something && !wasSomething) {
            return;
        }
        byte[] encoded = EnvironmentLookWire.encodeCrew(look);
        if (EnvironmentNetworking.sendCrew(player, encoded)) {
            crewSentCount++;
            bytes += encoded.length;
            crewSent.put(player.getUUID(), something);
        }
    }

    private Optional<Placed> place(EnvironmentHost engine, ShipHandle ship) {
        ShipKey key = ship.ship();
        Map<ShieldRegion, Double> faces = engine.faceCelsius(key);
        Map<BlockCell, Long> scorch = engine.scorched(key);
        Optional<StellarExposure> exposure = engine.exposure(key);
        if (faces.isEmpty() || exposure.isEmpty()) {
            return Optional.empty();
        }
        boolean air = exposure.get().context().ambientCelsius().isPresent();
        int plasma = air ? (int) Math.max(0L, Math.min(1_000L,
                Math.round(exposure.get().solarMultiples() / FULL_PLASMA_SOLAR * 1_000.0))) : 0;
        double hottest = faces.values().stream().mapToDouble(Double::doubleValue).max().orElse(0.0);
        if (hottest < VISIBLE_CELSIUS && plasma == 0 && scorch.isEmpty()) {
            return Optional.empty();
        }
        var frame = ships.state().frameOf(ship);
        Optional<Long> engineId = ships.engineIdFor(key);
        if (!frame.isAvailable() || engineId.isEmpty()) {
            return Optional.empty();
        }
        ShipFrame at = frame.orElseThrow();
        int[] celsius = new int[6];
        for (ShieldRegion region : ShieldRegion.values()) {
            celsius[region.ordinal()] = celsius(faces.getOrDefault(region, 0.0));
        }
        ModelVector toward = ModelVector.ZERO;
        if (plasma > 0 && exposure.get().context().hasDirection()) {
            ExposureContext context = exposure.get().context();
            toward = at.toModel(new WorldVector(context.towardX(), context.towardY(), context.towardZ()));
            double length = toward.length();
            toward = length > 1e-9 ? toward.scaled(1.0 / length) : ModelVector.ZERO;
        }
        List<BlockCell> cells = new ArrayList<>(scorch.keySet());
        if (cells.size() > EnvironmentLookWire.MAX_SCORCH) {
            cells = cells.subList(cells.size() - EnvironmentLookWire.MAX_SCORCH, cells.size());
        }
        int[] flat = new int[cells.size() * 3];
        for (int i = 0; i < cells.size(); i++) {
            flat[i * 3] = cells.get(i).x();
            flat[i * 3 + 1] = cells.get(i).y();
            flat[i * 3 + 2] = cells.get(i).z();
        }
        String dimension = at.dimension().namespace() + ":" + at.dimension().path();
        double hull = engine.hullCelsius(key);
        return Optional.of(new Placed(key, engineId.get(), dimension, at.worldAnchor(), 0.0,
                celsius(Double.isNaN(hull) ? 0.0 : hull), celsius, plasma, (float) toward.x(), (float) toward.y(),
                (float) toward.z(), engine.scorchVersion(key), flat));
    }

    private static int celsius(double value) {
        return (int) Math.max(-300L, Math.min(EnvironmentLookWire.MAX_CELSIUS, Math.round(value)));
    }

    /** @return what was sent, for the diagnostics line */
    public String describe() {
        return "environment looks #1055: looks=" + looksSent + " crew=" + crewSentCount + " bytes=" + bytes;
    }

    private record Placed(ShipKey ship, long engineId, String dimension, WorldPoint at, double distance,
            int hullCelsius, int[] faceCelsius, int plasma, float plasmaX, float plasmaY, float plasmaZ,
            int scorchVersion, int[] scorch) {

        Placed withDistance(double squared) {
            return new Placed(ship, engineId, dimension, at, squared, hullCelsius, faceCelsius, plasma, plasmaX,
                    plasmaY, plasmaZ, scorchVersion, scorch);
        }

        EnvironmentLookWire.ShipLook look(boolean withScorch) {
            return new EnvironmentLookWire.ShipLook(engineId, hullCelsius, faceCelsius, plasma, plasmaX, plasmaY,
                    plasmaZ, scorchVersion, withScorch ? scorch : new int[0], withScorch);
        }
    }
}
