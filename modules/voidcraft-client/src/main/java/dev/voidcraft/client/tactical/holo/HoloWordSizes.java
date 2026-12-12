package dev.voidcraft.client.tactical.holo;

/**
 * The Tactical holo console's word sizes, in layout units a font pixel (ADR-0135 Amendment 3, B7). Data and values are
 * one unit and the page's large figures two; these are the rest.
 *
 * <p>At every window of 640 by 360 or more a unit is a whole number of real pixels, and each size here is too, so the
 * game's pixel font is drawn with even strokes: a caption half a unit, a key's label three quarters and the wordmark
 * one and a half, each rounded to whole real pixels and never under one. Below 640 by 360 a unit is less than a real
 * pixel and no size can be whole; captions and keys then take the data's size, since anything smaller is unreadable.
 *
 * @param caption captions, headings and hints
 * @param key a key's label
 * @param title the console's wordmark
 */
public record HoloWordSizes(double caption, double key, double title) {

    /**
     * @param unit real pixels a layout unit, as {@link HoloLayout#unit()}
     * @return the word sizes for that unit
     */
    public static HoloWordSizes of(double unit) {
        if (!(unit >= 1.0)) {
            // A unit is under a real pixel: smaller would be unreadable, so captions and keys take the data's size.
            return new HoloWordSizes(1.0, 1.0, 1.5);
        }
        long real = Math.max(1, Math.round(unit));
        long caption = Math.max(1, Math.round(real * 0.5));
        long key = Math.max(caption, Math.round(real * 0.75));
        long title = Math.max(1, Math.round(real * 1.5));
        return new HoloWordSizes(caption / unit, key / unit, title / unit);
    }
}
