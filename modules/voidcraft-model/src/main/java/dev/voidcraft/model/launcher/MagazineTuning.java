package dev.voidcraft.model.launcher;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.MunitionKind;
import java.util.Objects;

/**
 * Fixed per-magazine-family balance constants. Not persisted — every mount of a family shares one
 * tuning, looked up by family at the call site, exactly like {@link LauncherTuning}.
 *
 * @param capacity maximum rounds the magazine can hold
 * @param reloadTicksPerRound ticks required to restore one round while below capacity
 */
public record MagazineTuning(int capacity, int reloadTicksPerRound) {

    public MagazineTuning {
        requirePositive(capacity, "capacity");
        requirePositive(reloadTicksPerRound, "reloadTicksPerRound");
    }

    /**
     * A torpedo magazine: small capacity, long per-round reload — heavy ordnance is bulky and
     * slow to rack.
     */
    public static MagazineTuning torpedoMagazineDefaults() {
        return new MagazineTuning(4, 200);
    }

    /**
     * A missile magazine: larger capacity, shorter per-round reload — lighter rounds rack
     * faster.
     */
    public static MagazineTuning missileMagazineDefaults() {
        return new MagazineTuning(12, 60);
    }

    /**
     * The one tuning every magazine holding a munition kind shares.
     *
     * @param kind the loaded munition
     * @return that family's tuning
     */
    public static MagazineTuning forKind(MunitionKind kind) {
        Objects.requireNonNull(kind, "kind");
        return switch (kind) {
            case TORPEDO -> torpedoMagazineDefaults();
            case MISSILE -> missileMagazineDefaults();
            case NULLSTAR -> throw new IllegalArgumentException("a Nullstar is never held in a magazine");
            case FLAK -> throw new IllegalArgumentException("a flak shell is never held in a magazine");
        };
    }

    /**
     * The tuning a magazine of this class holding this munition shares with every other.
     *
     * <p>Issue #271: a light magazine holds half the rounds (at least one) and racks at the
     * standard rate; a capital magazine holds half again as many and racks each round in four
     * fifths of the time. {@link ComponentGrade#STANDARD} is exactly {@link #forKind(MunitionKind)}.
     *
     * @param kind the loaded munition
     * @param grade the magazine's class
     * @return the tuning
     */
    public static MagazineTuning forKind(MunitionKind kind, ComponentGrade grade) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(grade, "grade");
        MagazineTuning standard = forKind(kind);
        return switch (grade) {
            case STANDARD -> standard;
            case LIGHT -> new MagazineTuning(
                    ComponentGrade.scale(standard.capacity(), 500, 1), standard.reloadTicksPerRound());
            case CAPITAL -> new MagazineTuning(
                    ComponentGrade.scale(standard.capacity(), 1500, 1),
                    ComponentGrade.scale(standard.reloadTicksPerRound(), 800, 1));
            // ADR-0174: larger rounds, so a supercapital magazine holds as many as a capital one and a
            // strategic one fewer, each racked faster.
            case SUPERCAPITAL -> new MagazineTuning(
                    ComponentGrade.scale(standard.capacity(), 1500, 1),
                    ComponentGrade.scale(standard.reloadTicksPerRound(), 700, 1));
            case STRATEGIC -> new MagazineTuning(
                    ComponentGrade.scale(standard.capacity(), 1000, 1),
                    ComponentGrade.scale(standard.reloadTicksPerRound(), 600, 1));
        };
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive, got " + value);
        }
    }
}
