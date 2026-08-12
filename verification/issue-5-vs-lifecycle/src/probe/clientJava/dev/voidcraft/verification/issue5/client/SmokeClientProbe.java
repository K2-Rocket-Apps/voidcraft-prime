package dev.voidcraft.verification.issue5.client;

import dev.voidcraft.verification.issue5.Evidence;
import dev.voidcraft.verification.issue5.ShipSnapshot;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.world.ClientShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Client half of the Issue #5 lifecycle probe.
 *
 * <p>Two jobs. It records what this client observes of the ship world, so the
 * checker can compare two independent clients against the server's own record of
 * the same moment. And it executes a small ordered command file so the scenario
 * driver can make a real player perform a real interaction — the only supported
 * way to create a ship, since ADR-0001 established that Valkyrien Skies 2.4.11
 * publishes no assembly API.</p>
 *
 * <h2>Why a file and not chat</h2>
 *
 * <p>The control channel is a numbered file in this client's own game directory.
 * A chat-driven channel would have made the client's behaviour depend on server
 * message formatting and on this process being the intended recipient; a file
 * private to one client process cannot be misdelivered, survives a client
 * restart, and leaves the executed sequence numbers in the evidence.</p>
 *
 * <p>Nothing here decides an outcome. {@code use} sends the same interaction
 * packet a human right-click sends and lets the server decide what happens,
 * which is the server-authority rule this project holds to.</p>
 */
public final class SmokeClientProbe implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-issue5-smoke");

    private static final String CONTROL_FILE_NAME = "smoke-control.txt";

    private final Deque<String> pending = new ArrayDeque<>();

    private Path controlFile;
    private long controlFileModifiedAt = -1L;
    private long highestExecutedSequence;
    private long clientTicks;
    private int watchIntervalTicks;

    @Override
    public void onInitializeClient() {
        Evidence.record("client-probe-initialised", Evidence.fields(
                "evidenceFile", Evidence.file().toString(),
                "matrix", System.getProperty("voidcraft.smoke.matrix", "")));
        LOGGER.info("Voidcraft Issue #5 client probe initialised; evidence at {}", Evidence.file());
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
    }

    private void onEndClientTick(Minecraft client) {
        clientTicks++;
        if (controlFile == null) {
            controlFile = client.gameDirectory.toPath().toAbsolutePath().resolve(CONTROL_FILE_NAME);
            Evidence.record("client-control-file", Evidence.fields("path", controlFile.toString()));
        }

        readControlFile();
        executePending(client);

        if (watchIntervalTicks > 0 && clientTicks % watchIntervalTicks == 0) {
            recordShipWorld(client, "watch");
        }
    }

    private void readControlFile() {
        try {
            if (!Files.isRegularFile(controlFile)) {
                return;
            }
            long modified = Files.getLastModifiedTime(controlFile).toMillis();
            long size = Files.size(controlFile);
            // Modification time alone is not enough on a coarse clock: two
            // appends inside the same millisecond would look like one.
            long fingerprint = modified * 31 + size;
            if (fingerprint == controlFileModifiedAt) {
                return;
            }
            controlFileModifiedAt = fingerprint;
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
                // Not executable yet — the world or the player is not ready.
                // Leave it at the head so ordering is preserved rather than
                // silently reordering the scenario.
                return;
            }
            highestExecutedSequence = sequence;
            pending.removeFirst();
        }
    }

    private boolean execute(Minecraft client, long sequence, String[] parts) {
        try {
            return executeVerb(client, sequence, parts);
        } catch (NumberFormatException malformed) {
            // A bad coordinate would otherwise throw out of the client tick
            // event and take the client down mid-run. Recording it is what the
            // evidence gate already watches for.
            Evidence.record("client-command-malformed", Evidence.fields(
                    "sequence", sequence,
                    "line", String.join(" ", parts),
                    "error", malformed.toString()));
            return true;
        }
    }

    private boolean executeVerb(Minecraft client, long sequence, String[] parts) {
        String verb = parts.length > 1 ? parts[1].toLowerCase(Locale.ROOT) : "";
        switch (verb) {
            case "mark" -> {
                Evidence.record("mark", Evidence.fields(
                        "sequence", sequence,
                        "label", argument(parts, 2, "unnamed"),
                        "clientTick", clientTicks));
                return true;
            }
            case "watch" -> {
                watchIntervalTicks = Integer.parseInt(argument(parts, 2, "0"));
                Evidence.record("watch-interval", Evidence.fields("sequence", sequence, "ticks", watchIntervalTicks));
                return true;
            }
            case "sample" -> {
                if (client.level == null) {
                    return false;
                }
                recordShipWorld(client, argument(parts, 2, "unnamed"));
                return true;
            }
            case "use" -> {
                return useOnBlock(client, sequence, parts);
            }
            case "break" -> {
                return breakBlock(client, sequence, parts);
            }
            case "place" -> {
                return placeBlock(client, sequence, parts);
            }
            case "disconnect" -> {
                if (client.getConnection() == null) {
                    return false;
                }
                Evidence.record("client-disconnect-requested", Evidence.fields("sequence", sequence));
                client.getConnection().getConnection()
                        .disconnect(Component.literal("Issue #5 scenario disconnect"));
                return true;
            }
            default -> {
                Evidence.record("client-command-unknown", Evidence.fields(
                        "sequence", sequence, "verb", verb));
                return true;
            }
        }
    }

    private boolean useOnBlock(Minecraft client, long sequence, String[] parts) {
        if (client.player == null || client.level == null || client.gameMode == null) {
            return false;
        }
        int x = Integer.parseInt(argument(parts, 2, "0"));
        int y = Integer.parseInt(argument(parts, 3, "0"));
        int z = Integer.parseInt(argument(parts, 4, "0"));
        BlockPos position = new BlockPos(x, y, z);
        BlockHitResult hit = new BlockHitResult(
                new Vec3(x + 0.5, y + 1.0, z + 0.5), Direction.UP, position, false);

        InteractionResult result = client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND, hit);
        client.player.swing(InteractionHand.MAIN_HAND);
        Evidence.record("client-use-item-on", Evidence.fields(
                "sequence", sequence,
                "block", Evidence.vector(x, y, z),
                "clientResult", result.name(),
                "heldItem", client.player.getMainHandItem().getItem().toString(),
                "playerPosition", Evidence.vector(
                        client.player.getX(), client.player.getY(), client.player.getZ())));
        return true;
    }

    /**
     * Breaks a block by its shipyard coordinates.
     *
     * <p>This is how a player actually takes a ship apart: the position is in the
     * shipyard, the player is standing on the ship out in the world, and
     * Valkyrien Skies is what makes the server's reach check accept the two as
     * the same place. Editing the shipyard from the server console is not the
     * same act, and these runs record both so the difference is visible.</p>
     */
    private boolean breakBlock(Minecraft client, long sequence, String[] parts) {
        if (client.player == null || client.level == null || client.gameMode == null) {
            return false;
        }
        BlockPos position = new BlockPos(
                Integer.parseInt(argument(parts, 2, "0")),
                Integer.parseInt(argument(parts, 3, "0")),
                Integer.parseInt(argument(parts, 4, "0")));
        boolean destroyed = client.gameMode.destroyBlock(position);
        client.player.swing(InteractionHand.MAIN_HAND);
        Evidence.record("client-destroy-block", Evidence.fields(
                "sequence", sequence,
                "block", Evidence.vector(position.getX(), position.getY(), position.getZ()),
                "clientDestroyed", destroyed,
                "playerPosition", Evidence.vector(
                        client.player.getX(), client.player.getY(), client.player.getZ())));
        return true;
    }

    /** Places the held block against the named face of a block, again in shipyard coordinates. */
    private boolean placeBlock(Minecraft client, long sequence, String[] parts) {
        if (client.player == null || client.level == null || client.gameMode == null) {
            return false;
        }
        BlockPos against = new BlockPos(
                Integer.parseInt(argument(parts, 2, "0")),
                Integer.parseInt(argument(parts, 3, "0")),
                Integer.parseInt(argument(parts, 4, "0")));
        Direction face = Direction.byName(argument(parts, 5, "up"));
        if (face == null) {
            Evidence.record("client-command-malformed", Evidence.fields(
                    "sequence", sequence, "reason", "unknown face " + argument(parts, 5, "")));
            return true;
        }
        Vec3 hit = new Vec3(
                against.getX() + 0.5 + face.getStepX() * 0.5,
                against.getY() + 0.5 + face.getStepY() * 0.5,
                against.getZ() + 0.5 + face.getStepZ() * 0.5);
        InteractionResult result = client.gameMode.useItemOn(
                client.player, InteractionHand.MAIN_HAND, new BlockHitResult(hit, face, against, false));
        client.player.swing(InteractionHand.MAIN_HAND);
        Evidence.record("client-place-block", Evidence.fields(
                "sequence", sequence,
                "against", Evidence.vector(against.getX(), against.getY(), against.getZ()),
                "face", face.getName(),
                "clientResult", result.name(),
                "heldItem", client.player.getMainHandItem().getItem().toString(),
                "playerPosition", Evidence.vector(
                        client.player.getX(), client.player.getY(), client.player.getZ())));
        return true;
    }

    private void recordShipWorld(Minecraft client, String label) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("label", label);
        fields.put("clientTick", clientTicks);
        fields.put("inWorld", client.level != null);
        fields.put("playerName", client.player == null ? null : client.player.getGameProfile().getName());

        ClientShipWorld shipWorld = ValkyrienSkies.api().getClientShipWorld(client);
        if (shipWorld == null) {
            fields.put("shipWorldPresent", false);
            Evidence.record("client-ship-world", fields);
            return;
        }
        fields.put("shipWorldPresent", true);

        List<Long> loadedIds = new ArrayList<>();
        for (Ship ship : shipWorld.getLoadedShips()) {
            loadedIds.add(ship.getId());
        }
        List<Object> ships = new ArrayList<>();
        for (Ship ship : shipWorld.getAllShips()) {
            ships.add(ShipSnapshot.of(ship, loadedIds.contains(ship.getId())));
        }
        fields.put("allShipCount", ships.size());
        fields.put("loadedShipCount", loadedIds.size());
        fields.put("ships", ships);
        Evidence.record("client-ship-world", fields);
    }

    private static String argument(String[] parts, int index, String fallback) {
        return index < parts.length ? parts[index] : fallback;
    }
}
