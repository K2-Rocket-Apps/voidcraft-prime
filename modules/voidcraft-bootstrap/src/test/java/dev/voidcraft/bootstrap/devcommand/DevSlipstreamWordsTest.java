package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.model.station.CommandPayload;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187: {@code /voidcraftdev warp <ship> slipstream <handle> <behind|above|below>} and {@code ... slipstream
 * cancel} are read into the Helm's own SLIPSTREAM order, the same payload a seated crew's key sends.
 */
class DevSlipstreamWordsTest {

    private static String[] words(String line) {
        return line.split(" ");
    }

    @Test
    void aHandleAndASideAreTheChase() {
        assertEquals(new CommandPayload.SlipstreamPayload(4, CommandPayload.SlipstreamPayload.BEHIND),
                DevCommandGatewayImpl.slipstreamOf(words("12 slipstream 4 behind")));
        assertEquals(new CommandPayload.SlipstreamPayload(7, CommandPayload.SlipstreamPayload.ABOVE),
                DevCommandGatewayImpl.slipstreamOf(words("12 slipstream 7 ABOVE")));
        assertEquals(new CommandPayload.SlipstreamPayload(1, CommandPayload.SlipstreamPayload.BELOW),
                DevCommandGatewayImpl.slipstreamOf(words("12 slipstream 1 below")));
    }

    @Test
    void noSideIsBehind() {
        assertEquals(new CommandPayload.SlipstreamPayload(4, CommandPayload.SlipstreamPayload.BEHIND),
                DevCommandGatewayImpl.slipstreamOf(words("12 slipstream 4")));
    }

    @Test
    void cancelCallsItOff() {
        assertEquals(new CommandPayload.SlipstreamCancelPayload(),
                DevCommandGatewayImpl.slipstreamOf(words("12 slipstream cancel")));
    }

    @Test
    void anythingElseIsAnsweredWithTheForm() {
        for (String bad : new String[] {"12 slipstream", "12 slipstream 0 behind", "12 slipstream x behind",
                "12 slipstream 3 aft"}) {
            DevCommandGatewayException refused = assertThrows(DevCommandGatewayException.class,
                    () -> DevCommandGatewayImpl.slipstreamOf(words(bad)), bad);
            assertEquals(true, refused.getMessage().contains("slipstream <handle> <behind|above|below>"), bad);
        }
    }

    @Test
    void theSideIsSaidAsItIsTyped() {
        assertEquals("behind", DevStationCommands.sideWord(0));
        assertEquals("above", DevStationCommands.sideWord(1));
        assertEquals("below", DevStationCommands.sideWord(2));
    }
}
