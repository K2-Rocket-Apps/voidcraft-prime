package dev.voidcraft.client.lumen.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a model's reply into the sentences Lumen speaks (ADR-0136 D11). The reply itself stays the record on screen;
 * this only decides what is worth saying aloud and in what pieces.
 *
 * <p>Three things shape it, all measured against sherpa-onnx 2.0.0's Kokoro on 2026-10-24:
 *
 * <ul>
 *   <li><b>Kokoro speaks only words its lexicon holds.</b> espeak-ng is gone from 2.0.0, so a token the lexicon lacks
 *       is skipped with an "OOV word skipped" warning: {@code "Shields at 60%"} is spoken "Shields at". Every digit is
 *       therefore spelled out here ({@code 60%} is "sixty percent", {@code 14:00} "fourteen hundred", {@code 3.5}
 *       "three point five"), as are the units the ship's own readouts use ({@code 12 kW}, {@code 40 m/s}), and no
 *       digit is ever left in the output.</li>
 *   <li><b>Its tokenizer only peels {@code . , ; : ! ?} off a word.</b> A word in brackets or quotes, or two joined by
 *       a slash, is one unknown token and is dropped whole ({@code "(really)"}, {@code "yes/no"}), so brackets become
 *       pauses, quotes and slashes become spaces, and a hyphen survives only inside a word.</li>
 *   <li><b>Each sentence is its own process</b>, about three seconds from start to clip for a short one (3.0 to
 *       3.1 s measured on four cores, most of it model load), so the reply is split into sentences and the first is
 *       kept short: it is heard while the second is synthesized.</li>
 * </ul>
 *
 * <p>Markdown is reduced to its words: code blocks, images, bare URLs and code-like inline spans are dropped, a link
 * keeps its text, and headings, list items and table rows each become a sentence. The total spoken is capped at
 * {@value #MAX_TOTAL_CHARS} characters, past which {@value #TRUNCATED_NOTICE} is said instead.
 *
 * <p>Everything here is a pure function of the text, and every pattern is bounded, so a hostile reply cannot make it
 * slow.
 */
public final class SpeechText {

    /** How much of a reply is read at all; the rest cannot be spoken within {@link #MAX_TOTAL_CHARS} anyway. */
    public static final int MAX_INPUT_CHARS = 16_384;

    /** The most characters spoken for one reply: about a minute at Kokoro's pace of 16 to 19 characters a second. */
    public static final int MAX_TOTAL_CHARS = 1_200;

    /** The longest one synthesized piece; a longer sentence is broken at a pause. */
    public static final int MAX_SENTENCE_CHARS = 240;

    /** The longest first piece, broken at its first pause so the first sound comes soon. */
    public static final int FIRST_SENTENCE_CHARS = 100;

    /** What is said in place of everything past the cap. */
    public static final String TRUNCATED_NOTICE = "The rest is on screen.";

    /**
     * What to speak.
     *
     * @param sentences the pieces, in order, each synthesized and played on its own
     * @param truncated whether the reply was longer than is spoken
     */
    public record Prepared(List<String> sentences, boolean truncated) {

        public Prepared {
            sentences = List.copyOf(sentences);
        }

        /** @return whether there is nothing to say */
        public boolean isEmpty() {
            return sentences.isEmpty();
        }
    }

    private static final Pattern FENCE = Pattern.compile("(?s)(```|~~~).*?(?:\\1|\\z)");
    private static final Pattern AUTOLINK = Pattern.compile("<(?:https?|ftp|mailto):[^>\\s]{0,2000}>");
    private static final Pattern HTML_TAG = Pattern.compile("</?[A-Za-z][A-Za-z0-9-]{0,20}(?:\\s[^<>]{0,200})?/?>");
    private static final Pattern IMAGE = Pattern.compile("!\\[[^\\]\\n]{0,300}\\]\\([^)\\n]{0,2000}\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]\\n]{1,300})\\]\\([^)\\n]{0,2000}\\)");
    private static final Pattern REFERENCE_LINK = Pattern.compile("\\[([^\\]\\n]{1,300})\\]\\[[^\\]\\n]{0,100}\\]");
    private static final Pattern REFERENCE_DEFINITION = Pattern.compile("(?m)^\\s{0,3}\\[[^\\]\\n]{1,100}\\]:.*$");
    private static final Pattern URL = Pattern.compile(
            "(?i)\\b(?:(?:https?|ftp)://|www\\.)[^\\s<>()\\[\\]\"]{0,2000}[^\\s<>()\\[\\]\".,;:!?'\"]");
    private static final Pattern INLINE_CODE = Pattern.compile("(`+)([^`\\n]{1,500}?)\\1");
    private static final Pattern WORDY_CODE = Pattern.compile("[\\p{L}\\p{N} '\\-]{1,60}");

    private static final Pattern HORIZONTAL_RULE = Pattern.compile("(?:[-*_]\\s*){3,}");
    private static final Pattern TABLE_RULE = Pattern.compile("\\|?\\s*:?-+:?\\s*(?:\\|\\s*:?-+:?\\s*)+\\|?");
    private static final Pattern HEADING = Pattern.compile("#{1,6}\\s+(.*?)\\s*#*");
    private static final Pattern LIST_ITEM = Pattern.compile("(?:[-*+\u2022]|\\d{1,3}[.)])\\s+(.+)");

    private static final Pattern STRIKE = Pattern.compile("~~(?=\\S)(.{1,300}?)(?<=\\S)~~");
    private static final Pattern BOLD = Pattern.compile("(\\*\\*|__)(?=\\S)(.{1,300}?)(?<=\\S)\\1");
    private static final Pattern ITALIC_STAR = Pattern.compile("(?<![\\p{L}\\p{N}*])\\*(?=\\S)(.{1,300}?)(?<=\\S)\\*"
            + "(?![\\p{L}\\p{N}*])");
    private static final Pattern ITALIC_UNDERSCORE = Pattern.compile("(?<![\\p{L}\\p{N}_])_(?=\\S)(.{1,300}?)(?<=\\S)_"
            + "(?![\\p{L}\\p{N}_])");

    private static final Pattern FOR_EXAMPLE = Pattern.compile("(?i)\\be\\.\\s?g\\.");
    private static final Pattern THAT_IS = Pattern.compile("(?i)\\bi\\.\\s?e\\.");
    private static final Pattern ET_CETERA = Pattern.compile("(?i)\\betc\\.");
    private static final Pattern VERSUS = Pattern.compile("(?i)\\bvs\\.?(?=\\s)");
    private static final Pattern NUMBER_SIGN = Pattern.compile("(?:\\bNo\\.|#)\\s?(?=\\d)");
    private static final Map<Pattern, String> TITLES = Map.of(
            Pattern.compile("\\bDr\\.(?=\\s)"), "Doctor",
            Pattern.compile("\\bMr\\.(?=\\s)"), "Mister",
            Pattern.compile("\\bMrs\\.(?=\\s)"), "Missus",
            Pattern.compile("\\bCapt\\.(?=\\s)"), "Captain",
            Pattern.compile("\\bCmdr\\.(?=\\s)"), "Commander",
            Pattern.compile("\\bLt\\.(?=\\s)"), "Lieutenant");

    /**
     * Units a number may carry, longest first so {@code m/s} is not read as {@code m}. Each has its singular and
     * plural; both lexicons together hold every word used (checked against the files on 2026-10-24). The keys are
     * case-sensitive because {@code M} and {@code m} differ.
     */
    private static final String[][] UNITS = {
        {"m/s\u00b2", "meter per second squared", "meters per second squared"},
        {"m/s^2", "meter per second squared", "meters per second squared"},
        {"m/s", "meter per second", "meters per second"},
        {"km/s", "kilo meter per second", "kilo meters per second"},
        {"kHz", "kilohertz", "kilohertz"},
        {"MHz", "megahertz", "megahertz"},
        {"Hz", "hertz", "hertz"},
        {"kW", "kilowatt", "kilowatts"},
        {"MW", "megawatt", "megawatts"},
        {"GW", "gigawatt", "gigawatts"},
        {"W", "watt", "watts"},
        {"kJ", "kilo joule", "kilo joules"},
        {"MJ", "mega joule", "mega joules"},
        {"J", "joule", "joules"},
        {"kPa", "kilo pascal", "kilo pascal"},
        {"Pa", "pascal", "pascal"},
        {"mol", "mole", "moles"},
        {"kg", "kilogram", "kilograms"},
        {"km", "kilo meter", "kilo meters"},
        {"min", "minute", "minutes"},
        {"m", "meter", "meters"},
        {"s", "second", "seconds"},
        {"h", "hour", "hours"},
        {"\u00b0C", "degree celsius", "degrees celsius"},
        {"\u00b0", "degree", "degrees"},
    };
    private static final Pattern UNIT;

    static {
        StringBuilder alternatives = new StringBuilder();
        for (String[] unit : UNITS) {
            if (alternatives.length() > 0) {
                alternatives.append('|');
            }
            alternatives.append(Pattern.quote(unit[0]));
        }
        UNIT = Pattern.compile("(?<![\\p{L}\\p{N}_.])([-\u2212+]?\\d[\\d,]*(?:\\.\\d+)?)\\s?(" + alternatives
                + ")(?![\\p{L}\\p{N}/^\u00b2])");
    }

    private static final Pattern MULTIPLIER = Pattern.compile("(?<![\\p{L}\\p{N}_.])(\\d+(?:\\.\\d+)?)([kKM])(?![\\p{L}"
            + "\\p{N}])");
    private static final Pattern TIME = Pattern.compile("(?<![\\p{N}:.,])(\\d{1,2}):(\\d{2})(?![\\p{N}:])");
    private static final Pattern RANGE = Pattern.compile(
            "(?<![\\p{N}.,\\-\u2013])(\\d+(?:\\.\\d+)?)\\s?[-\u2013]\\s?(\\d+(?:\\.\\d+)?)(?![\\p{N}]|[-\u2013]\\d)");
    private static final Pattern VERSION = Pattern.compile("(?<![\\p{N}.])(\\d{1,6}(?:\\.\\d{1,6}){2,8})"
            + "(?![\\p{N}]|\\.\\d)");
    private static final Pattern LETTER_DIGIT = Pattern.compile("(?<=\\p{L})(?=\\p{N})|(?<=\\p{N})(?=\\p{L})"
            + "(?!(?:st|nd|rd|th)(?![\\p{L}]))");
    private static final Pattern NUMBER = Pattern.compile("(?<![\\p{L}\\p{N}_.,])((?:(?<=^|[\\s(\\[{,;:])[-\u2212])"
            + "|\\+)?(\\d{1,3}(?:,\\d{3})+|\\d+)(\\.\\d+)?(?:(st|nd|rd|th)(?![\\p{L}])|(%))?");
    private static final Pattern DIGIT = Pattern.compile("\\p{N}");

    private static final Pattern BRACKET = Pattern.compile("[()\\[\\]{}]");
    private static final Pattern DASH = Pattern.compile("\\s[-\u2010-\u2015]\\s|[\u2013\u2014\u2015]|--+");
    private static final Pattern ELLIPSIS = Pattern.compile("\u2026|\\.{2,}");
    private static final Pattern DOUBLE_QUOTE = Pattern.compile("[\"\u201c\u201d\u201e\u00ab\u00bb\u2039\u203a]");
    private static final Pattern SINGLE_QUOTE = Pattern.compile("[\u2018\u2019\u201b`\u00b4]");
    private static final Pattern LOOSE_APOSTROPHE = Pattern.compile("(?<!\\p{L})'|'(?!\\p{L})");
    private static final Pattern LOOSE_HYPHEN = Pattern.compile("(?<![\\p{L}\\p{N}])-|-(?![\\p{L}\\p{N}])");
    private static final Pattern UNSPEAKABLE = Pattern.compile("[^\\p{L}\\p{M}\\s.,!?;:'\\-]");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final Pattern SPACE_BEFORE_MARK = Pattern.compile(" ([,.!?;:])");
    private static final Pattern REPEATED_STOP = Pattern.compile("([.!?])\\.+");
    private static final Pattern REPEATED_PAUSE = Pattern.compile("([,;:])(?:\\s*[,;:])+");
    private static final Pattern PAUSE_BEFORE_STOP = Pattern.compile("[,;:]\\s*([.!?])");
    private static final Pattern PAUSE_AFTER_STOP = Pattern.compile("([.!?])(?:\\s*[,;:])+");
    private static final Pattern LEADING_MARKS = Pattern.compile("^[\\s,.;:!?]+");
    private static final Pattern SENTENCE_END = Pattern.compile("[.!?]+\\s+");
    private static final Pattern NO_SPLIT_WORD = Pattern.compile("(?:\\p{L}|St|Mt|Ft)");

    private static final String[] ONES = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
        "nine", "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen",
        "nineteen"};
    private static final String[] TENS = {"", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty",
        "ninety"};
    private static final Map<String, String> IRREGULAR_ORDINALS = Map.of("one", "first", "two", "second", "three",
            "third", "five", "fifth", "eight", "eighth", "nine", "ninth", "twelve", "twelfth");
    private static final long LARGEST_IN_WORDS = 999_999_999_999L;

    private SpeechText() {
    }

    /**
     * Prepares a reply for speech: {@link #clean}, then {@link #sentences}, then the cap.
     *
     * @param reply the model's reply, markdown and all; null speaks nothing
     * @return what to say
     */
    public static Prepared prepare(String reply) {
        if (reply == null) {
            return new Prepared(List.of(), false);
        }
        boolean truncated = reply.length() > MAX_INPUT_CHARS;
        List<String> all = sentences(clean(truncated ? reply.substring(0, MAX_INPUT_CHARS) : reply));
        List<String> kept = new ArrayList<>();
        int total = 0;
        for (String sentence : all) {
            if (total + sentence.length() > MAX_TOTAL_CHARS) {
                truncated = true;
                break;
            }
            kept.add(sentence);
            total += sentence.length() + 1;
        }
        if (truncated && !kept.isEmpty()) {
            kept.add(TRUNCATED_NOTICE);
        }
        return new Prepared(kept, truncated);
    }

    /**
     * Reduces a reply to plain words Kokoro can say: markdown, code and URLs removed, numbers and units spelled out,
     * the punctuation its tokenizer cannot peel off a word turned into pauses or spaces, and whitespace collapsed.
     *
     * @param reply the reply
     * @return one line of speakable text, possibly empty
     */
    public static String clean(String reply) {
        String text = reply.replace("\r\n", "\n").replace('\r', '\n');
        text = FENCE.matcher(text).replaceAll("\n\n");
        text = AUTOLINK.matcher(text).replaceAll(" ");
        text = IMAGE.matcher(text).replaceAll(" ");
        text = LINK.matcher(text).replaceAll("$1");
        text = REFERENCE_LINK.matcher(text).replaceAll("$1");
        text = REFERENCE_DEFINITION.matcher(text).replaceAll("");
        text = URL.matcher(text).replaceAll(" ");
        text = HTML_TAG.matcher(text).replaceAll(" ");
        text = INLINE_CODE.matcher(text).replaceAll(match -> {
            String code = match.group(2).strip();
            return WORDY_CODE.matcher(code).matches() ? Matcher.quoteReplacement(code) : " ";
        });
        text = blocks(text);
        text = STRIKE.matcher(text).replaceAll(" ");
        text = BOLD.matcher(text).replaceAll("$2");
        text = ITALIC_STAR.matcher(text).replaceAll("$1");
        text = ITALIC_UNDERSCORE.matcher(text).replaceAll("$1");
        text = abbreviations(text);
        text = spellNumbers(text);
        return punctuation(text);
    }

    /**
     * Splits clean text into the pieces synthesized one at a time: at each sentence end (not after an initial or
     * {@code St.}), then any piece longer than {@value #MAX_SENTENCE_CHARS} at its last pause before that, then a
     * first piece longer than {@value #FIRST_SENTENCE_CHARS} at its first pause.
     *
     * @param clean text from {@link #clean}
     * @return the pieces, each with at least one letter
     */
    public static List<String> sentences(String clean) {
        List<String> sentences = new ArrayList<>();
        Matcher end = SENTENCE_END.matcher(clean);
        int start = 0;
        while (end.find()) {
            if (abbreviationBefore(clean, end.start())) {
                continue;
            }
            addPieces(sentences, clean.substring(start, end.end()));
            start = end.end();
        }
        addPieces(sentences, clean.substring(start));
        if (!sentences.isEmpty() && sentences.get(0).length() > FIRST_SENTENCE_CHARS) {
            String first = sentences.get(0);
            int cut = firstPause(first);
            if (cut > 0) {
                sentences.set(0, trimPauses(first.substring(0, cut)));
                sentences.add(1, first.substring(cut).strip());
            }
        }
        return sentences;
    }

    /**
     * Spells out every number in a text, with the unit after it when it has one, and replaces any digit still left
     * with its name, so that no digit reaches Kokoro.
     *
     * @param text the text
     * @return the text with words for numbers
     */
    public static String spellNumbers(String text) {
        String out = UNIT.matcher(text).replaceAll(match -> {
            String number = match.group(1);
            String unit = match.group(2);
            for (String[] known : UNITS) {
                if (known[0].equals(unit)) {
                    boolean one = number.equals("1") || number.equals("+1") || number.equals("-1");
                    return Matcher.quoteReplacement(number + " " + (one ? known[1] : known[2]) + " ");
                }
            }
            return Matcher.quoteReplacement(match.group());
        });
        out = MULTIPLIER.matcher(out).replaceAll(match -> Matcher.quoteReplacement(
                match.group(1) + (match.group(2).equals("M") ? " million" : " thousand")));
        out = TIME.matcher(out).replaceAll(match -> {
            int hour = Integer.parseInt(match.group(1));
            int minute = Integer.parseInt(match.group(2));
            if (hour > 24 || minute > 59) {
                return Matcher.quoteReplacement(match.group(1) + " " + match.group(2));
            }
            String minutes = minute == 0 ? "hundred" : (minute < 10 ? "oh " : "") + words(minute);
            return Matcher.quoteReplacement(" " + words(hour) + " " + minutes + " ");
        });
        out = RANGE.matcher(out).replaceAll("$1 to $2");
        out = VERSION.matcher(out).replaceAll(match -> {
            StringBuilder spoken = new StringBuilder(" ");
            for (String part : match.group(1).split("\\.")) {
                spoken.append(spoken.length() > 1 ? " point " : "").append(words(Long.parseLong(part)));
            }
            return Matcher.quoteReplacement(spoken.append(' ').toString());
        });
        out = LETTER_DIGIT.matcher(out).replaceAll(" ");
        out = NUMBER.matcher(out).replaceAll(match -> Matcher.quoteReplacement(" " + number(match) + " "));
        return DIGIT.matcher(out).replaceAll(match -> {
            int value = Character.digit(match.group().codePointAt(0), 10);
            return value < 0 ? " " : " " + ONES[value] + " ";
        });
    }

    /**
     * The words for a whole number, as Kokoro reads them best: spaces rather than hyphens, no "and".
     *
     * @param value 0 to 999,999,999,999
     * @return such as "two thousand three hundred forty one"
     */
    public static String words(long value) {
        if (value < 0 || value > LARGEST_IN_WORDS) {
            throw new IllegalArgumentException(value + " is outside 0 to " + LARGEST_IN_WORDS);
        }
        if (value == 0) {
            return ONES[0];
        }
        StringBuilder out = new StringBuilder();
        long[] scales = {1_000_000_000L, 1_000_000L, 1_000L, 1L};
        String[] names = {"billion", "million", "thousand", ""};
        long rest = value;
        for (int i = 0; i < scales.length; i++) {
            int group = (int) (rest / scales[i]);
            rest %= scales[i];
            if (group == 0) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(belowThousand(group));
            if (!names[i].isEmpty()) {
                out.append(' ').append(names[i]);
            }
        }
        return out.toString();
    }

    private static String belowThousand(int value) {
        StringBuilder out = new StringBuilder();
        if (value >= 100) {
            out.append(ONES[value / 100]).append(" hundred");
            value %= 100;
            if (value == 0) {
                return out.toString();
            }
            out.append(' ');
        }
        if (value < 20) {
            return out.append(ONES[value]).toString();
        }
        out.append(TENS[value / 10]);
        if (value % 10 != 0) {
            out.append(' ').append(ONES[value % 10]);
        }
        return out.toString();
    }

    private static String number(MatchResult match) {
        String sign = match.group(1) == null ? "" : match.group(1);
        String whole = match.group(2).replace(",", "");
        String fraction = match.group(3);
        String ordinal = match.group(4);
        StringBuilder out = new StringBuilder();
        if (sign.equals("+")) {
            out.append("plus ");
        } else if (!sign.isEmpty()) {
            out.append("minus ");
        }
        String spoken = whole.length() > 12 || (whole.length() > 1 && whole.charAt(0) == '0')
                ? digitByDigit(whole) : words(Long.parseLong(whole));
        if (ordinal != null && fraction == null) {
            spoken = ordinal(spoken);
        }
        out.append(spoken);
        if (fraction != null) {
            out.append(" point ").append(digitByDigit(fraction.substring(1)));
        }
        if (match.group(5) != null) {
            out.append(" percent");
        }
        return out.toString();
    }

    private static String digitByDigit(String digits) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < digits.length(); i++) {
            if (i > 0) {
                out.append(' ');
            }
            out.append(ONES[digits.charAt(i) - '0']);
        }
        return out.toString();
    }

    private static String ordinal(String cardinal) {
        int space = cardinal.lastIndexOf(' ');
        String head = cardinal.substring(0, space + 1);
        String last = cardinal.substring(space + 1);
        String irregular = IRREGULAR_ORDINALS.get(last);
        if (irregular != null) {
            return head + irregular;
        }
        return head + (last.endsWith("y") ? last.substring(0, last.length() - 1) + "ieth" : last + "th");
    }

    /** Headings, list items, quotes, rules and tables, line by line; each block ends as a sentence. */
    private static String blocks(String text) {
        String[] lines = text.split("\n", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String line = unquote(lines[i].strip());
            if (line.isEmpty() || HORIZONTAL_RULE.matcher(line).matches() || TABLE_RULE.matcher(line).matches()) {
                continue;
            }
            boolean block = true;
            Matcher heading = HEADING.matcher(line);
            Matcher item = LIST_ITEM.matcher(line);
            if (heading.matches()) {
                line = heading.group(1);
            } else if (item.matches()) {
                line = item.group(1);
            } else if (line.startsWith("|")) {
                line = tableRow(line);
            } else {
                block = i + 1 >= lines.length || startsBlock(unquote(lines[i + 1].strip()));
            }
            out.append(block ? terminate(line) : line).append(' ');
        }
        return out.toString();
    }

    private static String unquote(String line) {
        String out = line;
        while (out.startsWith(">")) {
            out = out.substring(1).strip();
        }
        return out;
    }

    private static boolean startsBlock(String next) {
        return next.isEmpty() || next.startsWith("|") || HEADING.matcher(next).matches()
                || LIST_ITEM.matcher(next).matches() || HORIZONTAL_RULE.matcher(next).matches();
    }

    private static String tableRow(String line) {
        StringBuilder out = new StringBuilder();
        for (String cell : line.split("\\|")) {
            String text = cell.strip();
            if (!text.isEmpty()) {
                if (out.length() > 0) {
                    out.append(", ");
                }
                out.append(text);
            }
        }
        return out.toString();
    }

    /** Ends a block as a sentence: a trailing pause becomes a full stop, and one is added when there is none. */
    private static String terminate(String line) {
        String text = line.strip();
        if (text.isEmpty()) {
            return text;
        }
        char last = text.charAt(text.length() - 1);
        if (last == '.' || last == '!' || last == '?') {
            return text;
        }
        if (last == ':' || last == ';' || last == ',') {
            return text.substring(0, text.length() - 1) + ".";
        }
        return text + ".";
    }

    private static String abbreviations(String text) {
        String out = FOR_EXAMPLE.matcher(text).replaceAll("for example");
        out = THAT_IS.matcher(out).replaceAll("that is");
        out = ET_CETERA.matcher(out).replaceAll("and so on.");
        out = VERSUS.matcher(out).replaceAll("versus");
        out = NUMBER_SIGN.matcher(out).replaceAll("number ");
        for (Map.Entry<Pattern, String> title : TITLES.entrySet()) {
            out = title.getKey().matcher(out).replaceAll(title.getValue());
        }
        return out;
    }

    private static String punctuation(String text) {
        String out = text.replace("&", " and ").replace("@", " at ").replace("=", " equals ")
                .replace("+", " plus ").replace("%", " percent ").replace("\u00b0", " degrees ");
        out = ELLIPSIS.matcher(out).replaceAll(", ");
        out = BRACKET.matcher(out).replaceAll(", ");
        out = DASH.matcher(out).replaceAll(", ");
        out = DOUBLE_QUOTE.matcher(out).replaceAll(" ");
        out = SINGLE_QUOTE.matcher(out).replaceAll("'");
        out = LOOSE_APOSTROPHE.matcher(out).replaceAll(" ");
        out = UNSPEAKABLE.matcher(out).replaceAll(" ");
        out = LOOSE_HYPHEN.matcher(out).replaceAll(" ");
        out = SPACE.matcher(out).replaceAll(" ");
        out = SPACE_BEFORE_MARK.matcher(out).replaceAll("$1");
        out = REPEATED_STOP.matcher(out).replaceAll("$1");
        out = REPEATED_PAUSE.matcher(out).replaceAll("$1");
        out = PAUSE_BEFORE_STOP.matcher(out).replaceAll("$1");
        out = PAUSE_AFTER_STOP.matcher(out).replaceAll("$1");
        out = LEADING_MARKS.matcher(out).replaceAll("");
        return out.strip();
    }

    /** Whether the full stop at {@code index} closes a single initial or {@code St.} rather than a sentence. */
    private static boolean abbreviationBefore(String text, int index) {
        if (text.charAt(index) != '.') {
            return false;
        }
        int wordStart = index;
        while (wordStart > 0 && Character.isLetter(text.charAt(wordStart - 1))) {
            wordStart--;
        }
        boolean wordBoundary = wordStart == 0 || !Character.isLetterOrDigit(text.charAt(wordStart - 1));
        return wordBoundary && wordStart < index && NO_SPLIT_WORD.matcher(text.substring(wordStart, index)).matches();
    }

    private static void addPieces(List<String> sentences, String sentence) {
        String rest = trimPauses(sentence.strip());
        while (rest.length() > MAX_SENTENCE_CHARS) {
            int cut = lastPause(rest, MAX_SENTENCE_CHARS);
            add(sentences, rest.substring(0, cut));
            rest = rest.substring(cut).strip();
        }
        add(sentences, rest);
    }

    private static void add(List<String> sentences, String piece) {
        String text = trimPauses(piece.strip());
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) {
                sentences.add(text);
                return;
            }
        }
    }

    /** Where to break an over-long piece: the last pause, else the last space, else the limit itself. */
    private static int lastPause(String text, int limit) {
        for (int i = limit - 1; i >= limit / 4; i--) {
            char c = text.charAt(i);
            if ((c == ',' || c == ';' || c == ':') && i + 1 < text.length() && text.charAt(i + 1) == ' ') {
                return i + 1;
            }
        }
        int space = text.lastIndexOf(' ', limit);
        return space > 0 ? space : limit;
    }

    /** The first pause in a long first piece that leaves both halves worth a process, or -1. */
    private static int firstPause(String text) {
        for (int i = 24; i < Math.min(text.length() - 24, FIRST_SENTENCE_CHARS); i++) {
            char c = text.charAt(i);
            if ((c == ',' || c == ';' || c == ':') && text.charAt(i + 1) == ' ') {
                return i + 1;
            }
        }
        return -1;
    }

    private static String trimPauses(String text) {
        int end = text.length();
        while (end > 0 && (text.charAt(end - 1) == ',' || text.charAt(end - 1) == ';' || text.charAt(end - 1) == ':'
                || Character.isWhitespace(text.charAt(end - 1)))) {
            end--;
        }
        return text.substring(0, end);
    }
}
