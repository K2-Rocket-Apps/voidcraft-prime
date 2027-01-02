package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.bridge.HoloInk.Align;
import dev.voidcraft.adapter.fabric.client.bridge.HoloInk.Size;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import net.minecraft.network.chat.Component;

/**
 * What the Tractor console's card says while no beam holds the ship this seat has picked: who she is, how many emitters
 * reach her, and why the last order on her was refused. Before it, a refused order left the page as it was.
 */
final class TractorAimCard {

    private TractorAimCard() {
    }

    static void draw(HoloInk ink, Box box, TractorConsoleView view, Component target, double flash) {
        double x = box.x() + 10;
        double right = box.right() - 8;
        int reaching = view.reaching();
        int rgb = colour(reaching);
        ink.additive();
        ink.rect(box.x() + 3, box.y() + 7, box.x() + 5, box.y() + 31, rgb, 0.9);
        ink.text(TractorConsoleWords.say("aim.target"), x, box.y() + 6, HoloPen.DIM, Align.LEFT, Size.CAPTION);
        ink.text(ink.fit(target, right - x, Size.TITLE), x, box.y() + 16, HoloPen.WHITE, Align.LEFT, Size.TITLE);
        if (reaching >= 0) {
            ink.text(TractorConsoleWords.reach(view), right, box.y() + 6, rgb, Align.RIGHT, Size.CAPTION);
        }
        double foot = box.y() + 42;
        if (view.refusal().isPresent()) {
            Component why = view.refusal().get();
            Size size = ink.width(why, Size.TEXT) + 12 <= right - x ? Size.TEXT
                    : ink.width(why, Size.KEY) + 12 <= right - x ? Size.KEY : Size.CAPTION;
            refused(ink, x, foot, right - x, why, size, flash);
        } else {
            ink.text(TractorConsoleWords.say(reaching == 0 ? "aim.turn" : "aim.order"), x, foot + 2, HoloPen.DIM,
                    Align.LEFT, Size.CAPTION);
        }
    }

    /** Blue when an emitter reaches her, amber when none does, dim while that isn't known. */
    static int colour(int reaching) {
        return reaching > 0 ? TractorEmitterIcon.BLUE : reaching == 0 ? HoloPen.AMBER : HoloPen.DIM;
    }

    /**
     * A refusal, on a red ground with a mark before it, so that it isn't told by its colour alone.
     *
     * @param flash 1 when it was just told, falling to 0: the same words again are seen to be new
     */
    static void refused(HoloInk ink, double x, double y, double wide, Component why, Size size, double flash) {
        double high = ink.height(size) + 4;
        ink.additive();
        ink.rect(x, y, x + wide, y + high, HoloPen.RED, 0.18 + 0.5 * flash);
        ink.rect(x, y, x + 1.5, y + high, HoloPen.RED, 1.0);
        double c = y + high / 2.0;
        ink.line(x + 4, c - 2, x + 8, c + 2, HoloPen.RED, 1.0, 0.8);
        ink.line(x + 4, c + 2, x + 8, c - 2, HoloPen.RED, 1.0, 0.8);
        ink.text(ink.fit(why, wide - 12, size), x + 11, y + 2, HoloPen.WHITE, Align.LEFT, size);
    }
}
