package dev.voidcraft.adapter.fabric.client.bugreport;

import dev.voidcraft.client.bugreport.BugRecording;
import dev.voidcraft.client.bugreport.RecordedEvent;
import dev.voidcraft.client.bugreport.RecordingJson;
import dev.voidcraft.client.bugreport.ReplayComparison;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays a recording back (ADR-0159 D7) through the doors a player's own hands use: {@code useItemOn} with the same
 * hit, {@code handleInventoryButtonClick} on the same console screen, the same {@code voidcraft:} payload bytes, the
 * same command, and Escape. The server decides everything again as it would for the player; nothing here reaches
 * past the client.
 *
 * <p>While it plays, the recorder records the replay. When that recording ends, the two chains are compared and
 * {@code replay-comparison.md} is written beside the replay's own report and beside the original.
 */
public final class BugReplayRunner {

    /** Longest wait kept between two actions. */
    static final int MAX_GAP_TICKS = 200;
    /** How long a press waits for its screen. */
    static final int SCREEN_TIMEOUT_TICKS = 100;
    /** Ticks after the last action for the server's answers to arrive. */
    static final int SETTLE_TICKS = 80;
    /** How far the player may stand from where they stood before the runner moves them back. */
    static final double POSE_TOLERANCE = 0.5;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/bug-recorder");

    private enum Phase {
        STARTING,
        PLAYING,
        SETTLING,
        STOPPING,
        DONE
    }

    private final BugRecording original;
    private final Path originalFile;
    private final List<RecordedEvent> steps;
    private final List<String> notes = new ArrayList<>();
    private Phase phase = Phase.STARTING;
    private int index;
    private long wait = 20;
    private long previousTick;
    private int screenWaited;
    private boolean moved;

    private BugReplayRunner(BugRecording original, Path originalFile) {
        this.original = original;
        this.originalFile = originalFile;
        this.steps = original.events().stream().filter(RecordedEvent::replayable).toList();
    }

    /** Reads a recording and starts playing it, or says why it cannot. */
    static Optional<BugReplayRunner> startFrom(Path file) {
        try {
            BugRecording recording = RecordingJson.read(Files.readString(file, StandardCharsets.UTF_8));
            if (BugRecorderClient.recording()) {
                BugRecorderClient.say("Stop the running recording before a replay");
                return Optional.empty();
            }
            BugReplayRunner runner = new BugReplayRunner(recording, file);
            BugRecorderClient.startReplay(recording.scope(), recording.id());
            BugRecorderClient.say("Replaying " + recording.id() + ": " + runner.steps.size() + " actions");
            LOG.info("BUG REPLAY START {} actions={}", recording.id(), runner.steps.size());
            return Optional.of(runner);
        } catch (IOException | RuntimeException unreadable) {
            BugRecorderClient.say("Cannot replay " + file + ": " + unreadable.getMessage());
            LOG.warn("BUG REPLAY REFUSED {}: {}", file, unreadable.toString());
            return Optional.empty();
        }
    }

    /**
     * One client tick of the replay.
     *
     * @return false once the replay is finished
     */
    boolean tick(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.gameMode == null || minecraft.getConnection() == null) {
            notes.add("the connection closed during the replay");
            phase = Phase.DONE;
            return false;
        }
        if (phase == Phase.DONE) {
            return false;
        }
        if (wait > 0) {
            wait--;
            return true;
        }
        switch (phase) {
            case STARTING -> {
                phase = Phase.PLAYING;
                restoreStart(minecraft);
            }
            case PLAYING -> play(minecraft);
            case SETTLING -> {
                phase = Phase.STOPPING;
                BugRecorderClient.stop();
            }
            case STOPPING, DONE -> {
            }
        }
        return phase != Phase.DONE;
    }

    private void restoreStart(Minecraft minecraft) {
        original.events().stream().filter(event -> event.kind().equals(RecordedEvent.Kinds.SERVER_SNAPSHOT))
                .findFirst().ifPresent(snapshot -> {
                    String pose = snapshot.field("pos") + " " + snapshot.field("rot");
                    if (!pose.isBlank() && far(minecraft.player, snapshot.field("pos"))) {
                        teleport(minecraft, pose);
                        wait = 20;
                    }
                });
        previousTick = steps.isEmpty() ? 0 : steps.get(0).clientTick();
    }

    private void play(Minecraft minecraft) {
        if (index >= steps.size()) {
            phase = Phase.SETTLING;
            wait = SETTLE_TICKS;
            return;
        }
        RecordedEvent step = steps.get(index);
        switch (step.kind()) {
            case RecordedEvent.Kinds.USE_BLOCK -> {
                if (!moved && far(minecraft.player, step.field("player_pos"))) {
                    moved = true;
                    teleport(minecraft, step.field("player_pos") + " " + step.field("player_rot"));
                    wait = 10;
                    return;
                }
                use(minecraft, step);
            }
            case RecordedEvent.Kinds.BUTTON -> {
                String screen = step.field("screen");
                boolean ready = minecraft.screen != null && BugRecorderClient.name(minecraft.screen).equals(screen)
                        && minecraft.player.containerMenu != minecraft.player.inventoryMenu;
                if (!ready) {
                    if (++screenWaited < SCREEN_TIMEOUT_TICKS) {
                        return;
                    }
                    notes.add("step " + (index + 1) + ": " + screen + " never opened; button " + step.field("button")
                            + " was not pressed");
                } else {
                    minecraft.gameMode.handleInventoryButtonClick(minecraft.player.containerMenu.containerId,
                            Integer.parseInt(step.field("button")));
                }
            }
            case RecordedEvent.Kinds.PAYLOAD -> {
                String data = step.field("data");
                if (data.isEmpty()) {
                    notes.add("step " + (index + 1) + ": " + step.field("channel") + " was not replayed (content"
                            + " withheld or larger than the recorder keeps)");
                } else {
                    FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(Base64.getDecoder()
                            .decode(data)));
                    ClientPlayNetworking.send(new ResourceLocation(step.field("channel")), buf);
                }
            }
            case RecordedEvent.Kinds.COMMAND -> minecraft.getConnection().sendCommand(step.field("command"));
            case RecordedEvent.Kinds.SCREEN_CLOSE -> {
                if (minecraft.screen != null && BugRecorderClient.name(minecraft.screen).equals(step.field("screen"))) {
                    minecraft.screen.onClose();
                }
            }
            default -> {
            }
        }
        index++;
        screenWaited = 0;
        moved = false;
        if (index < steps.size()) {
            long gap = steps.get(index).clientTick() - step.clientTick();
            wait = Math.max(1, Math.min(MAX_GAP_TICKS, gap));
        }
        previousTick = step.clientTick();
    }

    private static void use(Minecraft minecraft, RecordedEvent step) {
        String[] rot = step.field("player_rot").split(" ");
        LocalPlayer player = minecraft.player;
        if (rot.length == 2) {
            player.setYRot(Float.parseFloat(rot[0]));
            player.setXRot(Float.parseFloat(rot[1]));
        }
        String[] cell = step.field("block_pos").split(" ");
        String[] hit = step.field("hit").split(" ");
        BlockPos pos = new BlockPos(Integer.parseInt(cell[0]), Integer.parseInt(cell[1]), Integer.parseInt(cell[2]));
        Vec3 location = new Vec3(Double.parseDouble(hit[0]), Double.parseDouble(hit[1]), Double.parseDouble(hit[2]));
        Direction face = Optional.ofNullable(Direction.byName(step.field("face"))).orElse(Direction.UP);
        InteractionHand hand = InteractionHand.valueOf(step.field("hand").isEmpty() ? "MAIN_HAND"
                : step.field("hand"));
        minecraft.gameMode.useItemOn(player, hand, new BlockHitResult(location, face, pos,
                Boolean.parseBoolean(step.field("inside"))));
        player.swing(hand);
    }

    private static boolean far(LocalPlayer player, String pos) {
        String[] parts = pos.trim().split(" ");
        if (parts.length != 3) {
            return false;
        }
        Vec3 there = new Vec3(Double.parseDouble(parts[0]), Double.parseDouble(parts[1]), Double.parseDouble(parts[2]));
        return player.position().distanceTo(there) > POSE_TOLERANCE;
    }

    private static void teleport(Minecraft minecraft, String pose) {
        String command = "tp @s " + pose.trim();
        LOG.info("BUG REPLAY POSE {}", command);
        minecraft.getConnection().sendCommand(command);
    }

    /** The replay's own recording ended: compare and write. */
    void recordingFinished(BugRecording replay) {
        phase = Phase.DONE;
        ReplayComparison comparison = ReplayComparison.compare(original, replay);
        StringBuilder markdown = new StringBuilder(comparison.markdown(original.id(), replay.id()));
        if (!notes.isEmpty()) {
            markdown.append("\n## Runner notes\n\n");
            notes.forEach(note -> markdown.append("- ").append(note).append('\n'));
        }
        String text = markdown.toString();
        String summary = String.format(Locale.ROOT, "BUG REPLAY DONE %s matched %d of %d", original.id(),
                comparison.matched(), comparison.rows().size());
        LOG.info(summary);
        comparison.rows().forEach(row -> LOG.info("BUG REPLAY ROW {} {} {}", row.index(), row.verdict(),
                row.action()));
        BugRecorderClient.say("Replay done: matched " + comparison.matched() + " of " + comparison.rows().size());
        BugReportExporter.exportReplay(replay, text, originalFile.getParent(),
                outcome -> LOG.info("BUG REPLAY WRITTEN {}", outcome));
    }
}
