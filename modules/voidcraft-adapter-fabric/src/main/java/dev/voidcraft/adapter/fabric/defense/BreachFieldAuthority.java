package dev.voidcraft.adapter.fabric.defense;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Who owns a placed emergency breach field block (ADR-0148 D4): the one question a field block asks on its own
 * scheduled tick, so a field can never outlive the field system's ledger.
 *
 * <p>The composition root installs the real answer once the hull field system exists. Until then (and on a client)
 * every field is {@link Verdict#UNKNOWN} and is simply checked again later, so a field is never removed because the
 * server had not finished starting.
 */
public final class BreachFieldAuthority {

    /** What the ledger says about one field block. */
    public enum Verdict {
        /** The cell is in a live field of the ship that holds it: keep it. */
        OWNED,
        /** The block is on a ship whose ledger does not hold it: the ship's field system removes it. */
        UNOWNED_ON_SHIP,
        /** The block is not on any ship at all (an operator's {@code /setblock}): it removes itself. */
        NOT_ON_SHIP,
        /** The answer is not known yet (the ship is still loading): ask again later. */
        UNKNOWN
    }

    /** The installed answer. */
    @FunctionalInterface
    public interface Owner {

        /**
         * @param level the level the block is in
         * @param pos where it is
         * @return the verdict; an implementation that answers {@link Verdict#UNOWNED_ON_SHIP} has already queued the
         *     block's removal through the Ship API
         */
        Verdict check(ServerLevel level, BlockPos pos);
    }

    private static volatile Owner owner = (level, pos) -> Verdict.UNKNOWN;

    private BreachFieldAuthority() {
    }

    /**
     * Installs the composition root's answer.
     *
     * @param installed the owner check
     */
    public static void install(Owner installed) {
        owner = Objects.requireNonNull(installed, "installed");
    }

    /** Removes the installed answer (a server stopping): every field is unknown again. */
    public static void reset() {
        owner = (level, pos) -> Verdict.UNKNOWN;
    }

    /**
     * Asks the installed answer, never throwing: a failing check keeps the block and asks again later.
     *
     * @param level the level
     * @param pos the block
     * @return the verdict
     */
    public static Verdict check(ServerLevel level, BlockPos pos) {
        try {
            Verdict verdict = owner.check(level, pos);
            return verdict == null ? Verdict.UNKNOWN : verdict;
        } catch (RuntimeException failed) {
            return Verdict.UNKNOWN;
        }
    }
}
