package dev.voidcraft.application.scenario;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * The world a developer scenario is staged in: the few things it needs from Minecraft and the
 * physics engine that no Voidcraft system owns.
 *
 * <p>A scenario is a scripted demonstration run on a real server. Everything that decides an
 * outcome — sensors, locks, weapons, shields, damage, power, atmosphere, repair — is reached
 * through the production systems themselves. What is left is staging: finding somewhere to build
 * that is empty, keeping it loaded, laying a pad to build on, creating a ship the way the engine
 * supports, pointing a camera, and telling the person who asked what is happening. This port is
 * exactly that list, in plain model types, so the scenario framework in the composition root never
 * names a Minecraft or Valkyrien Skies type and can run against an in-process stage in tests.
 *
 * <p>Every mutation here is paired with its undo, and every undo touches only what its mutation
 * recorded doing: a force-load releases only the chunks it forced, and a pad is removed only where
 * the pad block still stands. A scenario that is stopped therefore leaves the world as it found
 * it, and one that is stopped twice does no harm.
 *
 * <p>All methods run on the server thread.
 */
public interface ScenarioStage {

    /**
     * Server-selected staging budget and whether a built battlefield keeps all of its chunks.
     *
     * @param mutationsPerTick the most blocks a streamed build commits in one tick
     * @param keepWholeArena whether a built battlefield keeps all of its chunks
     * @param nanosPerTick how long a streamed hull's build may spend in one tick before it leaves its next plan to the
     *     next tick; at least one plan goes in every tick. Zero is no time budget
     */
    record BuildTuning(int mutationsPerTick, boolean keepWholeArena, long nanosPerTick) {
        public BuildTuning {
            if (nanosPerTick < 0) {
                throw new IllegalArgumentException("nanosPerTick " + nanosPerTick);
            }
        }

        /** No time budget. */
        public BuildTuning(int mutationsPerTick, boolean keepWholeArena) {
            this(mutationsPerTick, keepWholeArena, 0L);
        }
    }

    /** Stages without server configuration use the legacy scenario defaults. */
    default Optional<BuildTuning> buildTuning() {
        return Optional.empty();
    }

    /** Configure an existing pilot chair after its ordinary hull build, without changing its physical fit. */
    default void configurePilotChair(DimensionKey dimension, dev.voidcraft.model.space.BlockCell chair,
            dev.voidcraft.model.helm.PilotControlStyle style) {
        throw new ScenarioStageException("this stage cannot configure pilot chairs");
    }


    /**
     * The world's vertical build limits in a dimension.
     *
     * @param dimension the dimension
     * @return the lowest buildable y and the height limit (exclusive), or empty when the dimension
     *     is not loaded
     */
    Optional<BuildLimits> buildLimits(DimensionKey dimension);

    /** Whether the arena fits the dimension's current world border. */
    default boolean withinWorldBorder(DimensionKey dimension, BlockRegion region) {
        return true;
    }

    /**
     * Whether every chunk a block rectangle touches is loaded, so its heightmap and its entities
     * can be read. Force-loading a rectangle loads it over the following ticks, not at once.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minZ lowest block z
     * @param maxX highest block x
     * @param maxZ highest block z
     * @return true when all of it is loaded
     */
    boolean areaLoaded(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ);

    /**
     * {@link #areaLoaded}, for a rectangle {@link #forceLoadInBackground forced in the background} that a caller is
     * waiting on: the world's chunk system is first given a bounded share of this tick to finish it. Minecraft
     * finishes such a chunk (reads it, makes it whole) only in the server's spare time between ticks, so on a server
     * whose ticks fill their time a rectangle nobody demands never loads, however far or near a player stands
     * (Fault 3 of the 2026-12-28 far-ship gallery: a Tempest's shipyard, 218 of 228 chunks half made after 600 ticks).
     *
     * <p>A stage whose loads cost nothing has nothing to finish; that is what this default does.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minZ lowest block z
     * @param maxX highest block x
     * @param maxZ highest block z
     * @return true when all of it is loaded
     */
    default boolean finishLoading(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return areaLoaded(dimension, minX, minZ, maxX, maxZ);
    }

    /**
     * How many of the chunks under a rectangle have loaded, for a wait that judges whether loading is still moving
     * rather than how long it has taken: the work it waits on runs at whatever speed the machine and the server's
     * load allow (Fault 3, 2026-12-28).
     *
     * @param dimension the dimension
     * @param minX lowest block x, inclusive
     * @param minZ lowest block z, inclusive
     * @param maxX highest block x, inclusive
     * @param maxZ highest block z, inclusive
     * @return chunks of the rectangle that {@link #areaLoaded} reads as loaded
     */
    default int loadedChunks(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        int loaded = 0;
        for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                if (areaLoaded(dimension, cx << 4, cz << 4, (cx << 4) + 15, (cz << 4) + 15)) {
                    loaded++;
                }
            }
        }
        return loaded;
    }

    /**
     * The highest non-air block in every column of a rectangle, which must be loaded.
     *
     * <p>Read from the world-surface heightmap, so everything above the answer is air in every
     * column: a volume that starts above it cannot overlap anything anybody built. A column in a
     * chunk that is not loaded cannot be read, and is never guessed.
     *
     * @param dimension the dimension
     * @param minX lowest block x, inclusive
     * @param minZ lowest block z, inclusive
     * @param maxX highest block x, inclusive
     * @param maxZ highest block z, inclusive
     * @return the highest surface y, or empty when any of the rectangle is not loaded
     */
    OptionalInt highestSurface(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ);

    /**
     * Space content that is not built yet but would be built into a volume when it is realized: a curated or
     * procedural object of {@code voidcraft:space} (a rock, a station, a wreck) whose bounds reach into it. A
     * heightmap reads such an object as empty sky until it is realized, and realization then writes into any
     * cell that is air, so a scenario built there would later have the object built through it.
     *
     * @param dimension the dimension
     * @param region the block volume
     * @return a description of the first such object, or empty when none reaches in (and always, in a
     *     dimension with no space content)
     */
    default Optional<String> reservedContent(DimensionKey dimension, BlockRegion region) {
        return Optional.empty();
    }

    /**
     * The first thing standing inside a volume that a heightmap cannot see: an entity other than
     * the named player, or a physics-engine ship whose world bounds reach into it.
     *
     * @param dimension the dimension
     * @param region the block volume, which must be loaded
     * @param except a player to ignore, when the one who asked is standing there
     * @return what is in the way and where, or empty when nothing is
     */
    Optional<String> obstruction(DimensionKey dimension, BlockRegion region, Optional<UUID> except);

    /**
     * The first entity standing inside a volume, other than the named player. Unlike
     * {@link #obstruction} this does not look for physics-engine ships: a hangar asks it about a
     * volume inside or beside its own carrier, whose bounds would always answer.
     *
     * @param dimension the dimension
     * @param region the block volume, which must be loaded
     * @param except a player to ignore
     * @return what is standing there and where, or empty when nothing is
     */
    Optional<String> occupant(DimensionKey dimension, BlockRegion region, Optional<UUID> except);

    /**
     * Whether any chunk of a rectangle lies in the physics engine's shipyard, where nothing may be
     * built by hand.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minZ lowest block z
     * @param maxX highest block x
     * @param maxZ highest block z
     * @return true when the rectangle touches shipyard space
     */
    boolean touchesShipyard(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ);

    /**
     * Force-loads every chunk a block rectangle touches.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minZ lowest block z
     * @param maxX highest block x
     * @param maxZ highest block z
     * @return the chunks this call forced that were not already forced, which is exactly what
     *     {@link #release} will un-force
     */
    ForcedChunks forceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ);

    /**
     * {@link #forceLoad}, without waiting for the chunks within this call: they are kept loaded from now on, but
     * loaded or generated as the world's chunk system gets to them, over the ticks that follow. A caller reads or
     * writes nothing in them until {@link #areaLoaded} says they are there (task #54: the survey of an arena
     * thousands of chunks wide had stalled one tick for 8 to 11 s, generating every chunk in it).
     *
     * <p>A stage whose loads cost nothing may load them at once; that is what this default does.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minZ lowest block z
     * @param maxX highest block x
     * @param maxZ highest block z
     * @return the chunks this call forced that were not already forced, which is exactly what {@link #release}
     *     will un-force
     */
    default ForcedChunks forceLoadInBackground(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return forceLoad(dimension, minX, minZ, maxX, maxZ);
    }

    /**
     * Gets a rectangle ready for {@link #forceLoadInBackground}, a part of it each time this is asked. To load a few
     * chunks the world's chunk system begins hundreds round them, and to begin them all in one tick stalled a slow
     * server for a second (Issue #473). Ask once a tick until the answer is yes, then force them in that tick. Nothing
     * has to be let go of if the caller gives up.
     *
     * @param dimension the dimension
     * @param minX lowest block x
     * @param minZ lowest block z
     * @param maxX highest block x
     * @param maxZ highest block z
     * @return whether it is ready
     */
    boolean readyToForceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ);

    /**
     * Un-forces what one {@link #forceLoad} forced.
     *
     * @param forced the record {@link #forceLoad} returned
     */
    void release(ForcedChunks forced);

    /**
     * Fills a volume of air with one block, to build ships on.
     *
     * @param dimension the dimension
     * @param region the volume, every cell of which must be air
     * @param block the block to lay
     * @return what was laid, for {@link #removePad}
     * @throws ScenarioStageException when any cell is not air; nothing is placed
     */
    LaidPad layPad(DimensionKey dimension, BlockRegion region, BlockTypeId block);

    /**
     * Puts air back wherever a pad's block still stands.
     *
     * @param pad the record {@link #layPad} returned
     * @return how many cells were cleared
     */
    int removePad(LaidPad pad);

    /**
     * Creates a real physics-engine ship from a small plate resting on the block below a cell.
     *
     * @param dimension the dimension
     * @param centreX the plate's centre block x
     * @param centreY the plate's layer
     * @param centreZ the plate's centre block z
     * @return the engine's ticket for the new ship, which Voidcraft discovers on a later tick
     * @throws ScenarioStageException when the engine created no ship
     */
    PlateTicket spawnPlate(DimensionKey dimension, int centreX, int centreY, int centreZ);

    /**
     * The Voidcraft ship an engine ticket became, once discovery has promoted it.
     *
     * @param ticket the ticket
     * @return the ship, or empty while it is not yet active
     */
    Optional<ShipKey> shipOf(PlateTicket ticket);

    /**
     * Names a ship in the physics engine, so an operator can find it with the engine's own tools.
     *
     * @param ship the ship
     * @param name a lower-case slug
     * @return whether the engine accepted it
     */
    boolean nameShip(ShipKey ship, String name);

    /**
     * Holds a ship still in the physics engine, or lets her go: a held ship is not moved by gravity, by
     * what she rests on or by thrust (task #54). A capital hull streamed in section by section rests on its
     * drydock with half its weight in place, and can tip; she is held while she is built.
     *
     * @param ship the ship
     * @param still whether to hold her
     * @return whether the engine still had her to hold or release
     */
    boolean holdStill(ShipKey ship, boolean still);

    /**
     * Deletes the ship a plate became, through the physics engine's own supported command, by its
     * unique engine id — whether or not Voidcraft ever discovered it.
     *
     * @param ticket the plate's ticket
     * @return whether the engine no longer has the ship
     */
    boolean deleteShip(PlateTicket ticket);

    /**
     * Turns a ship about the vertical where she stands, through the physics engine's own supported command (Issue
     * #315's spawn layout): a match hull is turned while she is still her plate, so her bow stays ship-local
     * {@code +Z} and only her world orientation changes.
     *
     * @param ship the ship
     * @param yawDegrees the right-handed rotation about world {@code +Y}, in degrees
     * @return whether the engine had her to turn; a stage that cannot turn a ship answers false
     */
    default boolean turnShip(ShipKey ship, double yawDegrees) {
        return false;
    }

    /**
     * Every physics-engine ship, loaded or not, whose name begins with a prefix (Issue #315's crash sweep).
     *
     * @param prefix a name prefix, never blank
     * @return their engine ids; empty when none, or when the stage cannot list them
     */
    default List<Long> engineShipsNamedWithPrefix(String prefix) {
        return List.of();
    }

    /**
     * Removes every loaded entity carrying a scoreboard tag, except those that also carry another (Issue #315: a
     * match's crew, #336, carry the generic match tag and their own match's tag).
     *
     * <p>Reads every loaded entity once, so it is called by a reset or the crash sweep, never every tick.
     *
     * @param tag the tag an entity must carry to be removed
     * @param unless a tag that spares an entity carrying it, or empty to spare none
     * @return how many were removed
     */
    default int removeTaggedEntities(String tag, Optional<String> unless) {
        return 0;
    }

    /**
     * @param tag a scoreboard tag
     * @return how many loaded entities carry it
     */
    default int countTaggedEntities(String tag) {
        return 0;
    }

    /**
     * @param dimension a dimension
     * @return every chunk forced in it now, by anyone, packed as {@link ForcedChunks} packs them; empty when the
     *     dimension is not loaded
     */
    default List<Long> forcedChunks(DimensionKey dimension) {
        return List.of();
    }

    /** @return how many ships the physics engine holds, loaded or not; -1 when the stage cannot say */
    default int engineShipCount() {
        return -1;
    }

    /**
     * The shipyard claim a physics-engine ship holds: the block region the engine gave her model space in, which no
     * other ship is ever given (Issue #315).
     *
     * @param ticket her plate's ticket
     * @return her claim, or empty when the engine no longer has her or the stage cannot say
     */
    default Optional<ShipyardClaim> shipyardOf(PlateTicket ticket) {
        return Optional.empty();
    }

    /**
     * Deletes the world's saved chunks of a deleted ship's shipyard claim (Issue #315, ADR-0124 D7): the engine never
     * reuses a claim, so without this every ship a match deletes leaves her region files in the save for good. Only
     * region files wholly inside the claim are touched, and only once none of their chunks is loaded; the stage's own
     * file-handling thread closes and deletes them, so nothing reads or writes one at the same time.
     *
     * @param claim a deleted ship's claim
     * @return what happened
     */
    default Purge purgeShipyard(ShipyardClaim claim) {
        return new Purge(Purge.Status.UNSUPPORTED, 0, 0L, "this stage cannot delete saved chunks");
    }

    /**
     * Where a player stands now, without recording anything: for a scenario that reacts to where its
     * player walks, as an airlock that cycles when someone steps up to it does.
     *
     * @param player the player
     * @param dimension the dimension the scenario is staged in
     * @return their feet, or empty when they are offline or in another dimension
     */
    Optional<WorldPoint> observerPosition(UUID player, DimensionKey dimension);

    /**
     * Where a player stands now, in whatever dimension, recording nothing (unlike {@link #captureObserver}): for a
     * start that must know whether clearing the scenario before it carried its player back where they came from.
     *
     * @param player the player
     * @return their dimension, feet, facing and game mode; empty when they are offline or this stage cannot say
     */
    default Optional<ObserverSnapshot> standing(UUID player) {
        return Optional.empty();
    }

    /**
     * Records what a player's camera looks like now, so it can be put back.
     *
     * @param player the player
     * @return the snapshot, or empty when the player is not online
     */
    Optional<ObserverSnapshot> captureObserver(UUID player);

    /**
     * Makes a player an observer: a spectator at a point, looking at another.
     *
     * @param player the player
     * @param dimension the dimension
     * @param eye where to stand
     * @param lookAt what to face
     * @return whether the player was moved; a player who is offline, has left the dimension, or
     *     was already handed back is left alone
     */
    boolean placeObserver(UUID player, DimensionKey dimension, WorldPoint eye, WorldPoint lookAt);

    /**
     * Puts a player's game mode and position back as a snapshot recorded them, and stops moving
     * them. A player who left while observing was already put back as they left; one who is
     * offline now is put back when they rejoin.
     *
     * @param snapshot the snapshot
     * @return true when they are back (now or earlier), false when it waits on their rejoining
     */
    boolean restoreObserver(ObserverSnapshot snapshot);

    /**
     * Captures a player's game mode and switches them to Creative, without moving them: a normal
     * free-flying observer who takes no fall, explosion or combat damage and cannot be knocked into
     * anything. Unlike {@link #placeObserver}, this never teleports and never sets Spectator.
     *
     * @param player the player
     * @return the snapshot to give to {@link #restoreObserverGameMode}, or empty when offline
     */
    Optional<ObserverSnapshot> secureObserver(UUID player);

    /**
     * Walks a player aboard: moves them to stand at a point, facing another, and changes nothing
     * else about them — not their game mode, not their inventory. Unlike {@link #placeObserver} this
     * never makes them a spectator: they arrive as a crew member who can walk, sit at a console and
     * use it, which is the point of putting them there.
     *
     * @param player the player
     * @param dimension the dimension the ship is in
     * @param feet where their feet go
     * @param lookAt what they face
     * @return where they stood before, to hand back to {@link #returnPlayer}; empty when they are
     *     offline or in another dimension, and so were not moved
     */
    Optional<ObserverSnapshot> boardPlayer(UUID player, DimensionKey dimension, WorldPoint feet, WorldPoint lookAt);

    /**
     * Puts a player {@link #boardPlayer} moved back where they stood, without touching their game
     * mode. A player who is offline, or has gone to another dimension, is left where they are: the
     * position is a courtesy so a stopped scenario does not drop them from the sky, not a promise.
     *
     * @param snapshot what {@link #boardPlayer} returned
     * @return whether they were moved back
     */
    boolean returnPlayer(ObserverSnapshot snapshot);

    /**
     * Walks a player aboard from wherever they are, across a dimension change if need be (Issue #316): a match's
     * arena is in its own dimension, usually {@code voidcraft:space}, and its participants start wherever they stood.
     * Otherwise exactly {@link #boardPlayer}: game mode and inventory are left alone.
     *
     * @param player the player
     * @param dimension the dimension the ship is in
     * @param feet where their feet go
     * @param lookAt what they face
     * @return where they stood before, dimension included, for {@link #returnPlayerAcross}; empty when offline
     */
    default Optional<ObserverSnapshot> boardPlayerAcross(UUID player, DimensionKey dimension, WorldPoint feet,
            WorldPoint lookAt) {
        return boardPlayer(player, dimension, feet, lookAt);
    }

    /**
     * Puts a player {@link #boardPlayerAcross} moved back where they stood, in the dimension they stood in, from
     * wherever they are now.
     *
     * @param snapshot what {@link #boardPlayerAcross} returned
     * @return whether they were moved back; false when they are offline
     */
    default boolean returnPlayerAcross(ObserverSnapshot snapshot) {
        return returnPlayer(snapshot);
    }

    /**
     * Puts back only the game mode a snapshot recorded, and never moves the player. A player who is
     * offline now is put back when they rejoin, exactly as {@link #restoreObserver} does for its own
     * bookkeeping; the two are independent and a player may be tracked by at most one of them at a
     * time under how the scenario framework calls this port today.
     *
     * @param snapshot the snapshot {@link #secureObserver} returned
     * @return true when they are back (now or earlier), false when it waits on their rejoining
     */
    boolean restoreObserverGameMode(ObserverSnapshot snapshot);

    /**
     * Keeps one player from breaking or placing a block, or using a console, anywhere in a volume,
     * for as long as the guard stands. At most one guard is active at a time; a new one replaces
     * whatever the last one covered without needing a {@link #clearObserverGuard} first.
     *
     * <p>The volume is deliberately coarse — a run's whole surveyed arena, not a per-ship lookup —
     * because resolving "which physics-engine ship owns this block" is knowledge this stage does not
     * have and must not gain: {@link ScenarioShipFactory} is already the seam that keeps Valkyrien
     * Skies types out of it. A ship that ends up outside the guarded volume is not protected by it.
     *
     * @param player the player to keep out
     * @param dimension where the volume is
     * @param volume the block volume, inclusive on every face
     */
    void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume);

    /** Lifts whatever {@link #guardFromObserver} last set. Safe to call when nothing is guarded. */
    void clearObserverGuard();

    /**
     * Tells a player one line, and logs it.
     *
     * @param player who asked, if anybody; the server log always gets the line
     * @param line the text
     */
    void announce(Optional<UUID> player, String line);

    /**
     * The same words as data, for a view where chat cannot be read (chasestage, 2026-12-30): sent to that one player
     * only, and only to a client that reads them. A stage with no players drops it.
     *
     * @param player who asked, if anybody
     * @param caption the words on the picture
     */
    default void caption(Optional<UUID> player, dev.voidcraft.contract.scenario.ScenarioCaption caption) {
    }

    /**
     * How long the most recently completed server tick took, for the scenario's own measurements.
     *
     * @return nanoseconds, or empty when the server does not report it
     */
    OptionalLong lastServerTickNanos();

    /**
     * The clock a streamed build's time budget ({@link BuildTuning#nanosPerTick}) is read from: the JVM's monotonic
     * clock, which a test stage may replace to make a tick's time exact.
     *
     * @return nanoseconds from an arbitrary origin
     */
    default long nanoTime() {
        return System.nanoTime();
    }

    /**
     * A dimension's vertical build range.
     *
     * @param minY lowest buildable y, inclusive
     * @param maxY the height limit, exclusive
     * @param ceiling whether the dimension has a roof, as the Nether's bedrock does, so its surface
     *     heightmap reads the roof rather than the ground
     */
    record BuildLimits(int minY, int maxY, boolean ceiling) {
    }

    /**
     * A shipyard claim, in chunk columns, inclusive.
     *
     * @param dimension the dimension whose save holds it
     * @param minChunkX lowest chunk x
     * @param minChunkZ lowest chunk z
     * @param maxChunkX highest chunk x
     * @param maxChunkZ highest chunk z
     */
    record ShipyardClaim(DimensionKey dimension, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ) {
        public ShipyardClaim {
            Objects.requireNonNull(dimension, "dimension");
            if (maxChunkX < minChunkX || maxChunkZ < minChunkZ) {
                throw new IllegalArgumentException("an empty claim");
            }
        }

        @Override
        public String toString() {
            return dimension + " chunks " + minChunkX + "," + minChunkZ + " to " + maxChunkX + "," + maxChunkZ;
        }
    }

    /**
     * What one {@link #purgeShipyard} did.
     *
     * @param status whether it deleted, must wait, or cannot
     * @param files how many region files it deleted
     * @param bytes how many bytes they held
     * @param detail why it waits or cannot, or what it deleted
     */
    record Purge(Status status, int files, long bytes, String detail) {
        /** Whether a purge happened. */
        public enum Status {
            /** Every region file of the claim is gone (or there were none). */
            PURGED,
            /** A chunk of the claim is still loaded, or its dimension is: try again later. */
            WAITING,
            /** This stage cannot, or the claim is not one it may touch; never retried. */
            UNSUPPORTED
        }

        public Purge {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /**
     * Chunks one force-load newly forced.
     *
     * @param dimension the dimension
     * @param chunks packed chunk positions, {@code (x & 0xffffffffL) | ((long) z << 32)}
     */
    record ForcedChunks(DimensionKey dimension, List<Long> chunks) {
        public ForcedChunks {
            Objects.requireNonNull(dimension, "dimension");
            chunks = List.copyOf(chunks);
        }
    }

    /**
     * A pad one {@link #layPad} laid.
     *
     * @param dimension the dimension
     * @param region the volume
     * @param block the block laid
     */
    record LaidPad(DimensionKey dimension, BlockRegion region, BlockTypeId block) {
        public LaidPad {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(region, "region");
            Objects.requireNonNull(block, "block");
        }
    }

    /**
     * The engine's identity for a ship a plate became.
     *
     * @param engineShipId the physics engine's ship id
     * @param centreX the plate's centre x
     * @param centreY the plate's layer
     * @param centreZ the plate's centre z
     */
    record PlateTicket(long engineShipId, int centreX, int centreY, int centreZ) {
    }

    /**
     * A player's camera before a scenario moved it.
     *
     * @param player the player
     * @param dimension where they were
     * @param position their feet
     * @param yaw their yaw
     * @param pitch their pitch
     * @param gameMode their game mode's id, such as {@code survival}
     */
    record ObserverSnapshot(
            UUID player, DimensionKey dimension, WorldPoint position, float yaw, float pitch, String gameMode) {
        public ObserverSnapshot {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(position, "position");
            Objects.requireNonNull(gameMode, "gameMode");
        }
    }
}
