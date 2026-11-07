package dev.voidcraft.adapter.fabric.transporter;

import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/**
 * Who owns a brig field block (plan section 5.12): the composition root installs the answer from the brig cages, and
 * each field block asks it now and then. A block nobody owns (one a crash left behind, or a {@code /setblock}) removes
 * itself, so a cage never outlives the detention that raised it.
 */
public final class BrigFieldAuthority {

    /** What the cages say about one field block. */
    public enum Verdict {
        /** A held cage owns it: keep it. */
        OWNED,
        /** Nothing owns it: remove it. */
        UNOWNED,
        /** Not known yet (the server is starting, the ship loading): ask again later. */
        UNKNOWN
    }

    /** The installed answer. */
    @FunctionalInterface
    public interface Owner {

        /**
         * @param level the level the block is in
         * @param pos where it is
         * @return the verdict
         */
        Verdict check(ServerLevel level, BlockPos pos);
    }

    private static volatile Owner owner = (level, pos) -> Verdict.UNKNOWN;

    private BrigFieldAuthority() {
    }

    /** @param installed the composition root's answer */
    public static void install(Owner installed) {
        owner = Objects.requireNonNull(installed, "installed");
    }

    /** A server stopping: every field is unknown again. */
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
