package dev.voidcraft.adapter.fabric.client.seat;

import dev.voidcraft.adapter.fabric.seat.VoidcraftSeatEntity;
import dev.voidcraft.client.seat.SeatMode;
import dev.voidcraft.client.seat.VirtualStick;
import dev.voidcraft.contract.seat.SeatStatusProjection;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

/**
 * What this client knows about its own seat (ADR-0125, ADR-0126): whether the local player sits in a Voidcraft
 * chair, the console words the server sent its occupant, and the pilot's own client-side choices (focus mode, mouse
 * flight, free look, fire group). Nothing here is authority: every choice that changes the ship is a request the
 * server decides.
 */
public final class SeatClientState {

    private static volatile Optional<SeatStatusProjection> status = Optional.empty();
    private static long statusTick;
    private static long tick;
    private static long statusSerial;
    private static boolean wasSeated;
    private static SeatMode mode = SeatMode.COMBAT;
    private static boolean mouseFlight = true;
    private static boolean freeLook;
    private static int fireGroup;
    private static final VirtualStick STICK = new VirtualStick();

    private SeatClientState() {
    }

    /** @return whether the local player rides a Voidcraft seat */
    public static boolean seated() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && player.getVehicle() instanceof VoidcraftSeatEntity;
    }

    /** @return the chair the local player sits in, the cell its seat stands in */
    public static Optional<BlockPos> chair() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !(player.getVehicle() instanceof VoidcraftSeatEntity seat)) {
            return Optional.empty();
        }
        return Optional.of(seat.blockPosition());
    }

    static void accept(Optional<SeatStatusProjection> received) {
        status = received;
        statusTick = tick;
        statusSerial++;
    }

    /**
     * @return a number that changes whenever new console words arrive: what a sheet painted from the Helm words
     *         compares, since it reads them through a function
     */
    public static long statusSerial() {
        return statusSerial;
    }

    /** @return the occupant's own console words, empty when the server sent none */
    public static Optional<SeatStatusProjection> status() {
        return status;
    }

    /** @return client ticks since the server last sent the occupant's words */
    public static long ticksSinceStatus() {
        return tick - statusTick;
    }

    static void advanceTick() {
        tick++;
        boolean now = seated();
        if (wasSeated && !now) {
            // Only on standing up. The server sends the first words as the player is put in the seat, and the
            // passenger change can reach this client a tick after them: clearing on every unseated tick would drop
            // those words, and on an idle ship they would never be sent again.
            status = Optional.empty();
            statusSerial++;
            STICK.centre();
            freeLook = false;
        }
        wasSeated = now;
    }

    /** @return the focus mode */
    public static SeatMode mode() {
        return mode;
    }

    static void mode(SeatMode next) {
        mode = next;
    }

    /** @return whether the mouse moves the stick rather than the head */
    public static boolean mouseFlight() {
        return mouseFlight;
    }

    static void toggleMouseFlight() {
        mouseFlight = !mouseFlight;
        STICK.centre();
    }

    /** @return whether the pilot is holding free look */
    public static boolean freeLook() {
        return freeLook;
    }

    static void freeLook(boolean held) {
        freeLook = held;
    }

    /** @return the virtual stick */
    public static VirtualStick stick() {
        return STICK;
    }

    /** @return the index of the fire group the trigger fires, into {@link SeatFireGroups#of} */
    public static int fireGroup() {
        return fireGroup;
    }

    static void fireGroup(int next) {
        fireGroup = next;
    }

    /** @return the client tick count, for animation */
    public static long tick() {
        return tick;
    }
}
