package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/** Pure distance, area, category/mass, obstruction, and cap policy for one source/entity pair. */
public final class DecompressionEffectMath {

    private DecompressionEffectMath() {
    }

    public static Optional<ModelVector> velocityChange(
            DecompressionSource source,
            DecompressionEntitySnapshot entity,
            DecompressionTuning tuning) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(tuning, "tuning");
        if (entity.obstructed()
                || !tuning.affectedCategories().contains(entity.category())
                || source.severity() <= 0.0) {
            return Optional.empty();
        }
        ModelVector towardSource = source.position().minus(entity.position());
        double distance = towardSource.length();
        if (distance == 0.0 || distance >= tuning.effectRadiusMetres()) {
            return Optional.empty();
        }
        double falloff = 1.0 - distance / tuning.effectRadiusMetres();
        double areaScale = Math.min(tuning.maximumAreaScale(), Math.sqrt(source.areaCells()));
        double speed = tuning.maximumSourceForceNewtons()
                * source.severity()
                * falloff
                * areaScale
                * tuning.effectStepSeconds()
                / entity.effectiveMassKilograms();
        speed = Math.min(speed, tuning.maximumSourceVelocityChangeMetresPerSecond());
        if (speed <= 0.0) {
            return Optional.empty();
        }
        return Optional.of(towardSource.scaled(speed / distance));
    }

    /** Clamp a sum without changing its direction. */
    public static ModelVector clamp(ModelVector value, double maximumLength) {
        Objects.requireNonNull(value, "value");
        if (!Double.isFinite(maximumLength) || maximumLength <= 0.0) {
            throw new IllegalArgumentException("maximum length must be finite and positive");
        }
        double length = value.length();
        return length <= maximumLength ? value : value.scaled(maximumLength / length);
    }
}
