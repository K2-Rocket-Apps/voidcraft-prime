package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Group;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Role;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Tractor console says what the tractor's rules call for, word for word (TRACTOR_LOGIC, what the players see). */
class TractorConsoleWordsTest {

    private static String word(TractorEmitterPhase phase, double progress, double seconds, boolean quick,
            boolean again, TractorMode mode, int strain) {
        return EnglishWords.of(TractorConsoleWords.state(new Tile(1, 1, phase, progress, seconds, quick, again, mode,
                strain, 0, Role.NONE, false, false, Optional.empty())));
    }

    @Test
    @DisplayName("every state of an emitter has the rules' own word")
    void states() {
        assertEquals("COLD", word(TractorEmitterPhase.COLD, 0, 0, false, false, TractorMode.RELEASE, 0));
        assertEquals("BOOTING 62%", word(TractorEmitterPhase.BOOTING, 0.624, 0.7, false, false, TractorMode.TOW, 0));
        assertEquals("READY", word(TractorEmitterPhase.READY, 0, 0, false, false, TractorMode.RELEASE, 0));
        assertEquals("CHARGING 0.8 s", word(TractorEmitterPhase.CHARGING, 0.3, 0.8, false, false, TractorMode.TOW, 0));
        assertEquals("QUICK START", word(TractorEmitterPhase.CHARGING, 0.3, 0.8, true, false, TractorMode.TOW, 0));
        assertEquals("QUICK START", word(TractorEmitterPhase.BOOTING, 0.3, 0.8, true, false, TractorMode.TOW, 0));
        assertEquals("LATCHING", word(TractorEmitterPhase.LATCHING, 0.3, 0.8, false, false, TractorMode.TOW, 0));
        assertEquals("AUTO RE-LATCH", word(TractorEmitterPhase.LATCHING, 0.3, 0.8, false, true, TractorMode.TOW, 0));
        assertEquals("HOLDING · TOW", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.TOW, 3));
        assertEquals("STRAIN 14/20", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.TOW, 14));
        assertEquals("WARM 3.4 s", word(TractorEmitterPhase.WARM, 0.3, 3.44, false, false, TractorMode.TOW, 0));
        assertEquals("CLOSING", word(TractorEmitterPhase.CLOSING, 0.3, 0.8, false, false, TractorMode.RELEASE, 0));
        assertEquals("TRIPPED · cooling", word(TractorEmitterPhase.TRIPPED, 0, 0, false, false, TractorMode.TOW, 0));
        assertEquals("NO POWER", word(TractorEmitterPhase.NO_POWER, 0, 0, false, false, TractorMode.TOW, 0));
        assertEquals("OFFLINE", word(TractorEmitterPhase.OFFLINE, 0, 0, false, false, TractorMode.TOW, 0));
    }

    @Test
    @DisplayName("strain is called out from half way to the break, and each mode is named while it holds")
    void strainAndModes() {
        assertEquals("HOLDING · HOLD", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.HOLD, 9));
        assertEquals("STRAIN 10/20", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.HOLD, 10));
        assertEquals("HOLDING · PULL", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.PULL, 0));
        assertEquals("HOLDING · PUSH", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.PUSH, 0));
        assertEquals("HOLDING · DOCK", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.DOCK, 0));
    }

    @Test
    @DisplayName("a group says how it stands, and which emitter came in")
    void groups() {
        assertEquals("CAN'T HOLD HER", EnglishWords.of(TractorConsoleWords.status(Status.CANT_HOLD, 0)));
        assertEquals("UNDER CAP", EnglishWords.of(TractorConsoleWords.status(Status.UNDER_CAP, 0)));
        assertEquals("SYNC 0.4 s", EnglishWords.of(TractorConsoleWords.status(Status.SYNC, 0.4)));
        assertEquals("", EnglishWords.of(TractorConsoleWords.status(Status.NONE, 0)));
        assertEquals("T2 came in", EnglishWords.of(TractorConsoleWords.cameIn(2)));
    }

    @Test
    @DisplayName("force reads in kilonewtons, and in meganewtons from a thousand")
    void force() {
        assertEquals("90 / 400 kN", EnglishWords.of(TractorConsoleWords.force(90, 400)));
        assertEquals("2.9 / 2.5 MN", EnglishWords.of(TractorConsoleWords.force(2900, 2500)));
        assertEquals("0.4 / 2.5 MN", EnglishWords.of(TractorConsoleWords.force(400, 2500)));
    }

    /** The sample Tow line with nothing picked, aimed at the Kestrel, refused, and {@code emitters} aboard. */
    private static TractorConsoleView aimedAtKestrel(TractorConsoleView v, int group, int emitters) {
        return aimedAtKestrel(v, group, emitters, Optional.of(Component.literal("Her shield turns the beam")));
    }

    private static TractorConsoleView aimedAtKestrel(TractorConsoleView v, int group, int emitters,
            Optional<Component> refusal) {
        return new TractorConsoleView(v.level(), v.groups(), group, v.tiles(), v.tile(), v.page(), v.blips(),
                v.cones(), v.mapRange(), v.strength(), v.length(), v.cameIn(), v.live(), v.lit(), v.signal(),
                v.watching(), v.replay(), Optional.of(Component.literal("Kestrel")), 3,
                refusal, emitters, 1);
    }

    @Test
    @DisplayName("N OF M: M is every emitter the ship has, past the rows the seat was sent")
    void reachCountsTheShip() {
        TractorConsoleView view = aimedAtKestrel(TractorConsoleSamples.towLine(), -1, 20);
        assertEquals("3 OF 20 REACH HER", EnglishWords.of(TractorConsoleWords.reach(view)));
        assertEquals("Target Kestrel. 3 of 20 emitters reach.", EnglishWords.of(TractorConsoleWords.narration(
                aimedAtKestrel(TractorConsoleSamples.towLine(), -1, 20, Optional.empty()))));
    }

    @Test
    @DisplayName("the refusal is told beside the designation, not beside another hull's group")
    void refusalOnlyForThePicked() {
        TractorConsoleView v = TractorConsoleSamples.towLine();
        assertEquals("Her shield turns the beam", EnglishWords.of(TractorConsoleWords.narration(aimedAtKestrel(v, -1,
                10))));
        List<Group> other = v.groups().stream().map(g -> new Group(g.number(), g.target(), g.mode(), g.linked(),
                g.total(), g.force(), g.need(), g.strain(), g.heat(), g.status(), g.seconds(), g.members(), false))
                .toList();
        TractorConsoleView strake = aimedAtKestrel(new TractorConsoleView(v.level(), other, 0, v.tiles(), v.tile(),
                v.page(), v.blips(), v.cones(), v.mapRange(), v.strength(), v.length(), v.cameIn(), v.live(),
                v.lit(), v.signal(), v.watching(), v.replay()), 0, 10);
        assertEquals("Strake, TOW, 2 of 2 emitters linked, strain 14 of 20, heat 640 of 1000",
                EnglishWords.of(TractorConsoleWords.narration(strake)), "the Strake was refused nothing");
    }
}
