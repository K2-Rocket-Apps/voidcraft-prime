package dev.voidcraft.adapter.vs.client.defense;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongPredicate;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.event.SingleEvent;
import org.valkyrienskies.core.api.ships.ClientShip;
import org.valkyrienskies.mod.common.hooks.VSGameEvents;

/**
 * Keeps a camouflaged or cloaked ship's blocks out of this client's frame (ADR-0148 D11), on the two ship renderers
 * Voidcraft supports, through Valkyrien Skies' own render path rather than around it.
 *
 * <p><b>Vanilla renderer.</b> Valkyrien Skies draws each ship's chunk sections from a per-ship list it fills on a
 * frustum update, and emits {@code VSGameEvents.renderShip} with that list just before drawing it, for every render
 * layer of every frame. A hidden ship's list is emptied there, so nothing of her is drawn; the list stays empty until
 * the next frustum update, which {@link #refresh} asks for when a ship stops being hidden.
 *
 * <p><b>Sodium (and Iris over it).</b> Valkyrien Skies keeps a map of each ship's Sodium render lists on Sodium's
 * render section manager (its own mixin's {@code vs_getShipRenderLists}), and emits
 * {@code VSGameEvents.shipsStartRenderingSodium} before it walks that map for a pass. A hidden ship's entry is taken
 * out of the map there, which drops both her terrain and the block entities Valkyrien Skies draws from the same map;
 * Sodium rebuilds the map on its next graph update, which {@link #refresh} asks for. The manager and the map are
 * reached by reflection (the private field Valkyrien Skies' own mixin shadows, and its duck's method by name), so this
 * module needs neither Sodium nor Iris to compile or to run without them. If either cannot be found the Sodium path
 * reports itself unavailable once and the renderer-independent hooks still apply.
 *
 * <p>Both events, and the emitter type their getters return, are named in {@code module-rules.txt} as ADR-0148's
 * exception to ADR-0001's surface list; {@code VsShipHideContractTest} pins each against the 2.4.11 jar.
 */
public final class VsShipHide {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");

    private static volatile LongPredicate hidden = engineId -> false;
    /** Issue #999: ships the far-hull pass draws this frame, whose partial chunks the engine must not also draw. */
    private static volatile LongPredicate drawnFar = engineId -> false;
    private static volatile java.util.function.BooleanSupplier anyHidden = () -> false;
    private static volatile String sodiumPath = "not loaded";
    private static boolean registered;
    private static Method sodiumInstance;
    private static Field sodiumManager;
    private static Method shipRenderLists;
    private static boolean sodiumFailed;

    private VsShipHide() {
    }

    /**
     * Installs the rule that says which ships' blocks are kept out of the frame.
     *
     * @param hiddenShips whether a ship (by engine id) is hidden or ghosted for this player
     */
    public static void install(LongPredicate hiddenShips) {
        install(hiddenShips, () -> true);
    }

    /**
     * Installs the rule, and a cheap test of whether any ship could be hidden at all, which every per-entity,
     * per-particle and per-sound question asks first so that nothing is looked up while no ship is stealthed.
     *
     * @param hiddenShips whether a ship (by engine id) is kept out of this player's frame
     * @param anyHiddenNow whether any ship might be
     */
    public static void install(LongPredicate hiddenShips, java.util.function.BooleanSupplier anyHiddenNow) {
        hidden = Objects.requireNonNull(hiddenShips, "hiddenShips");
        anyHidden = Objects.requireNonNull(anyHiddenNow, "anyHiddenNow");
    }

    /**
     * Installs Issue #999's rule: a ship the far-hull pass draws this frame has her chunk sections kept out of the
     * engine's ship renderer (only those; her block entities and entities are not touched), so a hull arriving chunk
     * by chunk is drawn whole by one renderer rather than whole by one and with holes by the other.
     *
     * @param farShips whether a ship (by engine id) is drawn by the far-hull pass now
     */
    public static void installDrawnFar(LongPredicate farShips) {
        drawnFar = Objects.requireNonNull(farShips, "farShips");
    }

    /** Registers the listeners on Valkyrien Skies' render events; once, at client start. */
    public static synchronized void registerAll() {
        if (registered) {
            return;
        }
        registered = true;
        SingleEvent<VSGameEvents.ShipRenderEvent> vanilla = VSGameEvents.INSTANCE.getRenderShip();
        vanilla.on(event -> {
            long id = event.getShip().getId();
            if (hidden.test(id) || drawnFar.test(id)) {
                event.getChunks().clear();
            }
        });
        if (FabricLoader.getInstance().isModLoaded("sodium")) {
            sodiumPath = "pending";
            SingleEvent<VSGameEvents.ShipStartRenderEventSodium> sodium =
                    VSGameEvents.INSTANCE.getShipsStartRenderingSodium();
            sodium.on(event -> removeHiddenFromSodium());
        }
    }

    /**
     * Asks both renderers to rebuild which ship sections they draw: called when a ship stops being hidden, so her
     * blocks come back this frame or the next rather than at the next camera move.
     */
    public static void refresh() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.levelRenderer != null) {
            // On the vanilla renderer this schedules the frustum update that refills Valkyrien Skies' per-ship lists;
            // Sodium's own LevelRenderer mixin turns it into its graph update, which refills the ship map.
            minecraft.levelRenderer.needsUpdate();
        }
    }

    /**
     * Whether a block, by where the level stores it, belongs to a ship this player must not see: asked before her
     * block entities, crack overlays, break particles, break and hit sounds and selection outline are drawn.
     *
     * @param level the client level
     * @param pos the block's stored position
     * @return true when it is on a hidden or ghosted ship
     */
    public static boolean hidesBlock(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos) {
        if (level == null || pos == null || !anyHidden.getAsBoolean()) {
            return false;
        }
        java.util.Optional<Long> ship =
                dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms.shipOwningPlacedBlock(level, pos);
        return ship.isPresent() && hidden.test(ship.get());
    }

    /**
     * Whether an entity is drawn inside a ship this player must not see: never the player's own body, which the
     * server counts aboard wherever it stands. The client's best answer of which ship carries the entity is enough
     * here, since all it can do is draw less.
     *
     * @param entity the entity
     * @return true when it is inside a hidden or ghosted ship
     */
    public static boolean hidesEntity(net.minecraft.world.entity.Entity entity) {
        if (entity == null || entity == Minecraft.getInstance().player || !anyHidden.getAsBoolean()) {
            return false;
        }
        java.util.Optional<Long> ship =
                dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms.shipCarrying(entity);
        return ship.isPresent() && hidden.test(ship.get());
    }

    /**
     * Whether a point, in world space or in a ship's shipyard, lies on or in a ship kept out of this player's frame:
     * asked before a sound is played there or a particle spawned there, so the footsteps, doors, block sounds and
     * particles of a hidden ship's crew do not give her away. A point in her shipyard is hers; a world point is hers
     * when it lies within a block of her world bounding box.
     *
     * @param level the client level
     * @param x the point
     * @param y the point
     * @param z the point
     * @return true when it is on or in a hidden or ghosted ship
     */
    public static boolean hidesPoint(net.minecraft.world.level.Level level, double x, double y, double z) {
        if (level == null || !anyHidden.getAsBoolean() || !Double.isFinite(x + y + z)) {
            return false;
        }
        if (hidesBlock(level, net.minecraft.core.BlockPos.containing(x, y, z))) {
            return true;
        }
        for (org.valkyrienskies.core.api.ships.Ship ship : org.valkyrienskies.mod.api.ValkyrienSkies
                .getShipsIntersecting(level, new org.joml.primitives.AABBd(x - 1, y - 1, z - 1, x + 1, y + 1, z + 1))) {
            if (hidden.test(ship.getId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a ship, by engine id, is kept out of this player's frame.
     *
     * @param engineId the ship
     * @return true when hidden or ghosted
     */
    public static boolean hides(long engineId) {
        return anyHidden.getAsBoolean() && hidden.test(engineId);
    }

    /** @return which ship renderer path hides ships here: for the render diagnostics */
    public static String sodiumPath() {
        return sodiumPath;
    }

    private static void removeHiddenFromSodium() {
        if (sodiumFailed) {
            return;
        }
        try {
            if (sodiumInstance == null) {
                Class<?> renderer = Class.forName("me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer");
                sodiumInstance = renderer.getMethod("instanceNullable");
                sodiumManager = renderer.getDeclaredField("renderSectionManager");
                sodiumManager.setAccessible(true);
            }
            Object instance = sodiumInstance.invoke(null);
            if (instance == null) {
                return;
            }
            Object manager = sodiumManager.get(instance);
            if (manager == null) {
                return;
            }
            if (shipRenderLists == null) {
                shipRenderLists = manager.getClass().getMethod("vs_getShipRenderLists");
                sodiumPath = "sodium render lists";
                LOG.info("ADR-0148: hiding stealthed ships through Valkyrien Skies' Sodium render lists");
            }
            Map<?, ?> lists = (Map<?, ?>) shipRenderLists.invoke(manager);
            if (!lists.isEmpty()) {
                lists.keySet().removeIf(ship -> ship instanceof ClientShip client
                        && (hidden.test(client.getId()) || drawnFar.test(client.getId())));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            sodiumFailed = true;
            sodiumPath = "unavailable: " + failure;
            LOG.warn("ADR-0148: could not reach Valkyrien Skies' Sodium render lists ({}); a cloaked ship's blocks may "
                    + "be drawn under Sodium on this client", failure.toString());
        }
    }
}
