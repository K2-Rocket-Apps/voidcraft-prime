package dev.voidcraft.verification.issue25.client;

import dev.voidcraft.verification.issue25.Evidence;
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
 * Client half of the Issue #25 weapon combat probe.
 *
 * <p>It exists for exactly one reason, the same one Issue #8's {@code IdentityClientProbe}
 * documents: a real ship exists only because a real player used the assembler (ADR-0001), so this
 * is that player. Everything else this harness needs from a client — opening a station session,
 * acquiring a lease, submitting a fire command, reading weapon status — is a real server command
 * dispatched via {@code execute as <player> run vcweapon ...} from the driver script, exactly like
 * the physical proximity check itself requires the player to really be standing there. This class
 * only ever needs to place one block interaction, so its control channel supports one verb.
 */
public final class WeaponCombatClientProbe implements ClientModInitializer {

    private static final String CONTROL_FILE_NAME = "combat-control.txt";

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
                "sequence", sequence, "x", x, "y", y, "z", z,
                "result", result.name(), "consumesAction", result.consumesAction()));
        return true;
    }
}
