package dev.voidcraft.adapter.fabric.client.profile;

import com.mojang.blaze3d.systems.RenderSystem;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

/** A ship's portrait, found by the class in her name: "Corvette 3" is drawn as a corvette. */
final class ShipPicture {

    private static final int WIDE = 160;
    private static final int HIGH = 90;
    private static final Map<String, Optional<ResourceLocation>> FOUND = new HashMap<>();

    private ShipPicture() {
    }

    private static Optional<ResourceLocation> of(String name) {
        return FOUND.computeIfAbsent(name, key -> Optional.ofNullable(ResourceLocation.tryBuild("voidcraft",
                "textures/gui/ship/" + key.toLowerCase(Locale.ROOT).replaceAll("[\\s0-9#]+$", "") + ".png"))
                .filter(at -> Minecraft.getInstance().getResourceManager().getResource(at).isPresent()));
    }

    /**
     * Draws her in proportion, {@code width} wide.
     *
     * @return false when there is no picture of her class
     */
    static boolean draw(GuiGraphics g, String name, int x, int y, int width) {
        if (FOUND.size() > 256) {
            FOUND.clear();
        }
        Optional<ResourceLocation> picture = of(name);
        if (picture.isEmpty()) {
            return false;
        }
        // A picture is drawn at once, so what is waiting under it goes first.
        g.flush();
        var texture = Minecraft.getInstance().getTextureManager().getTexture(picture.get());
        texture.setFilter(true, false);
        RenderSystem.enableBlend();
        g.blit(picture.get(), x, y, width, width * HIGH / WIDE, 0.0f, 0.0f, WIDE, HIGH, WIDE, HIGH);
        RenderSystem.disableBlend();
        texture.setFilter(false, false);
        return true;
    }
}
