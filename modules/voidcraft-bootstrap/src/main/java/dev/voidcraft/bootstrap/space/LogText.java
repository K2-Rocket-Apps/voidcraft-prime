package dev.voidcraft.bootstrap.space;

/**
 * Makes text from an operator's file safe to put in a log line or a chat reply.
 *
 * <p>A key or an id in a content file is whatever the operator typed. With a newline in it, a message
 * that names it would print a second line that looks like the server's own, so every control character is
 * written out as its escape ({@code \u000a}) instead. Ordinary text, punctuation and non-ASCII letters
 * pass through untouched.
 */
public final class LogText {

    private LogText() {
    }

    /**
     * @param text any text, possibly from a file
     * @return the text with control characters, DEL and the Unicode line separators escaped; the same
     *     object when there was nothing to escape
     */
    public static String safe(String text) {
        if (text == null) {
            return "null";
        }
        StringBuilder escaped = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (unsafe(c)) {
                if (escaped == null) {
                    escaped = new StringBuilder(text.length() + 8).append(text, 0, i);
                }
                escaped.append(String.format("\\u%04x", (int) c));
            } else if (escaped != null) {
                escaped.append(c);
            }
        }
        return escaped == null ? text : escaped.toString();
    }

    private static boolean unsafe(char c) {
        return c < 0x20 || c == 0x7f || (c >= 0x80 && c <= 0x9f) || c == 0x2028 || c == 0x2029;
    }
}
