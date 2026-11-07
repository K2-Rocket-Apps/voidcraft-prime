package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.transporter.TransportLoadHold;
import dev.voidcraft.domain.transporter.TransportLoadHoldBook;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/**
 * The world half of {@link TransportLoadHold} (plan section 7): a timed region ticket of radius 1 (the 3 by 3 chunks)
 * at each held destination, the ADR-0097/ADR-0109 ticket precedent. The ticket is of its own timed type and is never
 * written to the level's saved forced chunks, so one not renewed lapses by itself and a crash leaves nothing held.
 * The ship side stays behind the Ship API: the anchor is a world point the domain read from the ship's frame.
 */
public final class FabricTransportLoadHold implements TransportLoadHold {

    /** A held destination's ticket outlives its last renewal by this many ticks, then lapses. */
    private static final int LIFESPAN_TICKS = TransportLoadHold.RENEW_TICKS + 20;

    private static final TicketType<ChunkPos> TICKET = TicketType.create("voidcraft_transport_destination",
            Comparator.comparingLong(ChunkPos::toLong), LIFESPAN_TICKS);

    private final Supplier<MinecraftServer> server;
    private final TransportLoadHoldBook book = new TransportLoadHoldBook();

    /** @param server the running server, or null between servers */
    public FabricTransportLoadHold(Supplier<MinecraftServer> server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    @Override
    public boolean holdLoaded(Key key, DimensionKey dimension, WorldPoint anchor, long untilTick) {
        MinecraftServer running = server.get();
        if (running == null) {
            return false;
        }
        for (TransportLoadHoldBook.Centre lapsed : book.lapse(untilTick - TransportLoadHold.RENEW_TICKS)) {
            lift(running, lapsed);
        }
        Optional<ServerLevel> level = levelOf(running, dimension);
        if (level.isEmpty()) {
            return false;
        }
        TransportLoadHoldBook.Decision decision = book.hold(key, dimension, anchor, untilTick);
        decision.lift().ifPresent(centre -> lift(running, centre));
        decision.place().ifPresent(centre -> {
            ChunkPos pos = new ChunkPos(centre.chunkX(), centre.chunkZ());
            level.get().getChunkSource().addRegionTicket(TICKET, pos, 1, pos);
        });
        return decision.held();
    }

    @Override
    public void release(Key key) {
        MinecraftServer running = server.get();
        Optional<TransportLoadHoldBook.Centre> centre = book.release(key);
        if (running != null) {
            centre.ifPresent(lifted -> lift(running, lifted));
        }
    }

    /** @return how many chunks are held for transports now, for the inspector */
    public int chunksHeld() {
        return book.chunksHeld();
    }

    private static void lift(MinecraftServer running, TransportLoadHoldBook.Centre centre) {
        levelOf(running, centre.dimension()).ifPresent(level -> {
            ChunkPos pos = new ChunkPos(centre.chunkX(), centre.chunkZ());
            level.getChunkSource().removeRegionTicket(TICKET, pos, 1, pos);
        });
    }

    private static Optional<ServerLevel> levelOf(MinecraftServer running, DimensionKey dimension) {
        return Optional.ofNullable(running.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path()))));
    }
}
