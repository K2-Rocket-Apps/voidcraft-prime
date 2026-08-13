package dev.voidcraft.verification.issue8.client;

import dev.voidcraft.verification.issue8.Evidence;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Client half of the Issue #8 identity persistence probe.
 *
 * <p>It exists for the same reason {@code ConformanceClientProbe} does: ADR-0001 found Valkyrien
 * Skies 2.4.11 publishes no assembly API, so a real ship exists only because a real player used the
 * assembler. This is that player, reduced further than Issue #7's — it supports one command, because
 * this harness only ever needs one client to create the ship. The second client the driver script
 * joins after the restart needs no control channel at all; its presence in the server log and in
 * {@code /vcidentity status}'s active-ship count is the whole of what it demonstrates.
 *
 * <p>Same file-based control channel as Issue #7's probe, for the same reason: a channel private to
 * this client's own game directory cannot be misdelivered, and leaves the executed sequence numbers
 * in the evidence.
 */
public final class IdentityClientProbe implements ClientModInitializer {

    private static final String CONTROL_FILE_NAME = "identity-control.txt";

    private final Deque<String> pending = new ArrayDeque<>();

    private Path controlFile;
    private long controlFingerprint = -1L;
    private long highestExecutedSequence;

    @Override
    public void onInitializeClient() {
        Evidence.record("client-probe-initialised", Evidence.fields(
                "evidenceFile", Evidence.file().toString()));
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    private void onEndClientTick(Minecraft client) {
        if (controlFile == null) {
            controlFile = client.gameDirectory.toPath().toAbsolutePath().resolve(CONTROL_FILE_NAME);
            Evidence.record("client-control-file", Evidence.fields("path", controlFile.toString()));
        }
        readControlFile();
        executePending(client);
    }

    private void readControlFile() {
        try {
            if (!Files.isRegularFile(controlFile)) {
                return;
            }
            long modified = Files.getLastModifiedTime(controlFile).toMillis();
            long size = Files.size(controlFile);
            long fingerprint = modified * 31 + size;
            if (fingerprint == controlFingerprint) {
                return;
            }
            controlFingerprint = fingerprint;
            pending.clear();
            for (String line : Files.readAllLines(controlFile, StandardCharsets.UTF_8)) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                    pending.addLast(trimmed);
                }
            }
        } catch (IOException failure) {
            Evidence.record("client-control-read-failed", Evidence.fields("error", failure.toString()));
        }
    }

    private void executePending(Minecraft client) {
        while (!pending.isEmpty()) {
            String line = pending.peekFirst();
            String[] parts = line.split("\\s+");
            long sequence;
            try {
                sequence = Long.parseLong(parts[0]);
            } catch (NumberFormatException malformed) {
                pending.removeFirst();
                Evidence.record("client-command-malformed", Evidence.fields("line", line));
                continue;
            }
            if (sequence <= highestExecutedSequence) {
                pending.removeFirst();
                continue;
            }
            if (!execute(client, sequence, parts)) {
                // Not ready — the player has not spawned, or the world is not loaded yet. Leave the
                // command queued and try again next tick rather than reporting a command as done
                // when nothing happened.
                return;
            }
            highestExecutedSequence = sequence;
            pending.removeFirst();
        }
    }

    private boolean execute(Minecraft client, long sequence, String[] parts) {
        if (parts.length < 2 || !"use".equals(parts[1])) {
            Evidence.record("client-command-unknown", Evidence.fields(
                    "sequence", sequence, "line", String.join(" ", parts)));
            return true;
        }
        if (client.player == null || client.level == null || client.gameMode == null) {
            return false;
        }
        int x = Integer.parseInt(parts.length > 2 ? parts[2] : "0");
        int y = Integer.parseInt(parts.length > 3 ? parts[3] : "0");
        int z = Integer.parseInt(parts.length > 4 ? parts[4] : "0");
        BlockPos position = new BlockPos(x, y, z);
        BlockHitResult hit = new BlockHitResult(
                new Vec3(x + 0.5, y + 1.0, z + 0.5), Direction.UP, position, false);

        InteractionResult result =
                client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
        client.player.swing(InteractionHand.MAIN_HAND);
        Evidence.record("client-use-item-on", Evidence.fields(
                "sequence", sequence,
                "position", Evidence.vector(x, y, z),
                "result", result.name(),
                "consumesAction", result.consumesAction()));
        return true;
    }
}
