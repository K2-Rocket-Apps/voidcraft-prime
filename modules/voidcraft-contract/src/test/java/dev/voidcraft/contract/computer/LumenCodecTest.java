package dev.voidcraft.contract.computer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.computer.LumenToolKind;
import dev.voidcraft.model.computer.LumenToolStatus;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

class LumenCodecTest {

    private static final ComputerView VIEW = new ComputerView(true, ComputerAvailability.OPERATIONAL, 2, 2, 1, 875,
            4_611_686_018_427_387_903L, "USS Endeavour é");

    @Test
    void everyRequestRoundTrips() {
        for (LumenRequest request : List.of(new LumenRequest.Subscribe(true), new LumenRequest.Subscribe(false),
                new LumenRequest.Catalog(7), new LumenRequest.Call(9, "helm_autopilot",
                        "{\"mode\":\"follow\",\"standoff_m\":80}", 4_611_686_018_427_387_903L),
                new LumenRequest.Call(10, "sensor_contacts", "{}", 0L), new LumenRequest.Cancel(9))) {
            assertEquals(request, LumenCodec.decodeRequest(LumenCodec.encode(request)));
        }
    }

    @Test
    void everyReplyRoundTrips() {
        List<LumenToolEntry> tools = List.of(
                new LumenToolEntry("ship_overview", "Reads the ship's condition.", LumenToolKind.READ, true, "",
                        "{\"type\":\"object\"}"),
                new LumenToolEntry("helm_autopilot", "Orders the autopilot. é", LumenToolKind.ACTION, false,
                        "needs FLIGHT or NAVIGATION: held at the Helm", "{\"type\":\"object\"}"));
        for (LumenReply reply : List.of(new LumenReply.Status(VIEW), new LumenReply.Status(ComputerView.NOT_ABOARD),
                // ADR-0142: a match holds the player, aboard a match ship or off one.
                new LumenReply.Status(new ComputerView(true, ComputerAvailability.MATCH, 0, 0, 0, 0, 7L, "Endeavour")),
                new LumenReply.Status(new ComputerView(false, ComputerAvailability.MATCH, 0, 0, 0, 0, 0L, "")),
                new LumenReply.Catalog(3, VIEW, "voidcraft:computer", tools, List.of(
                        new LumenConsole("helm", "COMPUTER", ""), new LumenConsole("tactical", "CREWED", "Ana"))),
                new LumenReply.Result(4, "helm_autopilot", LumenToolStatus.REFUSED,
                        "{\"reason\":\"NO_CONTROL_LEASE\"}"),
                new LumenReply.Result(5, "autopilot_order", LumenToolStatus.WRONG_COMPUTER, "{}"),
                new LumenReply.Announcement("Captain_Ana", "Prepare to depart."))) {
            assertEquals(reply, LumenCodec.decodeReply(LumenCodec.encode(reply)));
        }
    }

    @Test
    void refusesWrongVersionUnknownKindTrailingBytesAndTruncation() {
        byte[] good = LumenCodec.encode(new LumenRequest.Catalog(1));
        byte[] version = good.clone();
        version[0] = (byte) (LumenCodec.VERSION - 1);
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeRequest(version));
        byte[] kind = good.clone();
        kind[1] = 99;
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeRequest(kind));
        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeRequest(trailing));
        byte[] truncated = Arrays.copyOf(good, good.length - 1);
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeRequest(truncated));
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeRequest(new byte[0]));
    }

    @Test
    void refusesARequestIdThatIsNotPositive() {
        byte[] bytes = LumenCodec.encode(new LumenRequest.Catalog(1));
        bytes[2] = (byte) 0x80;
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeRequest(bytes));
    }

    @Test
    void refusesOversizedArgumentsAndBadUtf8() {
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.encode(
                new LumenRequest.Call(1, "x_tool", "x".repeat(LumenRequest.MAX_ARGUMENT_BYTES + 1), 0L)));
        byte[] call = LumenCodec.encode(new LumenRequest.Call(1, "ab", "{}", 0L));
        byte[] bad = call.clone();
        bad[bad.length - 9] = (byte) 0xC3;
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeRequest(bad));
        assertThrows(IllegalArgumentException.class,
                () -> LumenCodec.decodeRequest(new byte[LumenCodec.MAX_REQUEST_BYTES + 1]));
    }

    @Test
    void refusesAnOutOfRangeOrdinalOrBoolean() {
        byte[] status = LumenCodec.encode(new LumenReply.Status(VIEW));
        byte[] availability = status.clone();
        availability[3] = (byte) ComputerAvailability.values().length;
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeReply(availability));
        byte[] aboard = status.clone();
        aboard[2] = 2;
        assertThrows(IllegalArgumentException.class, () -> LumenCodec.decodeReply(aboard));
    }

    @Test
    void refusesAViewThatContradictsItself() {
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerView(false, ComputerAvailability.OPERATIONAL, 0, 0, 0, 0, 0L, ""));
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerView(true, ComputerAvailability.OPERATIONAL, 1, 2, 0, 0, 1L, ""));
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerView(true, ComputerAvailability.OPERATIONAL, 1, 1, 1, 0, 0L, ""),
                "a player aboard is told which computer");
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerView(false, ComputerAvailability.NO_CORE, 0, 0, 0, 0, 7L, ""),
                "a player aboard nothing is told no computer");
        assertThrows(IllegalArgumentException.class,
                () -> new ComputerView(false, ComputerAvailability.NO_CORE, 0, 0, 0, 0, 0L, "Endeavour"));
        assertThrows(IllegalArgumentException.class, () -> new LumenRequest.Call(1, "ab", "{}", -1L));
    }

    @Test
    void aLongShipNameIsCutAtACharacterBoundaryToTheWireBound() {
        String name = ComputerView.nameOf("é".repeat(ComputerView.MAX_SHIP_NAME_BYTES));
        assertEquals(ComputerView.MAX_SHIP_NAME_BYTES / 2, name.length());
        ComputerView view = new ComputerView(true, ComputerAvailability.OPERATIONAL, 1, 1, 1, 1000, 3L, name);
        assertEquals(view, ((LumenReply.Status) LumenCodec.decodeReply(LumenCodec.encode(new LumenReply.Status(view))))
                .view());
    }

    @Test
    void randomMutationsAreRefusedByNameOrDecodeToAValidMessage() {
        Random random = new Random(136);
        List<byte[]> seeds = List.of(
                LumenCodec.encode(new LumenRequest.Call(5, "helm_set_throttle", "{\"percent\":40}", 12L)),
                LumenCodec.encode(new LumenReply.Catalog(2, VIEW, "voidcraft:helm", List.of(new LumenToolEntry(
                        "a_tool", "d", LumenToolKind.READ, true, "", "{}")),
                        List.of(new LumenConsole("helm", "FREE", "")))),
                LumenCodec.encode(new LumenReply.Announcement("A", "B")));
        for (int run = 0; run < 20_000; run++) {
            byte[] seed = seeds.get(run % seeds.size());
            byte[] bytes = Arrays.copyOf(seed, Math.max(1, seed.length + random.nextInt(5) - 2));
            for (int flips = random.nextInt(4); flips >= 0; flips--) {
                bytes[random.nextInt(bytes.length)] = (byte) random.nextInt(256);
            }
            try {
                if (run % seeds.size() == 0) {
                    LumenRequest decoded = LumenCodec.decodeRequest(bytes);
                    assertEquals(decoded, LumenCodec.decodeRequest(LumenCodec.encode(decoded)));
                } else {
                    LumenReply decoded = LumenCodec.decodeReply(bytes);
                    assertArrayEquals(LumenCodec.encode(decoded), LumenCodec.encode(
                            LumenCodec.decodeReply(LumenCodec.encode(decoded))));
                }
            } catch (IllegalArgumentException refused) {
                // refused by name: the only other permitted outcome
            }
        }
    }

    @Test
    void displayTextIsCleanedAndBounded() {
        assertEquals("Hello world", LumenText.display("  Hello§c\n\t world​ ", 64));
        assertEquals("ab", LumenText.display("ab\ud800cd", 2));
        assertEquals("é", LumenText.display("éé", 3));
    }
}
