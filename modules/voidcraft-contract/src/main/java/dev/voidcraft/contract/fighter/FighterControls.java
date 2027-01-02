package dev.voidcraft.contract.fighter;

import dev.voidcraft.model.fighter.FighterActivity;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One client tick at the fighter's controls.
 *
 * @param style the flight style the pilot has chosen
 * @param activity what the pilot asked to do; empty unless it was chosen this tick
 * @param input the controls
 * @param viewTick the server tick the client was drawing
 * @param shot which way a shot left the guns this tick; empty when none did
 */
public record FighterControls(FighterStyle style, Optional<FighterActivity> activity, FighterInput input,
        double viewTick, Optional<WorldVector> shot) {

    public FighterControls {
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(activity, "activity");
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(shot, "shot");
    }
}
