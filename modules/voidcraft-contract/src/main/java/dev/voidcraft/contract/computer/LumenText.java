package dev.voidcraft.contract.computer;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Makes text another player wrote safe to show and to speak (ADR-0136 D9): control and formatting characters and
 * Minecraft's section-sign codes removed, lone surrogates dropped, whitespace runs collapsed, and the result cut at a
 * code-point boundary to a byte budget.
 */
public final class LumenText {

    private LumenText() {
    }

    /**
     * The displayable form of some text.
     *
     * @param text the text
     * @param maxBytes the most UTF-8 bytes the result may take
     * @return the cleaned text
     */
    public static String display(String text, int maxBytes) {
        Objects.requireNonNull(text, "text");
        StringBuilder result = new StringBuilder();
        int bytes = 0;
        boolean space = false;
        for (int offset = 0; offset < text.length();) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE) {
                continue;
            }
            if (Character.isWhitespace(codePoint) || Character.isISOControl(codePoint)) {
                space = result.length() > 0;
                continue;
            }
            if (codePoint == 0xA7) {
                // A Minecraft formatting code is the section sign and the one character after it.
                if (offset < text.length()) {
                    offset += Character.charCount(text.codePointAt(offset));
                }
                continue;
            }
            if (Character.getType(codePoint) == Character.FORMAT) {
                continue;
            }
            String character = (space ? " " : "") + new String(Character.toChars(codePoint));
            int length = character.getBytes(StandardCharsets.UTF_8).length;
            if (bytes + length > maxBytes) {
                break;
            }
            result.append(character);
            bytes += length;
            space = false;
        }
        return result.toString();
    }
}
