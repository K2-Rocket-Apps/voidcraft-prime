package dev.voidcraft.adapter.fabric.client.navigation;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.client.sensor.ContactPlotPaging;
import dev.voidcraft.adapter.fabric.client.space.SkyProjectionClientState;
import dev.voidcraft.adapter.fabric.client.warp.WarpClient;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.warp.Warp;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

/**
 * Look-to-pick for the star map (Issue #43, the owner's targeting extra): bracket a star or planet in the sky, press
 * {@code N} to sight it, and the Helm's star map opens with it selected, its routes compared and ready to confirm.
 *
 * <p>Only what the sky already shows the player is bracketed: the bodies of the client's sky projection, whose
 * directions and apparent sizes the server sends and nothing more, so disclosure is unchanged. A name comes from the
 * crew's charts when the star map has been opened, else from the body's key. The body nearest the crosshair is
 * bracketed with a hint, a sighted body keeps a lock ring, and during a warp the destination is bracketed. Nothing
 * here commands anything: a route is still confirmed at the Helm, under its lease.
 *
 * <p>The key does nothing while the player is seated, where {@code N} is a seat's own key (the Captain's claim on
 * Tactical), or while a screen is open. It is read from the window rather than through the mapping table, which holds
 * one mapping a key.
 */
public final class CelestialSighting {

    /** The key's translation name. */
    public static final String KEY_NAME = "key.voidcraft.sight_body";
    /** The angle within which the body nearest the crosshair is bracketed and sightable, in degrees. */
    static final double PICK_DEGREES = 6.0;
    private static final int CYAN = 0xFF7FE6FF;
    private static final int AMBER = 0xFFFFC24D;
    private static final int GREEN = 0xFF7DFF9A;

    private static KeyMapping key;
    private static Optional<CelestialKey> sighted = Optional.empty();
    private static Optional<String> sightedName = Optional.empty();
    private static long sightedAt;
    private static boolean wasDown;

    private CelestialSighting() {
    }

    /** Registers the key, its tick and the brackets. Called once at client start. */
    public static void registerAll() {
        key = KeyBindingHelper.registerKeyBinding(new KeyMapping(KEY_NAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N,
                ContactPlotPaging.CATEGORY));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // Read from the window, as the seat's flight keys are: Minecraft keeps one mapping a key, and the
            // Captain's chair binds N too, so a click through the mapping table may never reach this one.
            while (key.consumeClick()) {
                // Drained only; the edge below decides.
            }
            InputConstants.Key bound = KeyBindingHelper.getBoundKeyOf(key);
            boolean down = client.screen == null && bound.getType() == InputConstants.Type.KEYSYM
                    && bound.getValue() != InputConstants.UNKNOWN.getValue()
                    && InputConstants.isKeyDown(client.getWindow().getWindow(), bound.getValue());
            if (down && !wasDown) {
                sightNow(client);
            }
            wasDown = down;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(CelestialSighting::clear));
        HudRenderCallback.EVENT.register(CelestialSighting::render);
    }

    /**
     * The sighted body, taken by the star map as it opens: the map selects it once, and the sighting is spent.
     *
     * @return the body sighted, if any
     */
    public static Optional<CelestialKey> take() {
        Optional<CelestialKey> taken = sighted;
        sighted = Optional.empty();
        sightedName = Optional.empty();
        return taken;
    }

    private static void clear() {
        sighted = Optional.empty();
        sightedName = Optional.empty();
    }

    /**
     * Sights the body nearest the crosshair, as the key does; the live harnesses call it, having no key to press.
     *
     * @param client the client
     */
    public static void sightNow(Minecraft client) {
        if (client.player == null || client.screen != null || client.player.isPassenger()) {
            return;
        }
        Optional<CelestialProjection> body = nearest(client.gameRenderer.getMainCamera(), PICK_DEGREES);
        if (body.isEmpty()) {
            client.player.displayClientMessage(Component.translatable("message.voidcraft.sight.none"), true);
            return;
        }
        sighted = Optional.of(body.get().key());
        sightedName = Optional.of(name(body.get().key()));
        sightedAt = System.nanoTime();
        client.player.displayClientMessage(Component.translatable("message.voidcraft.sight.set",
                sightedName.get()), true);
    }

    /** The sky body nearest the camera's line of sight within {@code degrees}, the camera's own forward. */
    static Optional<CelestialProjection> nearest(Camera camera, double degrees) {
        Vector3f look = camera.getLookVector();
        double best = Math.cos(Math.toRadians(degrees));
        Optional<CelestialProjection> found = Optional.empty();
        for (CelestialProjection body : SkyProjectionClientState.current().bodies()) {
            WorldVector d = body.direction();
            double cos = d.x() * look.x() + d.y() * look.y() + d.z() * look.z();
            // A large disc is sighted anywhere on it.
            double reach = Math.max(best, Math.cos(Math.min(Math.PI / 2, Math.acos(best)
                    + body.angularRadiusRadians())));
            if (cos >= reach && (found.isEmpty() || cos > dot(found.get().direction(), look))) {
                found = Optional.of(body);
            }
        }
        return found;
    }

    private static double dot(WorldVector d, Vector3f look) {
        return d.x() * look.x() + d.y() * look.y() + d.z() * look.z();
    }

    /** A body's name from the crew's charts if the star map holds it, else from its key. */
    static String name(CelestialKey key) {
        Optional<NavMapView> view = NavMapClient.view();
        if (view.isPresent()) {
            NavMapView v = view.get();
            if (v.focus().key().equals(key)) {
                return v.focus().name();
            }
            for (NavMapView.Place place : v.breadcrumb()) {
                if (place.key().equals(key)) {
                    return place.name();
                }
            }
            for (NavMapView.MapNode node : v.children()) {
                if (node.place().key().equals(key)) {
                    return node.place().name();
                }
            }
        }
        return pretty(key.path());
    }

    static String pretty(String path) {
        String last = path.substring(path.lastIndexOf('/') + 1).replace('_', ' ').replace('-', ' ');
        StringBuilder out = new StringBuilder();
        for (String word : last.split(" ")) {
            if (!word.isEmpty()) {
                out.append(out.length() == 0 ? "" : " ").append(Character.toUpperCase(word.charAt(0)))
                        .append(word.substring(1));
            }
        }
        return out.toString();
    }

    private static String glyph(CelestialKind kind) {
        String name = kind.name();
        if (name.contains("STAR") || name.contains("SUN")) {
            return "★";
        }
        if (name.contains("MOON")) {
            return "◐";
        }
        return "●";
    }

    private static void render(GuiGraphics graphics, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.screen != null || client.options.hideGui) {
            return;
        }
        Camera camera = client.gameRenderer.getMainCamera();
        double now = System.nanoTime() / 1e9;
        Warp.Progress warp = WarpClient.visuals().current();
        boolean bound = warp.state() != Warp.State.IDLE && !warp.toName().isEmpty();
        Optional<CelestialProjection> hover = nearest(camera, PICK_DEGREES);
        for (CelestialProjection body : SkyProjectionClientState.current().bodies()) {
            boolean isSighted = sighted.filter(body.key()::equals).isPresent();
            boolean isHover = hover.filter(h -> h.key().equals(body.key())).isPresent();
            String name = isSighted ? sightedName.orElse(name(body.key())) : name(body.key());
            boolean isDestination = bound && warp.toName().equalsIgnoreCase(name);
            if (!isSighted && !isHover && !isDestination) {
                continue;
            }
            Optional<float[]> at = project(client, camera, body.direction());
            if (at.isEmpty()) {
                continue;
            }
            float x = at.get()[0];
            float y = at.get()[1];
            float radius = Math.max(9f, (float) (body.angularRadiusRadians() * at.get()[2]) + 6f);
            int colour = isDestination ? GREEN : isSighted ? AMBER : CYAN;
            if (isSighted) {
                // The lock ring closes in for half a second after sighting, then pulses.
                double since = (System.nanoTime() - sightedAt) / 1e9;
                float close = (float) Math.max(0.0, 1.0 - since / 0.5);
                float pulse = (float) (1.0 + 0.08 * Math.sin(now * 4.0));
                ring(graphics, x, y, radius * (1f + 1.5f * close) * pulse, colour);
            }
            brackets(graphics, x, y, radius, colour);
            String chip = isDestination ? "WARP" : isSighted ? "SIGHTED" : "N: SIGHT";
            String line = glyph(body.kind()) + " " + name.toUpperCase(Locale.ROOT) + "  " + chip;
            graphics.drawString(client.font, line, (int) (x + radius + 4), (int) (y - 4), colour);
        }
    }

    /** @return the screen point and pixels per radian of a sky direction, or empty when it is behind the camera */
    private static Optional<float[]> project(Minecraft client, Camera camera, WorldVector d) {
        Vector3f look = camera.getLookVector();
        Vector3f up = camera.getUpVector();
        Vector3f left = camera.getLeftVector();
        double z = d.x() * look.x() + d.y() * look.y() + d.z() * look.z();
        if (z < 0.05) {
            return Optional.empty();
        }
        double l = d.x() * left.x() + d.y() * left.y() + d.z() * left.z();
        double u = d.x() * up.x() + d.y() * up.y() + d.z() * up.z();
        int w = client.getWindow().getGuiScaledWidth();
        int h = client.getWindow().getGuiScaledHeight();
        double fov = Math.toRadians(client.options.fov().get());
        double scale = (h / 2.0) / Math.tan(fov / 2.0);
        float sx = (float) (w / 2.0 - l / z * scale);
        float sy = (float) (h / 2.0 - u / z * scale);
        if (sx < -50 || sx > w + 50 || sy < -50 || sy > h + 50) {
            return Optional.empty();
        }
        return Optional.of(new float[] {sx, sy, (float) scale});
    }

    private static void brackets(GuiGraphics graphics, float x, float y, float r, int colour) {
        int x0 = Math.round(x - r);
        int x1 = Math.round(x + r);
        int y0 = Math.round(y - r);
        int y1 = Math.round(y + r);
        int arm = Math.max(3, Math.round(r / 2.5f));
        graphics.fill(x0, y0, x0 + arm, y0 + 1, colour);
        graphics.fill(x0, y0, x0 + 1, y0 + arm, colour);
        graphics.fill(x1 - arm, y0, x1, y0 + 1, colour);
        graphics.fill(x1 - 1, y0, x1, y0 + arm, colour);
        graphics.fill(x0, y1 - 1, x0 + arm, y1, colour);
        graphics.fill(x0, y1 - arm, x0 + 1, y1, colour);
        graphics.fill(x1 - arm, y1 - 1, x1, y1, colour);
        graphics.fill(x1 - 1, y1 - arm, x1, y1, colour);
    }

    private static void ring(GuiGraphics graphics, float x, float y, float r, int colour) {
        int segments = 48;
        for (int i = 0; i < segments; i += 2) {
            double a = 2 * Math.PI * i / segments;
            int px = Math.round(x + (float) (Math.cos(a) * r));
            int py = Math.round(y + (float) (Math.sin(a) * r));
            graphics.fill(px, py, px + 1, py + 1, colour);
        }
    }
}
