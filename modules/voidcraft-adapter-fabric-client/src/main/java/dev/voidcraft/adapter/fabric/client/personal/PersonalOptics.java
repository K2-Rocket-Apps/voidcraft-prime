package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.personal.PersonalSight;
import dev.voidcraft.client.personal.PhaserHold;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The holder's own phaser optics (ADR-0149 Amendment 2): the scope's magnification and the holographic sight
 * switch, both this player's preference, kept in {@code config/voidcraft-phaser-optics.properties}, and the
 * magnification the view is eased to each frame. Purely a view: nothing here reaches the server, and what is
 * magnified is only what this client already draws.
 */
public final class PersonalOptics {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/phaser-optics");
    private static final String FILE = "voidcraft-phaser-optics.properties";

    /** How quickly the view eases to a new magnification: about a tenth of a second. */
    private static final double EASE_PER_SECOND = 14.0;

    private static boolean loaded;
    private static boolean holoSight = true;
    private static int rifleZoom = PersonalSight.DEFAULT_RIFLE_ZOOM;
    private static double magnification = 1.0;
    private static long lastNanos;
    private static double handFovDegrees = 70.0;
    private static double wheel;

    private PersonalOptics() {
    }

    /** @return whether the holographic sight marks targets and shows its readouts while aiming */
    public static boolean holoSight() {
        load();
        return holoSight;
    }

    /**
     * Switches the holographic sight.
     *
     * @param on whether it is shown
     */
    public static void holoSight(boolean on) {
        load();
        holoSight = on;
        save();
    }

    /** @return the rifle scope's selected magnification */
    public static int rifleZoom() {
        load();
        return rifleZoom;
    }

    /**
     * Selects a scope magnification.
     *
     * @param zoom one of {@link PersonalSight#RIFLE_ZOOMS}
     */
    public static void rifleZoom(int zoom) {
        load();
        rifleZoom = PersonalSight.RIFLE_ZOOMS.contains(zoom) ? zoom : PersonalSight.DEFAULT_RIFLE_ZOOM;
        save();
    }

    /**
     * The holder's weapon family when they are in first person with a phaser in hand and not seated.
     *
     * @return the family, or null
     */
    static PersonalWeaponFamily heldInFirstPerson() {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || SeatClientState.seated() || !client.options.getCameraType().isFirstPerson()
                || client.getCameraEntity() != player || AnnihilatorRenderer.matches(PhaserItem.weapon(player))
                || !(PhaserItem.weapon(player).getItem() instanceof PhaserItem phaser)) {
            return null;
        }
        return phaser.family();
    }

    /**
     * How far the holder's rifle scope is at their eye this frame.
     *
     * @param partialTick the frame's partial tick
     * @return 0..1; 0 for a pistol or no weapon
     */
    static double scoped(float partialTick) {
        PersonalWeaponFamily family = heldInFirstPerson();
        LocalPlayer player = Minecraft.getInstance().player;
        if (family == null || player == null) {
            return 0.0;
        }
        return PhaserHold.scoped(family, PersonalWeaponClient.blends(player.getId(), partialTick)[0]);
    }

    /**
     * Applies the scope or aim magnification to the world's field of view, eased so it never snaps. Called once a
     * frame from {@code GameRenderer.getFov}'s world call.
     *
     * @param fovDegrees what the game decided
     * @param partialTick the frame's partial tick
     * @return the field of view to draw the world with
     */
    public static double applyFov(double fovDegrees, float partialTick) {
        double target = 1.0;
        PersonalWeaponFamily family = heldInFirstPerson();
        LocalPlayer player = Minecraft.getInstance().player;
        if (family != null && player != null) {
            double aim = PersonalWeaponClient.blends(player.getId(), partialTick)[0];
            target = PersonalSight.magnification(family, aim, PhaserHold.scoped(family, aim), rifleZoom());
        }
        long now = System.nanoTime();
        double seconds = lastNanos == 0L ? 1.0 : Math.min(1.0, (now - lastNanos) / 1.0e9);
        lastNanos = now;
        magnification += (target - magnification) * Math.min(1.0, seconds * EASE_PER_SECOND);
        if (Math.abs(magnification - target) < 1e-3) {
            magnification = target;
        }
        return PersonalSight.magnifiedFov(fovDegrees, magnification);
    }

    /**
     * Records the field of view the first-person hand pass was drawn with: 70 degrees, narrowed under water or in
     * lava as the game narrows it.
     *
     * @param degrees what {@code GameRenderer.getFov} gave the hand pass
     */
    public static void recordHandFov(double degrees) {
        if (degrees > 0.0 && degrees < 180.0) {
            handFovDegrees = degrees;
        }
    }

    /** @return the field of view the hand pass was last drawn with */
    public static double handFovDegrees() {
        return handFovDegrees;
    }

    /** @return the magnification the world was last drawn at */
    public static double magnification() {
        return magnification;
    }

    /** @return how much a mouse count turns the view now, so a magnified view tracks at an unmagnified speed */
    public static double mouseFactor() {
        return PersonalSight.mouseFactor(magnification);
    }

    /**
     * The mouse wheel moved: while the rifle is scoped it steps the magnification instead of the hotbar.
     *
     * @param amount the wheel's movement, positive away from the player
     * @return true when the wheel was taken
     */
    public static boolean scrolled(double amount) {
        if (amount == 0.0 || heldInFirstPerson() != PersonalWeaponFamily.RIFLE || scoped(1.0f) < 0.999) {
            wheel = 0.0;
            return false;
        }
        // As vanilla does for the hotbar: a trackpad sends many fractions of a step, and only whole steps count.
        if (wheel != 0.0 && Math.signum(amount) != Math.signum(wheel)) {
            wheel = 0.0;
        }
        wheel += amount;
        int steps = (int) wheel;
        if (steps != 0) {
            wheel -= steps;
            int zoom = rifleZoom();
            for (int i = 0; i < Math.abs(steps); i++) {
                zoom = PersonalSight.nextZoom(zoom, steps);
            }
            if (zoom != rifleZoom()) {
                rifleZoom(zoom);
            }
        }
        return true;
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(FILE);
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        Path path = file();
        if (!Files.isRegularFile(path)) {
            return;
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(path)) {
            properties.load(in);
            holoSight = !"false".equalsIgnoreCase(properties.getProperty("holoSight", "true").trim());
            int zoom = Integer.parseInt(properties.getProperty("rifleZoom",
                    Integer.toString(PersonalSight.DEFAULT_RIFLE_ZOOM)).trim());
            rifleZoom = PersonalSight.RIFLE_ZOOMS.contains(zoom) ? zoom : PersonalSight.DEFAULT_RIFLE_ZOOM;
        } catch (IOException | NumberFormatException unreadable) {
            LOGGER.warn("Could not read {}; using the default optics", path, unreadable);
        }
    }

    private static void save() {
        Properties properties = new Properties();
        properties.setProperty("holoSight", Boolean.toString(holoSight));
        properties.setProperty("rifleZoom", Integer.toString(rifleZoom));
        Path path = file();
        try {
            Files.createDirectories(path.getParent());
            try (OutputStream out = Files.newOutputStream(path)) {
                properties.store(out, "Voidcraft phaser optics: the holographic sight and the rifle scope's zoom");
            }
        } catch (IOException unwritable) {
            LOGGER.warn("Could not save {}", path, unwritable);
        }
    }
}
