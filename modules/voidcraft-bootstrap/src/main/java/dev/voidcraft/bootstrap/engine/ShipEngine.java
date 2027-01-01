package dev.voidcraft.bootstrap.engine;

import java.io.InputStream;
import net.minecraft.server.MinecraftServer;

/**
 * The ship engine the mod was built on, before any world is open. {@link #attachTo} gives the ships of one running
 * server; an engine object holds no world of its own, so a second server in the same process gets its own.
 */
public interface ShipEngine {

    /** Registers what the engine's side of Voidcraft saves with a chunk or a level. Once, before any world loads. */
    void registerAttachments();

    /**
     * Takes up the ships of a server that has just started. Once per server, on the game thread.
     *
     * @param server the running server
     * @param worldResidency whether the world's chunks around a moving ship are kept loaded
     * @param flightProbe whether each physics step's thrust and velocity are recorded for {@code inspect flight}
     * @return that server's ships
     */
    ShipWorld attachTo(MinecraftServer server, boolean worldResidency, boolean flightProbe);

    /**
     * Sets who hears of a player's use of the assembler item.
     *
     * @param watch the watch, or null when the server stops
     */
    void watchAssemblies(AssemblyWatch watch);

    /**
     * Sets who knows the crew an artificial gravity field holds. The engine carries nobody a field holds
     * ({@link CrewCarry#forgetCarrier}), and must still do for them what it does for the crew it carries itself:
     *
     * <ul>
     *   <li>what they drop moves on with their ship, and what they shoot or throw starts with her velocity there;</li>
     *   <li>they are saved with their place in her frame, are put back there on her deck when they are loaded, and
     *       {@link HeldCrew#returned} is told;</li>
     *   <li>a block may not be put into them, judged by where they stand on her;</li>
     *   <li>{@link HeldCrew#shipsMoved} is called once a tick, after the ships and those they carry have moved.</li>
     * </ul>
     *
     * @param crew who knows them, or null once a server has stopped: players are saved after everything else has ended
     */
    void setHeldCrew(HeldCrew crew);

    /** @return the ship load distances the engine is running with */
    ShipLoadDistances loadDistances();

    /**
     * Opens one of the tables in this jar that tell the engine what Voidcraft's blocks weigh, in the engine's own
     * format, so that a hull's mass is estimated from the numbers she will really be given.
     *
     * @param table the table's name, without folder or ending
     * @return the table, or null when there is none of that name
     */
    InputStream blockMassTable(String table);
}
