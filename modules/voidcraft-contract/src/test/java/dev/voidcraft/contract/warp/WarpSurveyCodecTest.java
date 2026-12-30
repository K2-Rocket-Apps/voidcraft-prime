package dev.voidcraft.contract.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.navigation.ChartLevel;
import dev.voidcraft.model.survey.SurveyInstrument;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0193: the survey ahead in warp as it crosses the wire, {@code voidcraft:warp_survey}. */
class WarpSurveyCodecTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-centauri");
    private static final WarpSurveyProjection.Place SOL =
            new WarpSurveyProjection.Place(new CelestialKey("voidcraft", "sol"), "Sol");
    private static final WarpSurveyProjection.Place CENTAURI =
            new WarpSurveyProjection.Place(new CelestialKey("voidcraft", "centauri"), "Alpha Centauri");

    private final WarpSurveyCodec codec = new WarpSurveyCodec();

    private static WarpSurveyProjection.Find find(String path, String name, ChartLevel level, long tick) {
        return new WarpSurveyProjection.Find(new WarpSurveyProjection.Place(new CelestialKey("voidcraft", path), name),
                level, SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, tick, true);
    }

    private static WarpSurveyProjection picture() {
        return new WarpSurveyProjection(Optional.of(new WarpSurveyProjection.Toward(LANE, CENTAURI, SOL, true, List.of(
                new WarpSurveyProjection.Progress(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 1000,
                        true),
                new WarpSurveyProjection.Progress(SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 500,
                        false)))),
                List.of(find("sol/mars", "Mars", ChartLevel.RESOLVED, 140),
                        new WarpSurveyProjection.Find(new WarpSurveyProjection.Place(
                                new CelestialKey("voidcraft", "sol/jupiter"), "Jupiter"), ChartLevel.SURVEYED,
                                SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.CAPITAL, 120, false)),
                3, 200);
    }

    @Test
    @DisplayName("a picture round trips: her destination, each instrument's share and her finds with who and when")
    void roundTrips() {
        WarpSurveyProjection picture = picture();
        byte[] bytes = codec.encode(picture);
        assertEquals(WarpSurveyCodec.VERSION, bytes[0]);
        WarpSurveyProjection back = codec.decode(bytes);
        assertEquals(picture, back);
        assertEquals("Sol", back.survey().orElseThrow().toward().name());
        assertEquals(500, back.survey().orElseThrow().instruments().get(1).donePermille());
        assertEquals(SurveyInstrument.DEEP_PLANET_SCANNER, back.finds().get(1).instrument());
        assertEquals(140, back.finds().get(0).tick());
        assertEquals(3, back.omittedFinds());
        assertEquals(WarpSurveyProjection.NONE, codec.decode(codec.encode(WarpSurveyProjection.NONE)));
        assertTrue(WarpSurveyProjection.NONE.isEmpty());
    }

    @Test
    @DisplayName("the fullest picture fits its budget, and one over it is refused")
    void bounded() {
        String longName = "N".repeat(40);
        String longPath = "p".repeat(64);
        List<WarpSurveyProjection.Find> finds = new ArrayList<>();
        for (int i = 0; i < WarpSurveyProjection.MAX_FINDS; i++) {
            finds.add(new WarpSurveyProjection.Find(new WarpSurveyProjection.Place(
                    new CelestialKey("n".repeat(64), longPath.substring(0, 62) + String.format("%02d", i)), longName),
                    ChartLevel.RESOLVED, SurveyInstrument.STELLAR_SCANNER, ComponentGrade.STRATEGIC, i, true));
        }
        WarpSurveyProjection.Place far = new WarpSurveyProjection.Place(new CelestialKey("n".repeat(64), longPath),
                longName);
        List<WarpSurveyProjection.Progress> three = List.of(
                new WarpSurveyProjection.Progress(SurveyInstrument.PLANET_SCANNER, ComponentGrade.STRATEGIC, 1, true),
                new WarpSurveyProjection.Progress(SurveyInstrument.DEEP_PLANET_SCANNER, ComponentGrade.STRATEGIC, 2,
                        true),
                new WarpSurveyProjection.Progress(SurveyInstrument.STELLAR_SCANNER, ComponentGrade.STRATEGIC, 3,
                        true));
        WarpSurveyProjection fullest = new WarpSurveyProjection(Optional.of(new WarpSurveyProjection.Toward(
                new CelestialKey("n".repeat(64), longPath), far, far, true, three)), finds,
                WarpSurveyProjection.MAX_OMITTED, Long.MAX_VALUE);
        byte[] bytes = codec.encode(fullest);
        assertTrue(bytes.length <= WarpSurveyCodec.MAX_BYTES, bytes.length + " > " + WarpSurveyCodec.MAX_BYTES);
        assertEquals(fullest, codec.decode(bytes));
        List<WarpSurveyProjection.Find> tooMany = new ArrayList<>(finds);
        tooMany.add(finds.get(0));
        assertThrows(IllegalArgumentException.class, () -> new WarpSurveyProjection(Optional.empty(), tooMany, 0, 50));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[WarpSurveyCodec.MAX_BYTES + 1]));
    }

    @Test
    @DisplayName("it carries charts only: no uncharted place, no instrument that does not chart, no find in the future")
    void chartsOnly() {
        assertThrows(IllegalArgumentException.class, () -> find("sol/mars", "Mars", ChartLevel.UNCHARTED, 1));
        assertThrows(IllegalArgumentException.class, () -> new WarpSurveyProjection.Find(SOL, ChartLevel.CHARTED,
                SurveyInstrument.SEARCH_ARRAY, ComponentGrade.LIGHT, 1, false));
        assertThrows(IllegalArgumentException.class, () -> new WarpSurveyProjection.Progress(
                SurveyInstrument.SPACE_SENSOR, ComponentGrade.LIGHT, 0, true));
        assertThrows(IllegalArgumentException.class, () -> new WarpSurveyProjection(Optional.empty(),
                List.of(find("sol/mars", "Mars", ChartLevel.CHARTED, 9)), 0, 8));
        assertThrows(IllegalArgumentException.class, () -> new WarpSurveyProjection(Optional.empty(),
                List.of(find("sol/mars", "Mars", ChartLevel.CHARTED, 1)), 0, 8), "a current find needs a survey");
        assertThrows(IllegalArgumentException.class, () -> new WarpSurveyProjection.Place(SOL.key(), "Sol\n"));
    }

    @Test
    @DisplayName("a wrong version, a bad code, a short picture or a trailing byte is refused")
    void strict() {
        byte[] bytes = codec.encode(picture());
        byte[] wrongVersion = bytes.clone();
        wrongVersion[0] = (byte) (WarpSurveyCodec.VERSION + 1);
        assertThrows(IllegalArgumentException.class, () -> codec.decode(wrongVersion));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(bytes, bytes.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(Arrays.copyOf(bytes, bytes.length + 1)));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0]));
        byte[] again = codec.encode(codec.decode(bytes));
        assertArrayEquals(bytes, again, "the same picture is the same bytes, so a resend can be skipped");
    }
}
