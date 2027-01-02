package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.damage.BodyInterception;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import dev.voidcraft.model.personal.Projector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.EntityImpactPort;
import dev.voidcraft.model.damage.PersonnelCombatTuning;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.projectile.Projectile;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleFactory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleRegistry;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;

public final class AegisServer {
    public static final ResourceLocation ACTION = PersonalCombatIds.id("aegis_action");
    public static final ResourceLocation STATE = PersonalCombatIds.id("aegis_state");
    static Projector.Rules rules = Projector.DEFAULT;
    private static Projector.FieldLimits limits = new Projector.FieldLimits(360, 1);
    private static GameRules.Key<GameRules.BooleanValue> enabled;
    private static final java.util.Set<UUID> queued = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static java.util.function.Function<ServerPlayer, Optional<ProjectorFrame>> deck = p -> Optional.empty();
    private static Predicate<ServerPlayer> allowed = p -> false;
    private static final Map<UUID, Long> nextAction = new HashMap<>();
    private static final Map<UUID, Lease> held = new HashMap<>();

    private AegisServer() {}

    public static void install(Predicate<ServerPlayer> rule,
            java.util.function.Function<ServerPlayer, Optional<ProjectorFrame>> aboard) {
        deck = aboard;
        allowed = rule;
    }

    private static int setting(String key, int fallback) {
        return Integer.parseInt(System.getProperty("voidcraft.aegis." + key, Integer.toString(fallback)));
    }

    /** Fabric game-rule factories require the loader's transformed Minecraft classes. */
    public static void registerRule() {
        enabled = GameRuleRegistry.register("voidcraftAegis", GameRules.Category.PLAYER,
                GameRuleFactory.createBooleanRule(true));
    }

    static void register() {
        var item = Registry.register(BuiltInRegistries.ITEM, PersonalCombatIds.id("personal_shield_projector"),
                new ProjectorItem());
        net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents.modifyEntriesEvent(CreativeModeTabs.COMBAT)
                .register(entries -> entries.accept(item));
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            limits = new Projector.FieldLimits(setting("protectionDegrees", 360), setting("maxConcurrent", 1));
            rules = new Projector.Rules(setting("capacity", 60), setting("cell", 300), setting("regen", 5),
                    setting("maintenance", 1), setting("delayTicks", 60), setting("lockTicks", 120),
                    setting("activation", 5), setting("trip", 100), setting("reset", 40),
                    setting("cooling", 1), setting("heatPerEU", 2));
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            held.clear();
            nextAction.clear();
            queued.clear();
            deck = p -> Optional.empty();
            allowed = p -> false;
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> server.execute(() -> {
            UUID id = handler.player.getUUID();
            Lease old = held.get(id);
            if (old != null && old.owner != handler.player) return;
            nextAction.remove(id);
            if (old != null) {
                held.remove(id);
                old.revoke();
            }
        }));
        ServerPlayNetworking.registerGlobalReceiver(ACTION, (server, p, handler, buf, response) -> {
            if (buf.readableBytes() != 24 || !queued.add(p.getUUID())) return;
            UUID nonce = buf.readUUID();
            long sequence = buf.readLong();
            server.execute(() -> {
                queued.remove(p.getUUID());
                Lease l = held.get(p.getUUID());
                if (l == null || !nonce.equals(l.nonce)) return;
                if (!l.valid(p) || !PersonalWeaponServer.canAct(p, false)
                        || sequence <= l.sequence || l.now() < nextAction.getOrDefault(p.getUUID(), 0L)) return;
                nextAction.put(p.getUUID(), l.now() + 6);
                l.sequence = sequence;
                l.toggle();
            });
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> {
            for (var player : server.getPlayerList().getPlayers()) {
                UUID id = player.getUUID();
                var l = held.get(id);
                var itemHeld = hand(player);
                if (l != null && !l.valid(player)) {
                    l.revoke();
                    held.remove(id);
                    l = null;
                }
                if (itemHeld.isEmpty()) continue;
                if (l == null) {
                    l = new Lease(player, itemHeld);
                    held.put(id, l);
                }
                l.update();
            }
        });
    }

    private static ItemStack hand(ServerPlayer p) {
        var main = p.getMainHandItem();
        var off = p.getOffhandItem();
        boolean a = main.getItem() instanceof ProjectorItem;
        if (limits.maxConcurrent() == 0 || !ProjectorItem.compatible(main, off)
                || p.isRemoved() || !p.isAlive() || p.isSpectator()
                || !p.level().getGameRules().getBoolean(enabled)
                || !allowed.test(p)) return ItemStack.EMPTY;
        return a ? main : off;
    }

    /** Sweep ordinary arrows before the vanilla hitbox test, including slow shots and grazes. */
    public static int intercept(net.minecraft.world.entity.projectile.AbstractArrow arrow, int paidBefore,
            java.util.function.IntUnaryOperator critical) {
        if (!(arrow instanceof net.minecraft.world.entity.projectile.Arrow
                || arrow instanceof net.minecraft.world.entity.projectile.SpectralArrow)) return paidBefore;
        return sweep(arrow, paidBefore, critical, null, point -> arrow.discard());
    }

    /** A fully intercepted trident remains recoverable. Its holder still owns the item. */
    public static int interceptTrident(net.minecraft.world.entity.projectile.ThrownTrident shot, ItemStack stack,
            int paidBefore, java.util.function.Consumer<Vec3> stop) {
        return sweep(shot, paidBefore, bound -> 0, stack, stop);
    }

    private static int sweep(net.minecraft.world.entity.projectile.AbstractArrow arrow, int paidBefore,
            java.util.function.IntUnaryOperator critical, ItemStack trident, java.util.function.Consumer<Vec3> halt) {
        if (held.isEmpty() || arrow.isRemoved() || arrow.isNoPhysics()
                || !(arrow.level() instanceof net.minecraft.server.level.ServerLevel level)) return paidBefore;
        Vec3 motion = arrow.getDeltaMovement();
        double speed = motion.length();
        if (speed < .001 || speed > 32 || !Double.isFinite(speed)) return paidBefore;
        var from = arrow.position();
        var end = from.add(motion);
        if (!level.hasChunksAt(net.minecraft.core.BlockPos.containing(from),
                net.minecraft.core.BlockPos.containing(end))) return paidBefore;
        var wall = level.clip(new net.minecraft.world.level.ClipContext(from, end,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE, arrow));
        var stop = wall.getLocation();
        var candidates = new java.util.ArrayList<EntityImpactPort.BodyHit>();
        double first = 1;
        var area = new net.minecraft.world.phys.AABB(from, stop).inflate(2);
        for (var e : level.getEntities(arrow, area, test -> test.isPickable() && !test.isSpectator())) {
            if (e == arrow.getOwner()) continue;
            if (e instanceof ServerPlayer p) {
                if (p.isInvulnerable() || p.getAbilities().invulnerable || !p.isAlive()
                        || arrow.getOwner() instanceof ServerPlayer shooter && !shooter.canHarmPlayer(p)) continue;
                contact(p, from, stop).ifPresent(candidates::add);
            }
            var body = e.getBoundingBox().inflate(.3).clip(from, stop);
            if (body.isPresent()) first = Math.min(first, from.distanceTo(body.get()) / from.distanceTo(stop));
        }
        if (candidates.isEmpty()) return paidBefore;
        double cutoff = first;
        if (candidates.stream().noneMatch(hit -> hit.body().entry() < cutoff)) return paidBefore;
        double damage;
        if (trident != null) {
            damage = 8.0F + net.minecraft.world.item.enchantment.EnchantmentHelper.getDamageBonus(
                    trident, net.minecraft.world.entity.MobType.UNDEFINED);
        } else {
            int base = (int) Math.ceil((float) speed * arrow.getBaseDamage());
            if (base <= 0) return paidBefore;
            int bonus = arrow.isCritArrow() ? critical.applyAsInt(base / 2 + 2) : 0;
            damage = Math.min(Integer.MAX_VALUE, (long) base + bonus);
        }
        int offered = PersonnelCombatTuning.remainingProjectileEnergy(damage, paidBefore);
        if (offered == 0) {
            halt.accept(from);
            return paidBefore;
        }
        var result = BodyInterception.distribute(offered,
                candidates.stream().map(EntityImpactPort.BodyHit::body).toList(), cutoff,
                share -> level.getEntity((int) share.body().id()) instanceof ServerPlayer p
                        && apply(p, share, true, false));
        int paid = offered - result.remaining();
        if (result.stopped()) halt.accept(from.lerp(stop, result.stoppedAt()));
        return (int) Math.min(Integer.MAX_VALUE, (long) paidBefore + paid);
    }

    /** Only physical vanilla sources. Voidcraft types already went through the EU ledger. */
    public static float physical(ServerPlayer p, DamageSource source, float amount) {
        if (!held.containsKey(p.getUUID()) || !(amount > 0) || !Float.isFinite(amount)
                || p.isInvulnerable() || p.getAbilities().invulnerable || p.isSpectator()) return amount;
        if (source.getEntity() instanceof ServerPlayer attacker && !attacker.canHarmPlayer(p)) return amount;
        Vec3 from;
        int incoming = PersonnelCombatTuning.energyFor(amount);
        if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            var exposure = dev.voidcraft.adapter.fabric.damage.VanillaExplosionIngressBridge.exposure(source);
            from = exposure.map(context -> new Vec3(context.centre().x(), context.centre().y(),
                    context.centre().z())).orElseGet(source::getSourcePosition);
            // The vanilla minimum at zero exposure remains ordinary damage. It is not a field hit.
            if (from != null && exposure.isPresent()
                    && net.minecraft.world.level.Explosion.getSeenPercent(from, p) <= 0) return amount;
        } else if (source.is(DamageTypeTags.IS_PROJECTILE) && source.getDirectEntity() instanceof Projectile shot) {
            if (shot instanceof net.minecraft.world.entity.projectile.Arrow
                    || shot instanceof net.minecraft.world.entity.projectile.SpectralArrow
                    || shot instanceof net.minecraft.world.entity.projectile.ThrownTrident) return amount;
            from = new Vec3(shot.xo, shot.yo, shot.zo);
        } else if ((source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK)
                || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO)) && source.getDirectEntity() != null) {
            from = source.getDirectEntity().getEyePosition();
        } else return amount;
        if (from == null) return amount;
        var hit = contact(p, from, p.getBoundingBox().getCenter());
        if (hit.isEmpty()) return amount;
        var body = hit.get().body();
        int eu = Math.min(body.capacity(), incoming);
        if (eu < 1 || !apply(p, new BodyInterception.Share(body, eu), true, false)) return amount;
        return Math.max(0, amount - PersonnelCombatTuning.healthFor(eu));
    }

    static Optional<EntityImpactPort.BodyHit> contact(ServerPlayer player, Vec3 start, Vec3 end) {
        Lease l = held.get(player.getUUID());
        if (l == null || !l.valid(player) || l.state.available() == 0) return Optional.empty();
        double entry = l.frame().entry(start, end);
        if (!(entry > 0 && entry <= 1)) return Optional.empty();
        var hit = start.lerp(end, entry);
        var point = new WorldPoint(hit.x, hit.y, hit.z);
        var contact = new BodyInterception.Contact(l.id, point);
        var body = new BodyInterception.Body(player.getId(), entry, l.state.available(), Optional.of(contact));
        return Optional.of(new EntityImpactPort.BodyHit(body, point));
    }

    static boolean apply(ServerPlayer p, BodyInterception.Share share, boolean commit, boolean heavy) {
        var l = held.get(p.getUUID());
        var part = share.body().field().orElseThrow();
        if (l == null || !l.valid(p) || !l.id.equals(part.device()) || share.absorbed() > l.state.available()
                || share.body().capacity() != l.state.available()) {
            return false;
        }
        if (commit) reserve(l, share, heavy).publish();
        return true;
    }

    static Optional<EntityImpactPort.FieldDebit> reserve(ServerPlayer p, BodyInterception.Share share, boolean heavy) {
        if (!apply(p, share, false, heavy)) return Optional.empty();
        return Optional.of(reserve(held.get(p.getUUID()), share, heavy));
    }

    private static EntityImpactPort.FieldDebit reserve(Lease l, BodyInterception.Share share, boolean heavy) {
        var point = share.body().field().orElseThrow().point();
        var frame = l.frame();
        var direction = frame.shape().direction(frame.local(new Vec3(point.x(), point.y(), point.z())));
        var before = l.state;
        var after = before.absorb(share.absorbed(), rules);
        l.state = after;
        ProjectorItem.save(l.item, after);
        return new EntityImpactPort.FieldDebit() {
            private boolean closed;

            @Override
            public void rollback() {
                if (closed) return;
                closed = true;
                l.state = before;
                ProjectorItem.save(l.item, before);
            }

            @Override
            public void publish() {
                if (closed) return;
                closed = true;
                if (after.unlockAt() > l.now() || after.tripped()) {
                    WearerLock.get(l.owner).block(l.owner, Math.max(after.unlockAt(),
                            l.now() + (after.heat() - rules.reset() + rules.cooling() - 1) / rules.cooling()));
                }
                if (PersonalWeaponServer.DIAGNOSTICS) {
                    org.slf4j.LoggerFactory.getLogger("voidcraft/aegis").info(
                            "PS01 absorbed={} remaining={} cell={} heat={} state={} at={}", share.absorbed(),
                            after.field(), after.charge(), after.heat(), after.phase(rules), point);
                }
                try {
                    if (l.valid(l.owner)) l.send(share.absorbed(), heavy, direction);
                } catch (RuntimeException lost) {
                    org.slf4j.LoggerFactory.getLogger("voidcraft/aegis").warn("Lost field presentation", lost);
                }
            }
        };
    }

    private static final class Lease {
        final UUID nonce = UUID.randomUUID();
        final java.util.Set<ServerPlayer> viewers = new java.util.HashSet<>();
        final ServerPlayer owner;
        final ItemStack item;
        final UUID id;
        final ResourceLocation dimension;
        Projector.State state;
        long sequence, sent, disclosed;
        int visibleIntegrity = -1;
        int flashes;
        Projector.Phase last;

        Lease(ServerPlayer p, ItemStack stack) {
            owner = p;
            item = stack;
            id = ProjectorItem.identity(stack);
            dimension = p.level().dimension().location();
            state = ProjectorItem.read(stack, now());
        }

        long now() {
            return owner.serverLevel().getServer().overworld().getGameTime();
        }

        boolean valid(ServerPlayer p) {
            return owner == p && dimension.equals(p.level().dimension().location()) && item == hand(p)
                    && item.getCount() == 1 && id.equals(ProjectorItem.identity(item));
        }

        ProjectorFrame frame() {
            var aboard = deck.apply(owner);
            if (aboard.isPresent()) return aboard.get();
            Vec3 pos = owner.position();
            return ProjectorFrame.of(owner, new Matrix4d().translation(pos.x, pos.y, pos.z)
                    .rotateY(Math.toRadians(-owner.getYRot())));
        }

        void toggle() {
            if (state.enabled()) state = state.off();
            else if (owner.isShiftKeyDown()) exchange();
            else {
                if (!WearerLock.get(owner).blocked(owner, now())) state = state.activate(rules);
                if (!state.enabled()) {
                    owner.displayClientMessage(Component.translatable("voidcraft.aegis.denied"), true);
                }
            }
            ProjectorItem.save(item, state);
            send(0, false, null);
        }

        void exchange() {
            var inventory = owner.getInventory();
            var tuning = PersonalWeaponTuning.forFamily(PersonalWeaponFamily.RIFLE);
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                var pack = inventory.getItem(slot);
                if (!pack.is(PersonalCombatRegistrations.RIFLE_CELL) || pack.getCount() != 1) continue;
                long available = PersonalWeaponStacks.cellCharge(pack, tuning);
                int delta = (int) Math.min(available, rules.cell() * 1000L - state.charge());
                if (delta <= 0) continue;
                PersonalWeaponStacks.setCellCharge(pack, available - delta);
                state = state.withCharge(state.charge() + delta);
                inventory.setChanged();
                return;
            }
        }

        void update() {
            flashes = 0;
            viewers.removeIf(viewer -> {
                if (eligible(viewer)) return false;
                hide(viewer);
                return true;
            });
            var before = state;
            state = state.advance(now(), rules);
            if (before.enabled() || before.heat() != state.heat()) ProjectorItem.save(item, state);
            if (last != state.phase(rules) || now() - sent >= (state.enabled() ? 5 : 30)) {
                send(0, false, null);
            }
        }

        boolean eligible(ServerPlayer viewer) {
            return !viewer.isRemoved() && viewer.level() == owner.level() && viewer.distanceToSqr(owner) <= 4096
                    && !owner.isInvisibleTo(viewer) && PersonalWeaponServer.visible(viewer, owner);
        }

        void hide(ServerPlayer viewer) {
            if (viewer.isRemoved() || !ServerPlayNetworking.canSend(viewer, STATE)) return;
            var buf = PacketByteBufs.create();
            buf.writeInt(owner.getId());
            buf.writeUUID(owner.getUUID());
            // The lease ends immediately. A dying holder may finish the already
            // disclosed collapse at its last position, even before vanilla syncs HP.
            if (owner.isDeadOrDying() && (viewer == owner || eligible(viewer))) buf.writeBoolean(true);
            ServerPlayNetworking.send(viewer, STATE, buf);
        }

        void revoke() {
            viewers.forEach(this::hide);
            hide(owner);
        }

        void send(int eu, boolean heavy, dev.voidcraft.model.space.ModelVector dir) {
            if (eu > 0 && ++flashes > 4 && state.available() > 0) return;
            // Holders see paid battery updates. Observers only need motion, changed visuals and a heartbeat.
            boolean changed = eu > 0 || last != state.phase(rules) || visibleIntegrity != state.field();
            last = state.phase(rules);
            sent = now();
            sendTo(owner, eu, heavy, dir);
            if (!changed && sent - disclosed < 20 && deck.apply(owner).isEmpty()) return;
            disclosed = sent;
            visibleIntegrity = state.field();
            for (var viewer : PlayerLookup.tracking(owner)) {
                if (viewer != owner && eligible(viewer)) {
                    viewers.add(viewer);
                    sendTo(viewer, eu, heavy, dir);
                }
            }
        }

        void sendTo(ServerPlayer viewer, int eu, boolean heavy, dev.voidcraft.model.space.ModelVector dir) {
            if (!ServerPlayNetworking.canSend(viewer, STATE)) return;
            var buf = PacketByteBufs.create();
            buf.writeInt(owner.getId());
            buf.writeUUID(owner.getUUID());
            buf.writeByte(last.ordinal()).writeBoolean(state.enabled()).writeInt(eu).writeBoolean(heavy);
            buf.writeFloat(dir == null ? 0 : (float) dir.x());
            buf.writeFloat(dir == null ? 0 : (float) dir.y());
            buf.writeFloat(dir == null ? 0 : (float) dir.z());
            buf.writeFloat(state.field() / (1000f * rules.capacity()));
            buf.writeInt((int) Math.max(0, state.readyAt() - sent));
            buf.writeInt((int) Math.max(0, state.unlockAt() - sent));
            var pose = deck.apply(owner);
            buf.writeBoolean(pose.isPresent());
            if (pose.isPresent()) {
                var mat = pose.get().place();
                var q = mat.getNormalizedRotation(new org.joml.Quaterniond());
                buf.writeFloat((float) q.x).writeFloat((float) q.y).writeFloat((float) q.z).writeFloat((float) q.w);
                buf.writeFloat((float) (mat.m30() - owner.getX())).writeFloat((float) (mat.m31() - owner.getY()))
                        .writeFloat((float) (mat.m32() - owner.getZ()));
            }
            if (owner == viewer) {
                buf.writeUUID(nonce);
                buf.writeInt(state.field()).writeInt(state.charge()).writeInt(state.heat());
                buf.writeInt(rules.capacity()).writeInt(rules.cell()).writeInt(rules.trip());
            }
            ServerPlayNetworking.send(viewer, STATE, buf);
        }
    }
}
