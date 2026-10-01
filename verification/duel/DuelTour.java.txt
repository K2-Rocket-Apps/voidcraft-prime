package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.joml.primitives.AABBic;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * TEMPORARY evidence harness for the owner's fight: the USS Cosco against an Endeavour, both on ENGAGE ALL
 * (ADR-0087, ADR-0093) with WEAPONS FREE rules, flying and firing everything they carry until the Endeavour
 * is gone. It must never be committed into the mod source tree; it lives in {@code verification/duel/} as a
 * {@code .java.txt} and {@code capture.sh} copies it in for one run and takes it out again.
 *
 * <p>Every command is one the owner can type: {@code scenario sandbox ship cosco}, {@code ship spawn
 * endeavour x y z}, {@code engage <ship> on all} for each, and the {@code inspect} commands the checks read.
 * The camera follows the Endeavour from behind and beside her, looking past her at the Cosco.
 */
public final class DuelTour {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/duel-tour");
    private static final String TAG = "DUELTOUR";
    private static final Pattern SHIPS = Pattern.compile("USS Cosco=ship#(\\d+)");
    private static final Pattern SPAWNED =
            Pattern.compile("\\[SPAWN\\] Endeavour spawned as ship#(\\d+) at cell\\((-?\\d+), (-?\\d+), (-?\\d+)\\)");

    /** The Endeavour's blueprint minimum, and her Captain console and where a player stands to use it. */
    private static final int BLUEPRINT_MIN_X = -13;
    private static final int BLUEPRINT_MIN_Z = -21;
    private static final int[] CAPTAIN = {0, 2, 12};
    private static final double[] BRIDGE_FEET = {0.5, 2.0, 14.2};
    private static final int[] TACTICAL = {2, 2, 16};
    private static final double[] TACTICAL_FEET = {2.5, 2.0, 15.2};

    private static final List<String> CHAT = new CopyOnWriteArrayList<>();
    private static final List<Step> STEPS = new ArrayList<>();

    private static Phase phase = Phase.TITLE;
    private static int waitTicks;
    private static int stepIndex;
    private static int stepAttempts;
    private static int shots;
    private static long coscoKey;
    private static long coscoVsId;
    private static long endeavourVsId;
    private static int endOriginX;
    private static int endOriginY;
    private static int endOriginZ;
    private static BlockPos tactical;
    private static Vec3 bridge;
    private static float bridgeYaw;
    private static float bridgePitch;
    private static AABBdc coscoBox;

    private DuelTour() {
    }

    /** Called from VoidcraftClientBootstrap.onInitializeClient while the harness is installed. */
    public static void register() {
        LOGGER.info("{} harness installed", TAG);
        ClientTickEvents.END_CLIENT_TICK.register(DuelTour::tick);
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            for (String line : message.getString().split("\n")) {
                LOGGER.info("{} reply overlay={}: {}", TAG, overlay, line);
                if (!overlay) {
                    CHAT.add(line);
                }
            }
        });
    }

    private enum Phase { TITLE, JOIN, RUN, DONE }

    private record Step(String label, int delayTicks, int attempts, BooleanSupplier action) {
    }

    private static void tick(Minecraft client) {
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }
        switch (phase) {
            case TITLE -> createWorld(client);
            case JOIN -> join(client);
            case RUN -> next();
            case DONE -> { }
        }
    }

    private static void next() {
        if (stepIndex >= STEPS.size()) {
            LOGGER.info("{} DONE {} shots", TAG, shots);
            phase = Phase.DONE;
            return;
        }
        Step step = STEPS.get(stepIndex);
        if (stepAttempts == 0) {
            LOGGER.info("{} step {}", TAG, step.label());
        }
        boolean done;
        try {
            done = step.action().getAsBoolean();
        } catch (RuntimeException failure) {
            LOGGER.error("{} FAILED step {} threw", TAG, step.label(), failure);
            phase = Phase.DONE;
            return;
        }
        stepAttempts++;
        if (!done && stepAttempts < step.attempts()) {
            waitTicks = step.delayTicks();
            return;
        }
        if (!done) {
            LOGGER.warn("{} TIMEOUT {} after {} attempts", TAG, step.label(), stepAttempts);
        }
        stepIndex++;
        stepAttempts = 0;
        waitTicks = step.delayTicks();
    }

    // ------------------------------------------------------------------ the tour

    private static final Pattern ENDEAVOUR_SPAWNED =
            Pattern.compile("\\[SPAWN\\] Endeavour spawned as ship#(\\d+) at cell\\((-?\\d+), (-?\\d+), (-?\\d+)\\)");
    /** The most fight frames to take, about ten seconds each: fifteen minutes by default ({@code DUEL_FRAMES}). */
    private static final int MAX_FRAMES = Integer.parseInt(System.getenv().getOrDefault("DUEL_FRAMES", "60"));
    /** {@code DUEL_SIDE=bow}: the Endeavour dead ahead of the Cosco's bow, and only the Cosco engages. */
    private static final boolean BOW = "bow".equals(System.getenv("DUEL_SIDE"));

    private static long endeavourKey;
    private static Ship endeavour;
    private static int frame;
    private static int goneChecks;
    private static boolean wentToSpawn;

    private static void script(Minecraft client) {
        add("sandbox", 40, () -> command(client, "voidcraftdev scenario sandbox ship cosco"));
        until("built", 20, 1800, () -> chatHas("The USS Cosco is yours") || chatHas("FAILED at"));
        add("settle", 200, () -> beat("built"));
        add("status", 60, () -> command(client, "voidcraftdev scenario status"));
        until("find", 20, 60, () -> find(client));
        // The Endeavour, spawned north of her, off her stern, with her bow (+Z) on the Cosco: her search array sees
        // 120 degrees either side of her bow, so one built facing away would never see the ship she is to fight.
        // DUEL_SIDE=bow spawns her 160 m off the Cosco's bow instead, dead ahead of her, where the owner saw the
        // Cosco's forward weapons not fire. An Endeavour is always built bow +Z, so there she faces away and cannot
        // see the Cosco: only the Cosco engages.
        add("spawn", 40, () -> {
            beat("spawn");
            int x = (int) Math.floor((coscoBox.minX() + coscoBox.maxX()) / 2);
            int y = (int) Math.floor(coscoBox.minY());
            int z = BOW ? (int) Math.floor(coscoBox.maxZ()) + 160 : (int) Math.floor(coscoBox.minZ()) - 160;
            command(client, String.format(Locale.ROOT, "voidcraftdev ship spawn endeavour %d %d %d", x, y, z));
        });
        until("spawned", 20, 600, () -> spawned(client));
        add("vantage", 60, () -> follow(client));
        add("00-before", 2, () -> grab(client, "00-before"));
        if (!BOW) {
            add("engage-endeavour", 20, () -> {
                beat("engage");
                command(client, "voidcraftdev engage " + endeavourKey + " on all");
            });
        }
        // DUEL_COSCO_ENGAGES=0 leaves the Cosco's guns cold: the run then shows what the Endeavour's own fire does
        // to her shields (the owner's N1), which a Cosco that answers disarms her too soon to show.
        if (!"0".equals(System.getenv("DUEL_COSCO_ENGAGES"))) {
            add("engage-cosco", 20, () -> command(client, "voidcraftdev engage " + coscoKey + " on all"));
        }
        until("fight", 200, MAX_FRAMES, () -> {
            frame++;
            follow(client);
            if (frame % 3 == 1) {
                beat("inspect-" + frame);
                command(client, "voidcraftdev inspect combat " + endeavourKey);
                command(client, "voidcraftdev inspect combat " + coscoKey);
                command(client, "voidcraftdev inspect shield " + coscoKey);
                command(client, "voidcraftdev inspect shield " + endeavourKey);
                command(client, "voidcraftdev inspect condition " + endeavourKey);
                command(client, "voidcraftdev scenario status");
                // Why a ship on ORBIT is or is not moving: the Helm's demand down to what the body did.
                command(client, "voidcraftdev inspect flight " + coscoKey);
                command(client, "voidcraftdev inspect flight " + endeavourKey);
            }
            String name = String.format(Locale.ROOT, "fight-%02d", frame);
            grab(client, name);
            if (gone(client)) {
                beat("endeavour-gone");
                return true;
            }
            if (coscoStoodDown()) {
                // Her sensors hold nothing her rules allow: the fight is over whatever is left of the Endeavour.
                beat("cosco-stood-down");
                return true;
            }
            return false;
        });
        add("after", 100, () -> {
            beat("after");
            command(client, "voidcraftdev inspect combat " + coscoKey);
            command(client, "voidcraftdev inspect shield " + coscoKey);
            command(client, "voidcraftdev inspect condition " + coscoKey);
            command(client, "voidcraftdev ship spawned");
        });
        add("99-after", 2, () -> {
            wide(client);
            grab(client, "99-after");
        });
        add("stop", 200, () -> command(client, "voidcraftdev scenario stop"));
    }

    /** The spawn line, and the Endeavour's client ship near the cell it names. */
    private static boolean spawned(Minecraft client) {
        int[] cell = null;
        for (String line : CHAT) {
            Matcher m = ENDEAVOUR_SPAWNED.matcher(line);
            if (m.find()) {
                endeavourKey = Long.parseLong(m.group(1));
                cell = new int[] {Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4))};
            }
        }
        if (cell == null) {
            return false;
        }
        if (!wentToSpawn) {
            // A ship further off than the client's ship-load distance is never sent to it: off the Cosco's bow the
            // Endeavour is built 800 m from where the harness stands, so go and look.
            wentToSpawn = true;
            tpFacing(client, cell[0] + 0.5, cell[1] + 30, cell[2] + 90, cell[0] + 0.5, cell[1], cell[2]);
        }
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(client.level,
                new AABBd(cell[0] - 80, cell[1] - 40, cell[2] - 80, cell[0] + 80, cell[1] + 60, cell[2] + 80))) {
            AABBdc box = ship.getWorldAABB();
            if (ship.getId() != coscoVsId && box != null && box.maxX() - box.minX() < 70) {
                endeavour = ship;
                LOGGER.info("{} ENDEAVOUR key={} vs={} world={} cosco={}", TAG, endeavourKey, ship.getId(), box, coscoBox);
                return true;
            }
        }
        return false;
    }

    /** Whether her client ship has gone: no longer among the ships round where she last was, three looks running. */
    /** Whether the Cosco's last {@code inspect combat} said her engagement is over. */
    private static boolean coscoStoodDown() {
        String last = null;
        for (String line : CHAT) {
            if (line.startsWith("combat ship#" + coscoKey + ":")) {
                last = line;
            }
        }
        return last != null && last.contains(": COMPLETE under") && frame > 6;
    }

    private static boolean gone(Minecraft client) {
        AABBdc box = endeavour.getWorldAABB();
        boolean present = false;
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(client.level, new AABBd(box.minX() - 200,
                box.minY() - 200, box.minZ() - 200, box.maxX() + 200, box.maxY() + 200, box.maxZ() + 200))) {
            present |= ship.getId() == endeavour.getId();
        }
        goneChecks = present ? 0 : goneChecks + 1;
        LOGGER.info("{} ENDEAVOUR frame={} present={} world={}", TAG, frame, present, box);
        return goneChecks >= 3;
    }

    /** Behind the Endeavour and above her, looking past her at the Cosco, so both ships and the fire between them show. */
    private static void follow(Minecraft client) {
        AABBdc e = endeavour.getWorldAABB();
        double ex = (e.minX() + e.maxX()) / 2;
        double ey = (e.minY() + e.maxY()) / 2;
        double ez = (e.minZ() + e.maxZ()) / 2;
        double cx = Math.max(coscoBox.minX(), Math.min(coscoBox.maxX(), ex));
        double cy = (coscoBox.minY() + coscoBox.maxY()) / 2;
        double cz = Math.max(coscoBox.minZ(), Math.min(coscoBox.maxZ(), ez));
        double dx = ex - cx;
        double dz = ez - cz;
        double length = Math.max(1.0, Math.hypot(dx, dz));
        // Alternate a view over her shoulder with one from her side, so each frame is not the same.
        double side = frame % 2 == 0 ? 0.0 : 1.0;
        double bx = dx / length;
        double bz = dz / length;
        double camX = ex + bx * 70 * (1 - side) - bz * 90 * side;
        double camZ = ez + bz * 70 * (1 - side) + bx * 90 * side;
        tpFacing(client, camX, ey + 30, camZ, (ex + cx) / 2, (ey + cy) / 2, (ez + cz) / 2);
    }

    private static void wide(Minecraft client) {
        double cx = (coscoBox.minX() + coscoBox.maxX()) / 2;
        double cy = (coscoBox.minY() + coscoBox.maxY()) / 2;
        tpFacing(client, cx + 160, coscoBox.maxY() + 90, coscoBox.minZ() - 260, cx, cy, coscoBox.minZ());
    }

    private static void tpFacing(Minecraft client, double x, double y, double z, double fx, double fy, double fz) {
        command(client, String.format(Locale.ROOT, "tp @s %.1f %.1f %.1f facing %.1f %.1f %.1f", x, y, z, fx, fy, fz));
    }

    private static void add(String label, int delay, Runnable action) {
        STEPS.add(new Step(label, delay, 1, () -> {
            action.run();
            return true;
        }));
    }

    private static void until(String label, int delay, int attempts, BooleanSupplier action) {
        STEPS.add(new Step(label, delay, attempts, action));
    }

    private static void beat(String name) {
        LOGGER.info("{} beat {}", TAG, name);
    }

    private static boolean chatHas(String text) {
        return CHAT.stream().anyMatch(line -> line.contains(text));
    }

    /** Her id from the status reply, and her client ship: the biggest near the player. */
    private static boolean find(Minecraft client) {
        for (String line : CHAT) {
            Matcher m = SHIPS.matcher(line);
            if (m.find()) {
                coscoKey = Long.parseLong(m.group(1));
            }
        }
        Ship cosco = biggestNear(client);
        if (coscoKey == 0 || cosco == null) {
            LOGGER.info("{} FIND key={} ship={}", TAG, coscoKey, cosco);
            return false;
        }
        coscoVsId = cosco.getId();
        coscoBox = cosco.getWorldAABB();
        LOGGER.info("{} FIND cosco key={} vs={} box={}", TAG, coscoKey, coscoVsId, coscoBox);
        return true;
    }

    private static Ship biggestNear(Minecraft client) {
        Vec3 at = client.player.position();
        Ship biggest = null;
        double volume = -1;
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(client.level,
                new AABBd(at.x - 900, at.y - 300, at.z - 900, at.x + 900, at.y + 300, at.z + 900))) {
            AABBdc box = ship.getWorldAABB();
            if (box == null) {
                continue;
            }
            double v = (box.maxX() - box.minX()) * (box.maxY() - box.minY()) * (box.maxZ() - box.minZ());
            if (v > volume) {
                volume = v;
                biggest = ship;
            }
        }
        return biggest;
    }

    private static void use(Minecraft client, BlockPos pos, Direction face) {
        if (pos == null) {
            LOGGER.warn("{} use: no position", TAG);
            return;
        }
        Vec3 hit = Vec3.atCenterOf(pos).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        InteractionResult result = client.gameMode.useItemOn(
                client.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, pos, false));
        client.player.swing(InteractionHand.MAIN_HAND);
        LOGGER.info("{} use {} -> {} screen={}", TAG, pos, result,
                client.screen == null ? "none" : client.screen.getClass().getSimpleName());
    }

    private static void press(Minecraft client, int id) {
        if (client.player.containerMenu == null) {
            return;
        }
        client.gameMode.handleInventoryButtonClick(client.player.containerMenu.containerId, id);
        LOGGER.info("{} press {} on {}", TAG, id, client.player.containerMenu.getClass().getSimpleName());
    }

    private static void createWorld(Minecraft client) {
        if (client.screen instanceof AccessibilityOnboardingScreen) {
            client.options.onboardAccessibility = false;
            client.setScreen(new TitleScreen());
            return;
        }
        if (!(client.screen instanceof TitleScreen)) {
            return;
        }
        client.options.pauseOnLostFocus = false;
        GLFW.glfwSetWindowSize(client.getWindow().getWindow(), 1280, 720);
        LOGGER.info("{} creating a superflat creative world", TAG);
        client.createWorldOpenFlows().createFreshLevel("duel",
                new LevelSettings("duel", GameType.CREATIVE, false, Difficulty.PEACEFUL, true,
                        new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(151L, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                        .getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        phase = Phase.JOIN;
        waitTicks = 40;
    }

    private static void join(Minecraft client) {
        if (client.level == null || client.player == null || client.player.connection == null) {
            return;
        }
        command(client, "gamerule doDaylightCycle false");
        command(client, "gamerule doWeatherCycle false");
        command(client, "gamerule doMobSpawning false");
        command(client, "weather clear");
        command(client, "time set noon");
        command(client, "tp @s 0 -60 0 0 0");
        script(client);
        phase = Phase.RUN;
        waitTicks = 60;
    }

    private static void command(Minecraft client, String command) {
        LOGGER.info("{} command /{}", TAG, command);
        if (client.player != null && client.player.connection != null) {
            client.player.connection.sendCommand(command);
        }
    }

    private static void grab(Minecraft client, String name) {
        Screenshot.grab(client.gameDirectory, name + ".png", client.getMainRenderTarget(), message -> { });
        shots++;
        LOGGER.info("{} shot {}", TAG, name);
    }
}
