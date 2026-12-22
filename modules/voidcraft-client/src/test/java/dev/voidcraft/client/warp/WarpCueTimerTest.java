package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The warp's sounds fall on the new picture's beats, by when they start and nothing else. */
class WarpCueTimerTest {

    private static final long S = 1_000_000_000L;
    private static final long TICK = S / 20;

    @Test
    void theDropOutsThumpFallsAsSheGoesThroughTheMuzzle() {
        WarpCueTimer timer = new WarpCueTimer();
        assertEquals(Optional.empty(), timer.start(CombatCue.WARP_DROP_OUT, S), "not with its record");
        long now = S;
        Optional<CombatCue> played = Optional.empty();
        while (played.isEmpty() && now < 2 * S) {
            now += TICK;
            played = timer.due(now);
        }
        assertEquals(Optional.of(CombatCue.WARP_DROP_OUT), played);
        double thump = (now - S) / 1e9 + WarpCueTimer.DROP_OUT_THUMP_SECONDS;
        assertEquals(WarpConductor.MUZZLE_SECONDS, thump, .025, "to the nearest tick");
        assertEquals(Optional.empty(), timer.due(now + S), "once");
    }

    /** The number is the sample's: someone who renders it again with its thump elsewhere has to move this too. */
    @Test
    void theThumpIsWhereTheSampleHasIt() throws IOException {
        Path at = Path.of("").toAbsolutePath();
        while (at != null && !Files.exists(at.resolve("settings.gradle"))) {
            at = at.getParent();
        }
        assertTrue(at != null, "the repository root is above the working directory");
        String script = Files.readString(at.resolve("scripts/render-warp-sounds.py"));
        Matcher thump = Pattern.compile("def drop_out\\(\\):.*?thump = [^\\n]*_env\\(t, [\\d.]+, [\\d.]+, ([\\d.]+)\\)",
                Pattern.DOTALL).matcher(script);
        assertTrue(thump.find(), "the drop-out still has a thump");
        assertEquals(Double.parseDouble(thump.group(1)), WarpCueTimer.DROP_OUT_THUMP_SECONDS, 1e-9);
        assertEquals(WarpConductor.MUZZLE_SECONDS, WarpCueTimer.delayNanos(CombatCue.WARP_DROP_OUT) / 1e9
                + WarpCueTimer.DROP_OUT_THUMP_SECONDS, 1e-9);
    }

    @Test
    void everyOtherStepSoundsWithItsRecord() {
        WarpCueTimer timer = new WarpCueTimer();
        for (CombatCue cue : WarpCues.CREW_ONE_SHOTS) {
            if (cue != CombatCue.WARP_DROP_OUT) {
                assertEquals(Optional.of(cue), timer.start(cue, S), cue.name());
                assertEquals(Optional.empty(), timer.due(5 * S), cue + " is not played again");
            }
        }
        // A step that sounds at once puts out one that was waiting: she is past it.
        timer.start(CombatCue.WARP_DROP_OUT, S);
        timer.start(CombatCue.WARP_ARM, S + TICK);
        assertEquals(Optional.empty(), timer.due(5 * S));
        assertEquals(Optional.empty(), timer.start(CombatCue.WARP_DROP_OUT, 6 * S));
    }

    @Test
    void someoneWhoLeavesBeforeItSoundsDoesNotHearIt() {
        WarpCueTimer timer = new WarpCueTimer();
        assertEquals(Optional.empty(), timer.start(CombatCue.WARP_DROP_OUT, S));
        timer.cancel();
        assertEquals(Optional.empty(), timer.due(5 * S));
    }
}
