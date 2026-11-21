package dev.voidcraft.model.navigation;

import java.util.Objects;

/** The text rules every navigation name and label shares: printable ASCII, bounded, not blank. */
public final class NavText {

    private NavText() {
    }

    /**
     * @param text the text
     * @param maxChars the longest it may be
     * @param what what it is, for the message
     * @return the text, unchanged
     * @throws IllegalArgumentException when it is blank, too long or not printable ASCII
     */
    public static String requireLabel(String text, int maxChars, String what) {
        Objects.requireNonNull(text, what);
        if (text.isBlank() || text.length() > maxChars) {
            throw new IllegalArgumentException(what + " must be 1 to " + maxChars + " characters, got \"" + text
                    + "\"");
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c >= 0x7f) {
                // A control character would let charts forge lines into every log and screen that names them.
                throw new IllegalArgumentException(what + " must be printable ASCII");
            }
        }
        return text;
    }
}
