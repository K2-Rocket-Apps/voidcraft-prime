package dev.voidcraft.verification.issue7.client;

import dev.voidcraft.verification.issue7.Evidence;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Client half of the Issue #7 conformance probe, and it exists for exactly one reason.
 *
 * <p>ADR-0001 established that Valkyrien Skies 2.4.11 publishes no assembly API, and ADR-0005
 * confirmed against a running server that a ship exists because a <b>player</b> used the assembler.
 * So a harness that wants a real ship to test an adapter against needs a real player to make one.
 * This is that player, reduced to the smallest thing that can do it.
 *
 * <h2>Why a file and not chat</h2>
 *
 * <p>The control channel is a numbered file in this client's own game directory. A chat-driven
 * channel would make the client's behaviour depend on server message formatting and on this process
 * being the intended recipient; a file private to one client process cannot be misdelivered and
 * leaves the executed sequence numbers in the evidence.
 *
 * <p>Nothing here decides an outcome. {@code use} sends the same interaction packet a human
 * right-click sends and lets the server decide what happens, which is the server-authority rule this
 * project holds to.
 */
public final class ConformanceClientProbe implements ClientModInitializer {

    private static final String CONTROL_FILE_NAME = "conform-control.txt";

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
            // Modification time alone is not enough on a coarse clock: two appends inside the same
            // millisecond would look like one.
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
        if (parts.length < 2) {
            Evidence.record("client-command-malformed", Evidence.fields("sequence", sequence));
            return true;
        }
        String verb = parts[1];
        if ("sample".equals(verb)) {
            return recordShipWorld(client, sequence, parts.length > 2 ? parts[2] : "sample");
        }
        if (!"use".equals(verb)) {
            Evidence.record("client-command-unknown", Evidence.fields(
                    "sequence", sequence, "verb", verb));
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

    /**
     * Records what this client sees of the ship world.
     *
     * <p>Issue #7 asks for two-client observation. What that establishes is narrow and worth stating
     * exactly: that two independent clients, connected at the same moment to a server whose ships
     * are being driven through the Voidcraft adapter, both see the same ship in the same place. It
     * does not establish anything about replication, which is Issue #49's, and it deliberately reads
     * the engine's own client ship world rather than any Voidcraft type — a client has no Ship API
     * and ADR-0002 is explicit that it must not.
     */
    private boolean recordShipWorld(Minecraft client, long sequence, String phase) {
        if (client.level == null) {
            return false;
        }
        ClientShipWorld shipWorld = ValkyrienSkies.api().getClientShipWorld(client);
        if (shipWorld == null) {
            Evidence.record("client-ship-world-absent", Evidence.fields(
                    "sequence", sequence, "phase", phase));
            return true;
        }
        List<Map<String, Object>> ships = new ArrayList<>();
        for (Ship ship : shipWorld.getLoadedShips()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("shipId", ship.getId());
            entry.put("positionInWorld", Evidence.vector(
                    ship.getTransform().getPosition().x(),
                    ship.getTransform().getPosition().y(),
                    ship.getTransform().getPosition().z()));
            ships.add(entry);
        }
        Evidence.record("client-ship-world", Evidence.fields(
                "sequence", sequence,
                "phase", phase,
                "username", client.player == null ? null : client.player.getGameProfile().getName(),
                "shipCount", ships.size(),
                "ships", ships));
        return true;
    }
}
