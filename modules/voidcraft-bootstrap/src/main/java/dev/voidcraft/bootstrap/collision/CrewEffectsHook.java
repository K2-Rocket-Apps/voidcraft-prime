package dev.voidcraft.bootstrap.collision;

import dev.voidcraft.adapter.fabric.collision.CollisionEventNetworking;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.bootstrap.gravity.CrewGravityHook;
import dev.voidcraft.contract.collision.CrewJoltWire;
import dev.voidcraft.domain.collision.ContactEpisodeBook;
import dev.voidcraft.domain.collision.CrewEffects;
import dev.voidcraft.domain.collision.CrewJolt;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #681 (D5, ADR-0079 Amendment 5): after P8 has committed this tick's crash slices, each hull's admitted pulses
 * reach the players and the mobs aboard her, only while the {@code crewEffects} gate allows it in her dimension and
 * her damage protection does not refuse the contact. A player her field holds stands; one in her seat sits; one aboard
 * and held by nothing floats. A mob on her deck stands, one riding or in a seat sits. Effects are status effects and
 * vanilla damage: nobody is moved or teleported.
 */
public final class CrewEffectsHook {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/collision");
    private static final ModelVector DECK_UP = new ModelVector(0, 1, 0);
    private static final ModelVector NO_UP = new ModelVector(0, 0, 0);

    private final ContactEpisodeBook book;
    private final Supplier<CollisionConfig> config;
    private final BiFunction<ShipHandle, DamageProvenance, Optional<String>> protectedFrom;
    private final ReplicatedShips ships;
    private final Supplier<CrewGravityHook> gravity;
    private final CrewEffects effects;
    private long refused;
    private long gated;
    private long joltsSent;

    /**
     * @param book the episode book whose pulses this drains
     * @param config the collision configuration
     * @param protectedFrom why damage protection refuses a contact, empty when it allows it
     * @param ships the ship adapter
     * @param gravity the crew gravity hook, null while it is not running
     * @param effects the pure resolver
     */
    public CrewEffectsHook(ContactEpisodeBook book, Supplier<CollisionConfig> config,
            BiFunction<ShipHandle, DamageProvenance, Optional<String>> protectedFrom, ReplicatedShips ships,
            Supplier<CrewGravityHook> gravity, CrewEffects effects) {
        this.book = Objects.requireNonNull(book, "book");
        this.config = Objects.requireNonNull(config, "config");
        this.protectedFrom = Objects.requireNonNull(protectedFrom, "protectedFrom");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.gravity = Objects.requireNonNull(gravity, "gravity");
        this.effects = Objects.requireNonNull(effects, "effects");
    }

    /**
     * Drains this tick's pulses and applies them. Runs on the server thread after P8's commit.
     *
     * @param server the server
     * @param tick the simulation tick
     */
    public void tick(MinecraftServer server, long tick) {
        List<ContactEpisodeBook.CrewPulse> pulses = book.drainCrewPulses();
        if (pulses.isEmpty()) {
            return;
        }
        CollisionConfig rules = config.get();
        for (ContactEpisodeBook.CrewPulse pulse : pulses) {
            if (!rules.allows(CollisionGate.CREW_EFFECTS, pulse.pulse().episode().dimension())) {
                gated++;
                continue;
            }
            Optional<String> refusal = protectedFrom.apply(pulse.handle(), DamageProvenance.collision(pulse.source()));
            if (refusal.isPresent()) {
                refused++;
                LOG.info("crew {} episode={} refused: {}", pulse.ship(), pulse.pulse().episode().text(),
                        refusal.get());
                continue;
            }
            apply(server, pulse, tick);
        }
    }

    private void apply(MinecraftServer server, ContactEpisodeBook.CrewPulse pulse, long tick) {
        Optional<ShipFrame> frame = ships.state().frameOf(pulse.handle()).value();
        Optional<Long> engine = ships.engineIdFor(pulse.ship());
        if (frame.isEmpty() || engine.isEmpty()) {
            return;
        }
        CrewGravityHook held = gravity.get();
        List<CrewEffects.Crew> crew = new ArrayList<>();
        Map<UUID, LivingEntity> bodies = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator() || !player.isAlive()) {
                continue;
            }
            Optional<CrewEffects.Crew> member = locate(player, pulse.ship(), engine.get(), frame.get(), held);
            if (member.isPresent()) {
                crew.add(member.get());
                bodies.put(player.getUUID(), player);
            }
        }
        // After the players: only so many are assessed for one pulse, and a hold full of sheep must not come first.
        ModelVector worldUp = frame.get().toModel(new WorldVector(0, 1, 0));
        for (Mob mob : ships.mobsAboard(pulse.ship())) {
            crew.add(new CrewEffects.Crew(mob.getUUID(),
                    frame.get().toModel(new WorldPoint(mob.getX(), mob.getY(), mob.getZ())), worldUp,
                    mob.isPassenger() ? CrewJolt.Posture.SEATED : CrewJolt.Posture.STANDING));
            bodies.put(mob.getUUID(), mob);
        }
        for (CrewEffects.Felt felt : effects.resolve(pulse, crew, tick)) {
            LivingEntity body = bodies.get(felt.crew().id());
            CrewJolt.Outcome outcome = felt.outcome();
            if (outcome.tier() == CrewJolt.Tier.NONE && !(body instanceof ServerPlayer)) {
                continue;
            }
            LOG.info("crew {} {} {} {} felt={} absorbed={} health={} generator={} episode={} pulse={} tick={}",
                    pulse.ship(), nameOf(body), outcome.tier(), felt.crew().posture(),
                    String.format(Locale.ROOT, "%.2f", outcome.felt()),
                    String.format(Locale.ROOT, "%.2f", outcome.absorbed()),
                    String.format(Locale.ROOT, "%.2f", outcome.health()),
                    felt.generator().map(Object::toString).orElse("none"), pulse.pulse().episode().text(),
                    pulse.pulse().pulse(), tick);
            applyTier(body, outcome);
            if (outcome.tier() != CrewJolt.Tier.NONE && body instanceof ServerPlayer player) {
                // E2 (#684): the player's own client shakes by what they felt; nobody else is told.
                float sent = (float) Math.min(CrewJoltWire.MAX_FELT, Math.max(0, outcome.felt()));
                if (CollisionEventNetworking.sendJolt(player, CrewJoltWire.encode(
                        new CrewJoltWire.Jolt(sent, outcome.tier().ordinal())))) {
                    joltsSent++;
                }
            }
        }
    }

    private Optional<CrewEffects.Crew> locate(ServerPlayer player, ShipKey ship, long engine, ShipFrame frame,
            CrewGravityHook held) {
        if (held != null) {
            Optional<ModelPoint> feet = held.heldFeet(player, engine);
            if (feet.isPresent()) {
                return Optional.of(new CrewEffects.Crew(player.getUUID(), feet.get(),
                        DECK_UP,
                        player.getVehicle() != null ? CrewJolt.Posture.SEATED : CrewJolt.Posture.STANDING));
            }
        }
        ModelPoint at = frame.toModel(new WorldPoint(player.getX(), player.getY(), player.getZ()));
        if (ships.shipMountedBy(player).filter(ship::equals).isPresent()) {
            return Optional.of(new CrewEffects.Crew(player.getUUID(), at, DECK_UP, CrewJolt.Posture.SEATED));
        }
        if (ships.shipCarrying(player).filter(ship::equals).isPresent()) {
            return Optional.of(new CrewEffects.Crew(player.getUUID(), at, NO_UP, CrewJolt.Posture.WEIGHTLESS));
        }
        return Optional.empty();
    }

    private static String nameOf(LivingEntity body) {
        return body instanceof ServerPlayer player ? player.getGameProfile().getName()
                : EntityType.getKey(body.getType()).toString();
    }

    private static void applyTier(LivingEntity body, CrewJolt.Outcome outcome) {
        switch (outcome.tier()) {
            case NONE, JOLT -> {
                // A jolt is felt, not suffered: E2's shake and sound carry it.
            }
            case STAGGER -> body.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 30, 1, false,
                    false, true));
            case KNOCKDOWN -> knockdown(body);
            case INJURY -> {
                knockdown(body);
                if (outcome.health() > 0) {
                    body.hurt(body.level().damageSources().flyIntoWall(), (float) outcome.health());
                }
            }
        }
    }

    private static void knockdown(LivingEntity body) {
        body.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 60, 3, false, false, true));
        body.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 60, 0, false, false, true));
        body.addEffect(new MobEffectInstance(MobEffects.CONFUSION, 60, 0, false, false, true));
    }

    /** @return one line for {@code collision stats} */
    public String describe() {
        return effects.describe() + " gated=" + gated + " refused=" + refused + " jolts-sent=" + joltsSent;
    }
}
