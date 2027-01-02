package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.voidcraft.adapter.fabric.client.render.LightLayer;
import dev.voidcraft.adapter.fabric.client.render.RenderPass;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The film stage {@code scripts/warp-poc.py --film} uses to compare the warp with the bridge demo Movie: with
 * {@code -Dvoidcraft.warp.film=true} the hand, the hotbar and every overlay are hidden and the view is as wide as the
 * Movie's camera, 46 degrees from outside and 50 aboard. Off, and never registered, in play.
 *
 * <p>{@code -Dvoidcraft.warp.times=true} only says in the log what a frame takes. It changes nothing the player sees or
 * has set, so it may be on while someone plays.
 *
 * <p>It also hands the finished picture itself to the script's recorder, so a take does not depend on the game's window
 * being in front, or on the screen being unlocked: while {@code warp-film.txt} in the game's directory names a port,
 * thirty frames a second go to that port on this machine as raw pixels.
 */
final class WarpFilm {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp-client");
    private static final int OUTSIDE = 46;
    private static final int ABOARD = 50;
    private static final long FRAME_NANOS = 1_000_000_000L / 30;

    private static Take take;
    private static boolean told;
    private static boolean hopping;
    private static long lastFrame;
    private static long timed;
    private static int count;

    private WarpFilm() {
    }

    static void register() {
        boolean film = Boolean.getBoolean("voidcraft.warp.film");
        if (film) {
            stage();
        }
        if (film || Boolean.getBoolean("voidcraft.warp.times")) {
            // After the warp's own last pass and every light laid over the world, so they are in the picture.
            LightLayer.finished(context -> {
                if (RenderPass.secondary()) {
                    views++;
                    return;
                }
                if (take != null) {
                    take.shoot(Minecraft.getInstance().getMainRenderTarget());
                }
                time();
            });
        }
    }

    /** Filming only: the player's own view, hand and hotbar give way to the Movie's camera, every tick. */
    private static void stage() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            direct(client);
            if (client.player == null) {
                return;
            }
            fly(client);
            hop(client);
            client.options.hideGui = !Files.exists(client.gameDirectory.toPath().resolve("warp-gui.txt"));
            open(client);
            still(client);
            client.options.fovEffectScale().set(0.0);
            client.options.bobView().set(false);
            int fov = WarpHold.aboard(client.player).isPresent() ? ABOARD : OUTSIDE;
            if (client.options.fov().get() != fov) {
                client.options.fov().set(fov);
            }
            quiet(client);
        });
    }

    /**
     * Filming only: while {@code warp-fly.txt} is in the game's directory the filmed player flies, as a player in
     * creative nearly always does off the ship. No server command can start that.
     */
    private static void fly(Minecraft client) {
        var abilities = client.player.getAbilities();
        boolean wanted = Files.exists(client.gameDirectory.toPath().resolve("warp-fly.txt"));
        if (wanted && abilities.mayfly && !abilities.flying) {
            abilities.flying = true;
            client.player.onUpdateAbilities();
        }
    }

    /** Filming only: while {@code warp-hop.txt} is there the player holds the jump key, as a player would. */
    private static void hop(Minecraft client) {
        boolean wanted = Files.exists(client.gameDirectory.toPath().resolve("warp-hop.txt"));
        if (wanted || hopping) {
            client.options.keyJump.setDown(wanted);
            hopping = wanted;
        }
    }

    private static String sought;
    private static int looks;

    /** Filming only: looks round, a step a tick, until what is under the crosshair is the block that is sought. */
    private static void seek(Minecraft client) {
        if (sought == null || client.player == null || client.level == null) {
            return;
        }
        boolean found = looks > 1 && client.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit
                && hit.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK && client.level.getBlockState(
                        hit.getBlockPos()).getBlock().getDescriptionId().endsWith("." + sought);
        if (found || looks > 4 * 45) {
            LOGGER.info("WARP-FILM screen face {}: {}", sought, found ? "found" : "none");
            sought = null;
            return;
        }
        if (looks == 0) {
            client.player.turn(0.0, -200.0 / 0.15);
        } else if (looks == 1) {
            client.player.turn(0.0, 100.0 / 0.15);
        } else {
            client.player.turn(8.0 / 0.15, looks % 45 == 0 ? 15.0 / 0.15 : 0.0);
        }
        looks++;
    }

    /**
     * Filming only: {@code warp-screen.txt} opens a screen for a picture of it. {@code use} presses the use key at what
     * is looked at, as a player opens the Helm; {@code map}, {@code scan}, {@code survey} and {@code chase} open that
     * screen over the one that is open; {@code look R D} turns the eyes R degrees right and D down, {@code face BLOCK}
     * looks round until that block, as {@code helm_console}, is under the crosshair, {@code key N}
     * presses the key with GLFW's number N on the open screen, {@code press WORDS} the button with those words on it as
     * a click does, {@code what} only says what is open, and {@code close}
     * closes them all.
     */
    private static void open(Minecraft client) {
        seek(client);
        Path cue = client.gameDirectory.toPath().resolve("warp-screen.txt");
        if (!Files.exists(cue)) {
            return;
        }
        try {
            String wanted = Files.readString(cue).trim();
            Files.delete(cue);
            net.minecraft.client.gui.screens.Screen over = client.screen;
            if (wanted.startsWith("look ") && client.player != null) {
                // Turned as the mouse turns him: aboard a ship the gravity hold keeps his view and undoes setXRot.
                String[] by = wanted.substring(5).split(" ");
                client.player.turn(Float.parseFloat(by[0]) / 0.15, Float.parseFloat(by[1]) / 0.15);
                LOGGER.info("WARP-FILM screen {}: done", wanted);
                return;
            }
            if (wanted.startsWith("face ")) {
                sought = wanted.substring(5);
                looks = 0;
                return;
            }
            if (wanted.startsWith("key ")) {
                int code = Integer.parseInt(wanted.substring(4));
                boolean taken = over != null && over.keyPressed(code, 0, 0);
                if (over != null) {
                    // Let go again, as a finger does: a screen may take a key only once while it is held.
                    over.keyReleased(code, 0, 0);
                }
                LOGGER.info("WARP-FILM screen {}: {}", wanted, taken ? "taken" : "none");
                return;
            }
            if (wanted.startsWith("press ")) {
                boolean found = over != null && press(over, wanted.substring(6));
                LOGGER.info("WARP-FILM screen {}: {}", wanted, found ? "pressed" : "none");
                return;
            }
            switch (wanted) {
                case "what" -> { }
                case "use" -> net.minecraft.client.KeyMapping.click(net.fabricmc.fabric.api.client.keybinding.v1
                        .KeyBindingHelper.getBoundKeyOf(client.options.keyUse));
                case "map" -> {
                    // The server shows the map to whoever is seated at a Helm, and that console is under it.
                    if (over != null) {
                        client.setScreen(new dev.voidcraft.adapter.fabric.client.navigation
                                .HelmNavigationMapScreen(over));
                    }
                }
                case "survey" -> client.setScreen(new WarpSurveyScreen(over));
                case "scan" -> client.setScreen(new WarpScannerScreen(over, true));
                case "chase" -> client.setScreen(new WarpChaseScreen(over, WarpChaseClient::chase, true, order -> { }));
                default -> client.setScreen(null);
            }
            LOGGER.info("WARP-FILM screen {}: {}", wanted, client.screen == null ? "none"
                    : client.screen.getClass().getSimpleName());
        } catch (IOException busy) {
            LOGGER.warn("WARP-FILM could not open a screen", busy);
        }
    }

    /** Presses the first button of a screen that has those words and may be pressed. */
    private static boolean press(net.minecraft.client.gui.screens.Screen on, String words) {
        for (var child : on.children()) {
            if (child instanceof net.minecraft.client.gui.components.AbstractButton button && button.active
                    && button.visible && button.getMessage().getString().equalsIgnoreCase(words)) {
                button.onPress();
                return true;
            }
        }
        return false;
    }

    /** Filming only: a take has no overlay in it, so {@code warp-shot.txt} asks for one picture of the whole screen. */
    private static void still(Minecraft client) {
        try {
            if (Files.deleteIfExists(client.gameDirectory.toPath().resolve("warp-shot.txt"))) {
                net.minecraft.client.Screenshot.grab(client.gameDirectory, client.getMainRenderTarget(),
                        said -> LOGGER.info("WARP-FILM still: {}", said.getString()));
            }
        } catch (IOException busy) {
            LOGGER.warn("WARP-FILM could not take a still", busy);
        }
    }

    private static long worst;
    private static long views;

    /** What a frame takes, said every couple of seconds; only meaningful with vsync off and nothing being filmed. */
    private static void time() {
        long now = System.nanoTime();
        if (take != null || now - lastFrame > 1_000_000_000L) {
            count = 0;
            timed = 0;
            worst = 0;
            views = 0;
        } else {
            count++;
            timed += now - lastFrame;
            worst = Math.max(worst, now - lastFrame);
            if (timed > 2_000_000_000L) {
                LOGGER.info("WARP-FRAME state={} outside={} ms={} worst={} viewscreen={}", WarpClient.visuals()
                        .current().state(),
                        WarpCamera.on(), String.format(java.util.Locale.ROOT, "%.2f", timed / 1e6 / count),
                        String.format(java.util.Locale.ROOT, "%.1f", worst / 1e6), views * 1_000_000_000L / timed);
                count = 0;
                timed = 0;
                worst = 0;
                views = 0;
            }
        }
        lastFrame = now;
    }

    /** No toast and no chat over the picture. */
    private static void quiet(Minecraft client) {
        client.getToasts().clear();
    }

    /** Starts and ends takes as the script's file comes and goes. */
    private static void direct(Minecraft client) {
        if (!told && client.level != null) {
            told = true;
            LOGGER.info("WARP-FILM size={}x{}", client.getMainRenderTarget().width,
                    client.getMainRenderTarget().height);
        }
        Path outside = client.gameDirectory.toPath().resolve("warp-film-camera.txt");
        if (Files.exists(outside)) {
            try {
                String angle = Files.readString(outside).trim();
                Files.delete(outside);
                if (!angle.equals("OFF")) {
                    WarpCamera.film(dev.voidcraft.client.warp.WarpShots.Angle.valueOf(angle));
                } else if (WarpCamera.on()) {
                    WarpCamera.toggle();
                }
            } catch (IOException | IllegalArgumentException notYet) {
                LOGGER.warn("WARP-FILM has no such camera: {}", notYet.toString());
            }
        }
        Path cue = client.gameDirectory.toPath().resolve("warp-film.txt");
        boolean wanted = Files.exists(cue);
        if (wanted && take == null) {
            try {
                take = new Take(Integer.parseInt(Files.readString(cue).trim()));
            } catch (IOException | NumberFormatException notYet) {
                LOGGER.warn("WARP-FILM could not begin: {}", notYet.toString());
            }
        } else if (take != null && (!wanted || take.broken)) {
            take.end();
            take = null;
        }
    }

    /** One take: frames are read on the render thread and sent on another. */
    private static final class Take {
        private static final byte[] END = new byte[0];
        private final BlockingQueue<byte[]> frames = new ArrayBlockingQueue<>(8);
        private final Socket socket;
        private ByteBuffer pixels;
        private long next;
        private volatile boolean broken;

        Take(int port) throws IOException {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            Thread sender = new Thread(this::send, "warp-film");
            sender.setDaemon(true);
            sender.start();
        }

        void shoot(RenderTarget target) {
            long now = System.nanoTime();
            if (broken || now < next) {
                return;
            }
            next = next == 0 || now - next > FRAME_NANOS ? now + FRAME_NANOS : next + FRAME_NANOS;
            int size = target.width * target.height * 4;
            if (pixels == null || pixels.capacity() != size) {
                pixels = BufferUtils.createByteBuffer(size);
            }
            pixels.clear();
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, target.frameBufferId);
            GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH, 0);
            GL11.glReadPixels(0, 0, target.width, target.height, GL12.GL_BGRA, GL11.GL_UNSIGNED_BYTE, pixels);
            byte[] frame = new byte[size];
            pixels.get(frame);
            frames.offer(frame);
        }

        void end() {
            while (!frames.offer(END)) {
                frames.poll();
            }
        }

        private void send() {
            try (socket; OutputStream out = socket.getOutputStream()) {
                for (byte[] frame = frames.take(); frame != END; frame = frames.take()) {
                    out.write(frame);
                }
            } catch (IOException | InterruptedException over) {
                LOGGER.warn("WARP-FILM take ended: {}", over.toString());
            }
            broken = true;
        }
    }
}
