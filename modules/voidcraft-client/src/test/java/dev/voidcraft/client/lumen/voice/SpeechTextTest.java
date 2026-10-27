package dev.voidcraft.client.lumen.voice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpeechTextTest {

    @Test
    @DisplayName("emphasis is dropped and every number is spoken: Kokoro skips '60%' and '42' outright")
    void emphasisAndNumbers() {
        assertEquals(List.of("Shields are holding at sixty percent.", "Hull at forty two percent, ETA three fifteen."),
                sentences("**Shields** are holding at *60%*. Hull at 42 percent, ETA 3:15."));
    }

    @Test
    @DisplayName("headings, list items and table rows each become a sentence; rules and table separators vanish")
    void blocks() {
        assertEquals(List.of("Status.", "Reactor: twelve kilowatts, nominal.", "Engines: one thousand two hundred fifty"
                + " kilowatts.", "All good."),
                sentences("# Status\n\n---\n- Reactor: 12 kW, nominal\n* Engines: 1,250 kW\n\nAll good."));
        assertEquals(List.of("System, State.", "Shields, sixty percent.", "Hull, minus twelve."),
                sentences("| System | State |\n|---|:---:|\n| Shields | 60% |\n| Hull | -12 |"));
        assertEquals(List.of("Quote line one continues here.", "First item.", "Second item."),
                sentences("> Quote line one\n> continues here\n\n1. First item\n2) Second item"));
    }

    @Test
    @DisplayName("code blocks, code-like spans, images and URLs are not read out; a link keeps its words")
    void codeAndLinks() {
        assertEquals(List.of("Run this.", "Done.", "See the manual."),
                sentences("Run this:\n```java\npower.set_priority(\"high\");\n```\nDone. See [the manual]"
                        + "(https://example.com/manual) ![diagram](x.png) https://x.org/a?b=1."));
        assertEquals(List.of("Press ENGAGE ALL now."), sentences("Press `ENGAGE ALL` now."));
        assertEquals(List.of("Call now."), sentences("Call `power.set_priority(3)` now."));
        assertEquals(List.of("Visit for details."), sentences("Visit www.example.com/docs for details."));
        assertEquals(List.of("Unclosed."), sentences("Unclosed.\n```\nnever closed\nstill code"));
        assertEquals(List.of("Shields up."), sentences("Shields <b>up</b>."));
    }

    @Test
    @DisplayName("brackets become pauses, quotes and slashes spaces, and an apostrophe stays inside a word")
    void punctuationKokoroCannotPeel() {
        assertEquals(List.of("Doctor Smith says, really, yes, it's fine; yes no?", "Wait, ok!"),
                sentences("Dr. Smith says (really) \"yes\" — it's fine; yes/no? Wait... ok!"));
        assertEquals("The ships engines are hot and we're fine.",
                SpeechText.clean("The ships' engines are ‘hot’ and we’re fine."));
        assertEquals("Port-side self-destruct, armed.", SpeechText.clean("Port-side self-destruct - armed."));
        assertEquals("A and B at C equals D plus E.", SpeechText.clean("A & B @ C = D + E."));
    }

    @Test
    @DisplayName("numbers: thousands, decimals, signs, ordinals, times, ranges, versions, leading zeros and units")
    void numberForms() {
        assertEquals("one thousand two hundred thirty four", said("1,234"));
        assertEquals("three point seven five", said("3.75"));
        assertEquals("minus twelve and plus five", said("-12 and +5"));
        assertEquals("first, second, third, fourth, eleventh, twenty first, one hundredth",
                said("1st, 2nd, 3rd, 4th, 11th, 21st, 100th"));
        assertEquals("fourteen hundred, three oh five, nine thirty", said("14:00, 3:05, 9:30"));
        assertEquals("two to three kilo meters", said("2-3 km"));
        assertEquals("version one point twenty point one", said("version 1.20.1."));
        assertEquals("zero zero seven", said("007"));
        assertEquals("B twelve", said("B12"));
        assertEquals("forty meters per second, zero point three meters per second squared, one second, ten seconds",
                said("40 m/s, 0.3 m/s^2, 1 s, 10 s"));
        assertEquals("five thousand credits and two point five million tonnes",
                said("5k credits and 2.5M tonnes"));
        assertEquals("heading zero four five degrees, twenty degrees celsius",
                said("heading 045°, 20°C"));
        assertEquals("number five and number seven", said("No. 5 and #7"));
        assertEquals("in five minutes", said("in 5 minutes"), "a word after a number is not a unit");
        assertEquals("one two three four five six seven eight nine zero one two three",
                said("1234567890123"), "past twelve digits a number is read digit by digit");
    }

    @Test
    @DisplayName("words() reads every scale without hyphens or 'and'")
    void words() {
        assertEquals("zero", SpeechText.words(0));
        assertEquals("nineteen", SpeechText.words(19));
        assertEquals("twenty one", SpeechText.words(21));
        assertEquals("one hundred", SpeechText.words(100));
        assertEquals("one hundred five", SpeechText.words(105));
        assertEquals("two thousand three hundred forty one", SpeechText.words(2_341));
        assertEquals("one million one", SpeechText.words(1_000_001));
        assertEquals("nine hundred ninety nine billion nine hundred ninety nine million nine hundred ninety nine"
                + " thousand nine hundred ninety nine", SpeechText.words(999_999_999_999L));
        assertThrows(IllegalArgumentException.class, () -> SpeechText.words(-1));
        assertThrows(IllegalArgumentException.class, () -> SpeechText.words(1_000_000_000_000L));
    }

    @Test
    @DisplayName("no digit of any script ever reaches the synthesizer, whatever the reply holds")
    void noDigitSurvives() {
        Random random = new Random(20261024L);
        String alphabet = "0123456789 .,:;-+%#/kKMmsWh°()[]*_`\"'٣²½abcXYZ\n";
        for (int trial = 0; trial < 2_000; trial++) {
            StringBuilder reply = new StringBuilder();
            int length = 1 + random.nextInt(60);
            for (int i = 0; i < length; i++) {
                reply.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            String clean = SpeechText.clean(reply.toString());
            for (int i = 0; i < clean.length(); i++) {
                assertFalse(Character.isDigit(clean.charAt(i)), "'" + reply + "' left a digit: '" + clean + "'");
            }
        }
    }

    @Test
    @DisplayName("sentences split at their ends but not after an initial, St. or an expanded title")
    void splitting() {
        assertEquals(List.of("Hello there.", "How are you?", "Fine!"), sentences("Hello there. How are you? Fine!"));
        assertEquals(List.of("for example the port array, that is the big one, and so on.", "Then versus the drone.",
                "U.S. Navy.", "Captain Kirk."),
                sentences("e.g. the port array, i.e. the big one, etc. Then vs. the drone. U.S. Navy. Capt. Kirk."));
        assertEquals(List.of("J. Smith went to St. Ives."), sentences("J. Smith went to St. Ives."));
    }

    @Test
    @DisplayName("a long first sentence is cut at its first pause, so the first sound comes sooner")
    void shortFirstPiece() {
        List<String> pieces = sentences("This is a deliberately long first sentence that keeps going, with a comma"
                + " here and another clause there, so that the first piece is cut short. Second.");
        assertEquals(List.of("This is a deliberately long first sentence that keeps going",
                "with a comma here and another clause there, so that the first piece is cut short.", "Second."),
                pieces);
    }

    @Test
    @DisplayName("no piece is longer than the limit, and nothing is lost between pieces")
    void longSentences() {
        String clause = "the forward shield emitter reports nominal output across every band";
        StringBuilder reply = new StringBuilder("Report: ");
        for (int i = 0; i < 12; i++) {
            reply.append(clause).append(i % 3 == 2 ? "; " : " and ");
        }
        reply.append("end.");
        List<String> pieces = sentences(reply.toString());
        assertTrue(pieces.size() > 3, pieces.toString());
        StringBuilder joined = new StringBuilder();
        for (String piece : pieces) {
            assertTrue(piece.length() <= SpeechText.MAX_SENTENCE_CHARS, piece.length() + ": " + piece);
            joined.append(piece).append(' ');
        }
        assertEquals(SpeechText.clean(reply.toString()).replace(";", "").replace(":", ""),
                joined.toString().strip().replace(";", "").replace(":", ""));
        String unbroken = "x".repeat(SpeechText.MAX_SENTENCE_CHARS * 2 + 7);
        List<String> hard = sentences(unbroken);
        assertEquals(unbroken + ".", String.join("", hard), "a cut with no space to cut at loses no character");
    }

    @Test
    @DisplayName("a reply past the cap is spoken up to it and then says the rest is on screen")
    void cap() {
        String reply = "All decks report ready and every system is nominal. ".repeat(60);
        SpeechText.Prepared prepared = SpeechText.prepare(reply);
        assertTrue(prepared.truncated());
        List<String> sentences = prepared.sentences();
        assertEquals(SpeechText.TRUNCATED_NOTICE, sentences.get(sentences.size() - 1));
        int spoken = 0;
        for (String sentence : sentences.subList(0, sentences.size() - 1)) {
            spoken += sentence.length() + 1;
        }
        assertTrue(spoken <= SpeechText.MAX_TOTAL_CHARS + 1, "spoke " + spoken + " characters");
        SpeechText.Prepared huge = SpeechText.prepare("word ".repeat(SpeechText.MAX_INPUT_CHARS));
        assertTrue(huge.truncated(), "a reply longer than is read at all is truncated too");
        assertFalse(SpeechText.prepare("Short.").truncated());
    }

    @Test
    @DisplayName("nothing speakable gives nothing to say")
    void empty() {
        assertTrue(SpeechText.prepare(null).isEmpty());
        assertTrue(SpeechText.prepare("").isEmpty());
        assertTrue(SpeechText.prepare("   \n\n ").isEmpty());
        assertTrue(SpeechText.prepare("```\ncode only\n```").isEmpty());
        assertTrue(SpeechText.prepare("https://example.com").isEmpty());
        assertTrue(SpeechText.prepare("... --- !!!").isEmpty());
    }

    @Test
    @DisplayName("a reply that starts like a command-line option is spoken as words")
    void optionLikeText() {
        assertEquals(List.of("help me now."), sentences("--help me now"));
    }

    /** What is said for a one-line reply, without the full stop that ends every block. */
    private static String said(String reply) {
        String clean = SpeechText.clean(reply);
        return clean.endsWith(".") ? clean.substring(0, clean.length() - 1) : clean;
    }

    private static List<String> sentences(String reply) {
        return SpeechText.prepare(reply).sentences();
    }
}
