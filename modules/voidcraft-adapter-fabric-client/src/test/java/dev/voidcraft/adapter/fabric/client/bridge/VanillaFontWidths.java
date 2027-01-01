package dev.voidcraft.adapter.fabric.client.bridge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;

/**
 * How wide Minecraft's default font draws a string, measured from the font the game ships rather than
 * guessed: the {@code ascii.png} bitmap provider and the space provider from the client jar on the test
 * classpath, with each glyph's advance computed as 1.20.1's {@code BitmapProvider} computes it — the
 * rightmost column holding any opaque pixel in its cell, plus one.
 *
 * <p>A character the ASCII sheet does not hold (an arrow, a multiplication sign) is counted at 9 pixels,
 * the widest a Unifont glyph advances at the default scale, so a layout that fits here fits on screen.
 * {@link #BUTTON_INSET} is the two pixels a vanilla button keeps clear on each side of its label: a label
 * wider than its button's width minus twice that scrolls inside the button, cut at both ends.
 */
public final class VanillaFontWidths {

    /** A vanilla button's label inset on each side ({@code AbstractButton.renderString}). */
    static final int BUTTON_INSET = 2;

    /** The widest advance of a glyph outside the ASCII sheet: a 16-pixel Unifont glyph at half scale. */
    static final int NON_ASCII_ADVANCE = 9;

    private static final String FONT = "/assets/minecraft/font/include/default.json";
    private static final String SPACE = "/assets/minecraft/font/include/space.json";
    private static final String ASCII = "/assets/minecraft/textures/font/ascii.png";

    private final Map<Integer, Integer> advances = new HashMap<>();

    private VanillaFontWidths() {
    }

    /** @return the widths of the default font as the client jar on the classpath ships it */
    public static VanillaFontWidths load() {
        VanillaFontWidths widths = new VanillaFontWidths();
        try {
            BufferedImage sheet;
            try (InputStream stream = open(ASCII)) {
                sheet = ImageIO.read(stream);
            }
            JsonArray rows = null;
            for (JsonElement provider : json(FONT).getAsJsonArray("providers")) {
                JsonObject object = provider.getAsJsonObject();
                if ("minecraft:font/ascii.png".equals(object.get("file").getAsString())) {
                    rows = object.getAsJsonArray("chars");
                }
            }
            if (rows == null) {
                throw new AssertionError("the default font has no ascii.png provider");
            }
            int cellWidth = sheet.getWidth() / rows.get(0).getAsString().codePointCount(0,
                    rows.get(0).getAsString().length());
            int cellHeight = sheet.getHeight() / rows.size();
            for (int row = 0; row < rows.size(); row++) {
                int[] chars = rows.get(row).getAsString().codePoints().toArray();
                for (int column = 0; column < chars.length; column++) {
                    if (chars[column] != 0) {
                        widths.advances.put(chars[column],
                                actualWidth(sheet, cellWidth, cellHeight, column, row) + 1);
                    }
                }
            }
            for (JsonElement provider : json(SPACE).getAsJsonArray("providers")) {
                JsonObject spaces = provider.getAsJsonObject().getAsJsonObject("advances");
                for (Map.Entry<String, JsonElement> entry : spaces.entrySet()) {
                    widths.advances.put(entry.getKey().codePointAt(0), entry.getValue().getAsInt());
                }
            }
        } catch (IOException unreadable) {
            throw new AssertionError("the client jar's font is not readable", unreadable);
        }
        return widths;
    }

    /**
     * @param text a label
     * @return its width in GUI pixels
     */
    public int width(String text) {
        return text.codePoints().map(point -> advances.getOrDefault(point, NON_ASCII_ADVANCE)).sum();
    }

    /**
     * @param label a button's label
     * @param buttonWidth the button's width
     * @return whether the label is drawn whole, without scrolling
     */
    boolean fits(String label, int buttonWidth) {
        return width(label) <= buttonWidth - 2 * BUTTON_INSET;
    }

    private static int actualWidth(BufferedImage sheet, int cellWidth, int cellHeight, int column, int row) {
        for (int x = cellWidth - 1; x >= 0; x--) {
            for (int y = 0; y < cellHeight; y++) {
                if ((sheet.getRGB(column * cellWidth + x, row * cellHeight + y) >>> 24) != 0) {
                    return x + 1;
                }
            }
        }
        return 0;
    }

    private static InputStream open(String path) throws IOException {
        InputStream stream = VanillaFontWidths.class.getResourceAsStream(path);
        if (stream == null) {
            throw new IOException(path + " is not on the test classpath");
        }
        return stream;
    }

    private static JsonObject json(String path) throws IOException {
        try (Reader reader = new InputStreamReader(open(path), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }
}
