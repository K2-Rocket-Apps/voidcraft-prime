package dev.voidcraft.contract.seat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The seat channels' strict wire formats (ADR-0130 D4, D5). */
class SeatCodecTest {

    private final SeatCodec codec = new SeatCodec();

    @Test
    void fighterAxesAndIndependentFlagsRoundTripInOneFlagByte() {
        for (int flags = 0; flags < 8; flags++) {
            byte[] wire = new byte[] {1, 8, 127, -127, 64, -32, 1, 0, (byte) flags};
            assertArrayEquals(wire, codec.encode(codec.decodeCommand(wire)));
        }
        // The existing stick is still kind 1 with exactly six signed axes.
        assertArrayEquals(new byte[] {1, 1, 127, -127, 0, 64, -1, 3},
                codec.encode(new SeatCommand.Stick(127, -127, 0, 64, -1, 3)));
    }

    @Test
    void fighterRejectsUnknownFlagBitsInvalidAxesAndWrongLengths() {
        for (int flags = 8; flags <= 255; flags++) {
            byte invalid = (byte) flags;
            assertThrows(IllegalArgumentException.class,
                    () -> codec.decodeCommand(new byte[] {1, 8, 0, 0, 0, 0, 0, 0, invalid}));
        }
        assertThrows(IllegalArgumentException.class,
                () -> codec.decodeCommand(new byte[] {1, 8, -128, 0, 0, 0, 0, 0, 7}));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decodeCommand(new byte[] {1, 8, 0, 0, 0, 0, 0, 0}));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decodeCommand(new byte[] {1, 8, 0, 0, 0, 0, 0, 0, 7, 0}));
    }

    @Test
    @DisplayName("every seat command round-trips, inside the command byte bound")
    void commandsRoundTrip() {
        List<SeatCommand> commands = List.of(
                new SeatCommand.Button(SeatPage.TACTICAL, 37),
                new SeatCommand.Button(SeatPage.TACTICAL, -120),
                new SeatCommand.Button(SeatPage.HELM, 127),
                new SeatCommand.Stick(127, -127, 0, 64, -1, 3),
                SeatCommand.Stick.CENTRED,
                new SeatCommand.Throttle(0),
                new SeatCommand.Throttle(1000),
                new SeatCommand.Designate(Long.MAX_VALUE),
                new SeatCommand.Stand(),
                new SeatCommand.Release(),
                new SeatCommand.Take(),
                new SeatCommand.Claim(SeatPage.HELM, true),
                new SeatCommand.Claim(SeatPage.TACTICAL, false));
        for (SeatCommand command : commands) {
            byte[] bytes = codec.encode(command);
            assertTrue(bytes.length <= SeatCodec.MAX_COMMAND_BYTES, command + " is " + bytes.length + " bytes");
            assertEquals(command, codec.decodeCommand(bytes));
        }
    }

    @Test
    @DisplayName("a malformed command is refused: version, kind, page, range, truncation, trailing bytes")
    void malformedCommandsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {2, 4}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 99}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 0, 9, 1}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 1, -128, 0, 0, 0, 0, 0}),
                "-128 is past full deflection");
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 2, 3, -23}),
                "a lever past 1000 permille");
        assertThrows(IllegalArgumentException.class,
                () -> codec.decodeCommand(new byte[] {1, 3, 0, 0, 0, 0, 0, 0, 0, 0}),
                "a zero token");
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 7, 0, 2}),
                "a claim's flag is 0 or 1");
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 7, 9, 1}),
                "a claim names a console page");
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 1, 0}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[] {1, 4, 0}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeCommand(new byte[11]));
    }

    @Test
    @DisplayName("random bytes never decode into anything but a valid command or a refusal")
    void fuzz() {
        Random random = new Random(42);
        for (int trial = 0; trial < 20_000; trial++) {
            byte[] bytes = new byte[random.nextInt(SeatCodec.MAX_COMMAND_BYTES + 2)];
            random.nextBytes(bytes);
            try {
                SeatCommand command = codec.decodeCommand(bytes);
                assertEquals(command, codec.decodeCommand(codec.encode(command)));
            } catch (IllegalArgumentException refused) {
                // a refusal is the other admissible outcome
            }
        }
    }

    @Test
    @DisplayName("a seat status round-trips at its widest, inside its byte bound")
    void statusRoundTrips() {
        Map<SeatPage, int[]> pages = new EnumMap<>(SeatPage.class);
        for (SeatPage page : SeatPage.values()) {
            int[] words = new int[SeatStatusProjection.MAX_WORDS];
            for (int index = 0; index < words.length; index++) {
                words[index] = index * 7919 - page.ordinal();
            }
            pages.put(page, words);
        }
        SeatStatusProjection status = new SeatStatusProjection(pages, true);
        byte[] bytes = codec.encode(status);
        assertEquals(SeatCodec.MAX_STATUS_BYTES, bytes.length);
        SeatStatusProjection decoded = codec.decodeStatus(bytes);
        assertEquals(status, decoded);
        assertArrayEquals(pages.get(SeatPage.HELM), decoded.words(SeatPage.HELM).orElseThrow());
        assertEquals(new SeatStatusProjection(Map.of(), false), codec.decodeStatus(codec.encode(
                new SeatStatusProjection(Map.of(), false))));
    }

    @Test
    @DisplayName("a malformed status is refused")
    void malformedStatusIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> codec.decodeStatus(new byte[] {1, 2, 0}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeStatus(new byte[] {1, 0, 7}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeStatus(new byte[] {1, 0, 2, 0, 0, 0, 0}),
                "a page sent twice");
        assertThrows(IllegalArgumentException.class, () -> codec.decodeStatus(new byte[] {1, 0, 1, 0, 97}));
        assertThrows(IllegalArgumentException.class, () -> codec.decodeStatus(new byte[] {1, 0, 0, 5}));
    }
}
