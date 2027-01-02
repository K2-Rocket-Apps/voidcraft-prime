package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.adapter.fabric.drone.RepairDroneEntity;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.PersonnelCombatTuning;
import dev.voidcraft.model.damage.PersonnelEffect;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.EntityImpactPort;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.IntSupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.CombatRules;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Minecraft's living bodies on an energy weapon's path (ADR-0149).
 *
 * <p><b>Finding them.</b> The segment is cut into pieces of at most {@link #PIECE_METRES}, each piece's box is asked
 * for living entities (only loaded entity sections are read; nothing loads a chunk), and each body's hitbox is clipped
 * against the whole segment, so a 480 m capital beam costs about thirty small queries, not one box the size of a
 * fleet. At most {@link PersonnelCombatTuning#MAX_BODIES_PER_SHOT} bodies are returned, nearest first.
 *
 * <p><b>What a body stops.</b> For a lethal shot, the least energy that kills it through its own armour, protection
 * enchantments, Resistance and absorption hearts, computed with vanilla's public combat formulas (the living entity's
 * own armour methods wear armour as a side effect, so they are not called to ask). For a stun shot, what is left of its
 * stun threshold. A body is never asked to stop more than {@link #MAX_CAPACITY}.
 *
 * <p><b>Who may be struck.</b> A spectator, a creative or otherwise invulnerable player, an invulnerable entity and
 * a marker armour stand are not bodies. A player struck by a player is struck only when
 * {@link ServerPlayer#canHarmPlayer} allows it (the server's PvP setting and team friendly fire); a player struck by
 * a ship's automation only when the server allows PvP at all. The installed {@link PersonnelHarmPolicy} adds the match
 * sides. A body that may not be struck is passed, not hit.
 */
public final class FabricEntityImpact implements EntityImpactPort {

    @Override
    public Optional<UUID> persistentActor(DimensionKey dimension, long bodyId) {
        var world = level(dimension);
        if (world == null || bodyId != (int) bodyId) return Optional.empty();
        return world.getEntity((int) bodyId) instanceof ServerPlayer player
                ? Optional.of(player.getUUID()) : Optional.empty();
    }

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/personal");

    /** The longest piece of a segment one entity query covers, in metres. */
    public static final double PIECE_METRES = 16.0;

    /** The most energy any one body is asked to stop. */
    public static final int MAX_CAPACITY = 4096;

    /** How far a hitbox is grown for a beam's own width, in metres. */
    private static final double BEAM_RADIUS_METRES = 0.1;

    private final MinecraftServer server;
    private final StunController stuns;
    private final PersonnelHarmPolicy policy;

    /**
     * @param server the running server
     * @param stuns where stun doses are kept
     * @param policy the server-composed harm rule beyond vanilla's
     */
    public FabricEntityImpact(MinecraftServer server, StunController stuns, PersonnelHarmPolicy policy) {
        this.server = Objects.requireNonNull(server, "server");
        this.stuns = Objects.requireNonNull(stuns, "stuns");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    @Override
    public List<BodyHit> bodiesOn(DimensionKey dimension, WorldPoint from, WorldPoint to, PersonnelEffect effect,
            Optional<UUID> shooter, Optional<DamageProvenance> provenance) {
        Objects.requireNonNull(effect, "effect");
        Objects.requireNonNull(shooter, "shooter");
        Objects.requireNonNull(provenance, "provenance");
        ServerLevel level = level(dimension);
        if (level == null || from.equals(to)) {
            return List.of();
        }
        Vec3 start = new Vec3(from.x(), from.y(), from.z());
        Vec3 end = new Vec3(to.x(), to.y(), to.z());
        double length = start.distanceTo(end);
        int pieces = Math.max(1, (int) Math.ceil(length / PIECE_METRES));
        Optional<ServerPlayer> attacker = provenance.flatMap(this::onlinePlayer);
        long now = level.getGameTime();
        Set<Integer> seen = new HashSet<>();
        List<BodyHit> found = new ArrayList<>();
        for (int piece = 0; piece < pieces; piece++) {
            Vec3 a = start.lerp(end, (double) piece / pieces);
            Vec3 b = start.lerp(end, (double) (piece + 1) / pieces);
            AABB box = new AABB(a, b).inflate(2.0);
            for (Entity entity : level.getEntities((Entity) null, box,
                    candidate -> candidate instanceof LivingEntity || candidate instanceof RepairDroneEntity)) {
                if (!seen.add(entity.getId())) {
                    continue;
                }
                if (entity instanceof ServerPlayer wearer && struckAtAll(wearer, shooter, provenance, attacker)) {
                    AegisServer.contact(wearer, start, end).ifPresent(found::add);
                }
                bodyOnRay(entity.getId(), entity.getBoundingBox(), start, end, length, () -> {
                    if (entity instanceof RepairDroneEntity drone) {
                        // Stun is biological. Hull explosions have their own committed fleet observer.
                        if (effect == PersonnelEffect.STUN || provenance.isEmpty()) {
                            return 0;
                        }
                        return PersonnelCombatTuning.energyFor(drone.exposedHealth(attacker, provenance.get()));
                    }
                    LivingEntity body = (LivingEntity) entity;
                    if (!struckAtAll(body, shooter, provenance, attacker)) {
                        return 0;
                    }
                    return Math.max(1, effect == PersonnelEffect.STUN ? stuns.capacity(body, now)
                            : lethalEnergy(body, source(level, attacker, from, false)));
                }).ifPresent(found::add);
            }
        }
        found.sort(Comparator.comparingDouble((BodyHit hit) -> hit.body().entry()));
        return found.size() > PersonnelCombatTuning.MAX_BODIES_PER_SHOT
                ? List.copyOf(found.subList(0, PersonnelCombatTuning.MAX_BODIES_PER_SHOT)) : List.copyOf(found);
    }

    /** A protected airframe contributes zero capacity and the ray keeps its energy. */
    static Optional<BodyHit> bodyOnRay(long id, AABB bounds, Vec3 start, Vec3 end, double length,
            IntSupplier capacity) {
        AABB hitbox = bounds.inflate(BEAM_RADIUS_METRES);
        Optional<Vec3> entered = hitbox.contains(start) ? Optional.of(start) : hitbox.clip(start, end);
        if (entered.isEmpty()) {
            return Optional.empty();
        }
        int absorb = Math.min(MAX_CAPACITY, capacity.getAsInt());
        if (absorb <= 0) {
            return Optional.empty();
        }
        Vec3 at = entered.get();
        double entry = Math.min(1.0, at.distanceTo(start) / length);
        return Optional.of(new BodyHit(new BodyInterception.Body(id, entry, absorb), new WorldPoint(at.x, at.y, at.z)));
    }

    @Override
    public List<BodyHit> bodiesWithin(DimensionKey dimension, WorldPoint centre, double radiusMetres,
            PersonnelEffect effect, Optional<DamageProvenance> provenance) {
        Objects.requireNonNull(centre, "centre");
        Objects.requireNonNull(effect, "effect");
        Objects.requireNonNull(provenance, "provenance");
        if (!(radiusMetres > 0.0) || !Double.isFinite(radiusMetres)) {
            return List.of();
        }
        ServerLevel level = level(dimension);
        if (level == null) {
            return List.of();
        }
        Vec3 mid = new Vec3(centre.x(), centre.y(), centre.z());
        AABB box = new AABB(mid, mid).inflate(radiusMetres);
        Optional<ServerPlayer> attacker = provenance.flatMap(this::onlinePlayer);
        long now = level.getGameTime();
        double radiusSq = radiusMetres * radiusMetres;
        List<BodyHit> found = new ArrayList<>();
        for (LivingEntity body : level.getEntitiesOfClass(LivingEntity.class, box, candidate -> true)) {
            if (!struckAtAll(body, Optional.empty(), provenance, attacker)) {
                continue;
            }
            Vec3 at = body.position();
            if (at.distanceToSqr(mid) > radiusSq || !clear(level, mid, body.getBoundingBox().getCenter(), body)) {
                continue;
            }
            int capacity = effect == PersonnelEffect.STUN
                    ? stuns.capacity(body, now)
                    : lethalEnergy(body, source(level, attacker, centre, true));
            int combined = Math.min(MAX_CAPACITY, Math.max(1, capacity));
            if (body instanceof ServerPlayer player) {
                combined += AegisServer.contact(player, mid, body.getBoundingBox().getCenter())
                        .map(entry -> entry.body().capacity()).orElse(0);
            }
            found.add(new BodyHit(new BodyInterception.Body(body.getId(), 0.0, combined),
                    new WorldPoint(at.x, at.y, at.z)));
        }
        found.sort(Comparator.comparingDouble(hit -> {
            WorldPoint p = hit.point();
            double dx = p.x() - centre.x();
            double dy = p.y() - centre.y();
            double dz = p.z() - centre.z();
            return dx * dx + dy * dy + dz * dz;
        }));
        // Scheduler caps to 16; bound here too so a direct caller cannot flood.
        int limit = Math.min(found.size(), 16);
        return List.copyOf(found.subList(0, limit));
    }

    @Override
    public List<BodyHit> splash(DimensionKey dimension, WorldPoint centre, double radius,
            Optional<DamageProvenance> provenance) {
        var world = level(dimension);
        if (world == null || radius <= 0) return List.of();
        var from = new Vec3(centre.x(), centre.y(), centre.z());
        var attacker = provenance.flatMap(this::onlinePlayer);
        var result = new ArrayList<BodyHit>();
        var box = new AABB(from, from).inflate(radius + 1.5);
        for (var player : world.getEntitiesOfClass(ServerPlayer.class, box)) {
            if (!struckAtAll(player, Optional.empty(), provenance, attacker)) continue;
            var to = player.getBoundingBox().getCenter();
            double distance = from.distanceTo(to);
            if (distance > radius + 1.5 || distance > 0 && !clear(world, from, to, player)) continue;
            Optional<BodyHit> contact = distance > 0 ? AegisServer.contact(player, from, to) : Optional.empty();
            if (contact.isPresent()) {
                var body = contact.get().body();
                double entry = distance * body.entry() / radius;
                if (entry <= 1) result.add(new BodyHit(new BodyInterception.Body(body.id(), entry,
                        body.capacity(), body.field()), contact.get().point(), new WorldPoint(to.x, to.y, to.z)));
            }
            if (distance <= radius) {
                int capacity = Math.max(1, lethalEnergy(player, source(world, attacker, centre, true)));
                result.add(new BodyHit(new BodyInterception.Body(player.getId(), distance / radius, capacity),
                        new WorldPoint(to.x, to.y, to.z)));
            }
        }
        result.sort(Comparator.comparingDouble(hit -> hit.body().entry()));
        return List.copyOf(result.subList(0, Math.min(result.size(), PersonnelCombatTuning.MAX_BODIES_PER_SHOT)));
    }

    /** Clip short loaded segments only. Never bring a missed or unloaded section into memory for a blast. */
    private static boolean clear(ServerLevel world, Vec3 from, Vec3 to, LivingEntity victim) {
        double distance = from.distanceTo(to);
        if (!Double.isFinite(distance) || distance > 1024) return false;
        int pieces = Math.max(1, (int) Math.ceil(distance / 16));
        for (int i = 0; i < pieces; i++) {
            Vec3 a = from.lerp(to, (double) i / pieces);
            Vec3 b = from.lerp(to, (double) (i + 1) / pieces);
            if (!world.hasChunksAt(net.minecraft.core.BlockPos.containing(a),
                    net.minecraft.core.BlockPos.containing(b))) return false;
            var clip = new net.minecraft.world.level.ClipContext(a, b,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE, victim);
            if (world.clip(clip).getType() != net.minecraft.world.phys.HitResult.Type.MISS) return false;
        }
        return true;
    }

    /** Called once for a vanilla-exposed player. The native share funds both surfaces in entry order. */
    public int terrainWarhead(ServerPlayer player, WorldPoint centre, int offered,
            Optional<DamageProvenance> provenance) {
        var attacker = provenance.flatMap(this::onlinePlayer);
        if (offered <= 0 || !struckAtAll(player, Optional.empty(), provenance, attacker)) return 0;
        var level = player.serverLevel();
        var from = new Vec3(centre.x(), centre.y(), centre.z());
        var to = player.getBoundingBox().getCenter();
        int field = AegisServer.contact(player, from, to).map(hit -> hit.body().capacity()).orElse(0);
        int body = Math.max(1, lethalEnergy(player, source(level, attacker, centre, true)));
        int share = (int) Math.min(offered, (long) field + body);
        var key = level.dimension().location();
        return radial(new DimensionKey(key.getNamespace(), key.getPath()), player.getId(), share, centre, provenance);
    }

    @Override
    public int radial(DimensionKey dimension, long id, int eu, WorldPoint origin,
            Optional<DamageProvenance> provenance) {
        var world = level(dimension);
        int absorbed = 0;
        if (world != null && world.getEntity((int) id) instanceof ServerPlayer p) {
            if (!struckAtAll(p, Optional.empty(), provenance, provenance.flatMap(this::onlinePlayer))) return 0;
            var hit = AegisServer.contact(p, new Vec3(origin.x(), origin.y(), origin.z()),
                    p.getBoundingBox().getCenter());
            if (hit.isPresent()) {
                var body = hit.get().body();
                int paid = Math.min(eu, body.capacity());
                if (AegisServer.apply(p, new BodyInterception.Share(body, paid), true, true)) absorbed = paid;
            }
        }
        try {
            if (eu > absorbed && strike(dimension, id, eu - absorbed, PersonnelEffect.LETHAL,
                    origin, provenance, true)) return eu;
        } catch (RuntimeException failed) {
            LOG.warn("Radial body strike failed after {} EU field absorption", absorbed, failed);
        }
        return absorbed;
    }

    @Override
    public Optional<FieldDebit> reserve(DimensionKey dimension, BodyInterception.Share share, boolean heavy) {
        var world = level(dimension);
        if (world == null || !(world.getEntity((int) share.body().id()) instanceof ServerPlayer player)) {
            return Optional.empty();
        }
        return AegisServer.reserve(player, share, heavy);
    }

    @Override
    public boolean valid(DimensionKey dimension, BodyInterception.Share share) {
        if (share.body().field().isEmpty()) return true;
        var world = level(dimension);
        return world != null && world.getEntity((int) share.body().id()) instanceof ServerPlayer p
                && AegisServer.apply(p, share, false, false);
    }

    @Override
    public boolean valid(DimensionKey dimension, BodyInterception.Share share, PersonnelEffect effect,
            WorldPoint origin, Optional<DamageProvenance> provenance, boolean shipBeam) {
        var world = level(dimension);
        if (world == null) return false;
        var entity = world.getEntity((int) share.body().id());
        var attacker = provenance.flatMap(this::onlinePlayer);
        if (entity instanceof RepairDroneEntity drone) {
            return share.body().field().isEmpty() && effect == PersonnelEffect.LETHAL && provenance.isPresent()
                    && PersonnelCombatTuning.energyFor(drone.exposedHealth(attacker, provenance.orElseThrow()))
                            >= share.absorbed();
        }
        if (!(entity instanceof LivingEntity body)
                || !struckAtAll(body, Optional.empty(), provenance, attacker)) return false;
        if (share.body().field().isPresent()) return valid(dimension, share);
        var damage = source(world, attacker, origin, shipBeam);
        if (effect == PersonnelEffect.LETHAL && body.isInvulnerableTo(damage)) return false;
        int capacity = effect == PersonnelEffect.STUN ? stuns.capacity(body, world.getGameTime())
                : lethalEnergy(body, damage);
        return Math.max(1, capacity) >= share.absorbed();
    }

    @Override
    public boolean commit(DimensionKey dimension, BodyInterception.Share share, PersonnelEffect effect,
            WorldPoint origin, Optional<DamageProvenance> provenance, boolean shipBeam, boolean ax) {
        if (share.body().field().isEmpty()) {
            return strike(dimension, share.body().id(), share.absorbed(), effect, origin, provenance, shipBeam);
        }
        var world = level(dimension);
        return world != null && world.getEntity((int) share.body().id()) instanceof ServerPlayer p
                && AegisServer.apply(p, share, true, shipBeam || ax);
    }

    @Override
    public boolean strike(DimensionKey dimension, long bodyId, int energy, PersonnelEffect effect, WorldPoint from,
            Optional<DamageProvenance> provenance, boolean shipBeam) {
        if (energy <= 0 || bodyId < Integer.MIN_VALUE || bodyId > Integer.MAX_VALUE) {
            return false;
        }
        ServerLevel level = level(dimension);
        if (level == null) {
            return false;
        }
        Entity entity = level.getEntity((int) bodyId);
        if (entity instanceof RepairDroneEntity drone) {
            return effect == PersonnelEffect.LETHAL && provenance.isPresent()
                    && drone.strike(provenance.flatMap(this::onlinePlayer), provenance.get(),
                            (int) Math.ceil(PersonnelCombatTuning.healthFor(energy)));
        }
        Optional<ServerPlayer> attacker = provenance.flatMap(this::onlinePlayer);
        if (!(entity instanceof LivingEntity body)
                || !struckAtAll(body, Optional.empty(), provenance, attacker)) return false;
        boolean applied;
        if (effect == PersonnelEffect.STUN) {
            boolean incapacitated = stuns.apply(body, energy, level.getGameTime());
            applied = true;
            log(body, energy, effect, shipBeam, incapacitated ? "incapacitated" : "dosed");
            return applied;
        }
        DamageSource source = source(level, attacker, from, shipBeam);
        // A beam is not a melee swing: the ten-tick hurt cooldown would swallow a second discharge in the same breath.
        body.invulnerableTime = 0;
        float before = body.getHealth();
        applied = body.hurt(source, PersonnelCombatTuning.healthFor(energy));
        log(body, energy, effect, shipBeam, String.format(java.util.Locale.ROOT, "health %.1f -> %.1f%s", before,
                body.getHealth(), body.isAlive() ? "" : " killed"));
        return applied;
    }

    private static void log(LivingEntity body, int energy, PersonnelEffect effect, boolean shipBeam, String what) {
        String line = String.format(java.util.Locale.ROOT, "PERSONNEL %s %s took %d EU (%s, %s): %s",
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(body.getType()), body.getUUID(),
                energy, effect, shipBeam ? "ship beam" : "handheld", what);
        if (PersonalWeaponServer.DIAGNOSTICS) {
            LOG.info(line);
        } else {
            LOG.debug(line);
        }
    }

    /**
     * The least energy that kills a body through its armour, protection, Resistance and absorption.
     *
     * @param body the body
     * @param source the damage it would take
     * @return EU, at least 1
     */
    static int lethalEnergy(LivingEntity body, DamageSource source) {
        double needed = body.getHealth() + body.getAbsorptionAmount();
        if (!(needed > 0.0)) {
            return 1;
        }
        float armour = body.getArmorValue();
        float toughness = (float) body.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        int protection = EnchantmentHelper.getDamageProtection(body.getArmorSlots(), source);
        int resistance = body.hasEffect(MobEffects.DAMAGE_RESISTANCE)
                ? body.getEffect(MobEffects.DAMAGE_RESISTANCE).getAmplifier() + 1 : 0;
        if (resistance >= 5) {
            return MAX_CAPACITY;
        }
        double low = 0.0;
        double high = PersonnelCombatTuning.healthFor(MAX_CAPACITY);
        if (afterAll(high, armour, toughness, protection, resistance) < needed) {
            return MAX_CAPACITY;
        }
        for (int step = 0; step < 32; step++) {
            double mid = (low + high) / 2.0;
            if (afterAll(mid, armour, toughness, protection, resistance) >= needed) {
                high = mid;
            } else {
                low = mid;
            }
        }
        return Math.min(MAX_CAPACITY, PersonnelCombatTuning.energyFor(high));
    }

    /** Vanilla's armour, then Resistance, then protection: the order {@code LivingEntity.actuallyHurt} applies. */
    static double afterAll(double damage, float armour, float toughness, int protection, int resistance) {
        double after = CombatRules.getDamageAfterAbsorb((float) damage, armour, toughness);
        after = after * (25 - resistance * 5) / 25.0;
        return CombatRules.getDamageAfterMagicAbsorb((float) after, protection);
    }

    private boolean struckAtAll(LivingEntity body, Optional<UUID> shooter, Optional<DamageProvenance> provenance,
            Optional<ServerPlayer> attacker) {
        if (!body.isAlive() || body.isSpectator() || body.isInvulnerable()
                || shooter.filter(body.getUUID()::equals).isPresent()) {
            return false;
        }
        if (body instanceof ArmorStand stand && stand.isMarker()) {
            return false;
        }
        if (body instanceof Player player) {
            if (player.getAbilities().invulnerable) {
                return false;
            }
            if (attacker.isPresent()) {
                if (attacker.orElseThrow() != player && !attacker.orElseThrow().canHarmPlayer(player)) {
                    return false;
                }
            } else if (!server.isPvpAllowed() && provenance.isPresent()) {
                // Somebody fired it but nobody online is at the trigger (a ship's automation, or a shooter who logged
                // off while the shot was in flight): on a server without PvP it harms no player.
                return false;
            }
        }
        return policy.mayHarm(provenance, attacker, body);
    }

    private DamageSource source(ServerLevel level, Optional<ServerPlayer> attacker, WorldPoint from,
            boolean shipBeam) {
        ResourceKey<DamageType> type = shipBeam ? PersonalCombatKeys.SHIP_BEAM : PersonalCombatKeys.PHASER;
        var holder = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(type);
        if (attacker.isPresent() && !shipBeam) {
            return new DamageSource(holder, attacker.orElseThrow(), attacker.orElseThrow());
        }
        if (attacker.isPresent()) {
            // A ship's beam: the gunner is credited, but the beam is not the gunner, who may be on a bridge hundreds of
            // metres away; no direct entity, so no knockback or facing test toward the gunner's seat.
            return new DamageSource(holder, null, attacker.orElseThrow());
        }
        return new DamageSource(holder, new Vec3(from.x(), from.y(), from.z()));
    }

    private Optional<ServerPlayer> onlinePlayer(DamageProvenance provenance) {
        for (ServerPlayer candidate : server.getPlayerList().getPlayers()) {
            if (ActorKeys.fromUuid(candidate.getUUID()).equals(provenance.actor())) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation id = level.dimension().location();
            if (id.getNamespace().equals(dimension.namespace()) && id.getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }
}
