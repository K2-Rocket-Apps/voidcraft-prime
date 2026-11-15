package dev.voidcraft.adapter.fabric.client.transporter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan section 14.4: the dissolve reads an entity render type's texture through three members Minecraft keeps
 * private. This test runs against the development names (the runtime the resolver maps the intermediary names to), so
 * a Minecraft whose render types are shaped differently fails here rather than fading every passenger in silence. A
 * render type cannot be built outside a running client, so reading a real one's texture is the live check's (plan
 * section 14.8), not this test's.
 */
class RenderTypeTexturesTest {

    @Test
    @DisplayName("the three members are found by name and shape; a missing one is refused, never guessed")
    void findsTheMembers() {
        assertTrue(RenderTypeTextures.lookWith("net.minecraft.client.renderer.RenderType$CompositeRenderType",
                "net.minecraft.client.renderer.RenderType$CompositeState",
                "net.minecraft.client.renderer.RenderStateShard$EmptyTextureStateShard", "state", "textureState",
                "cutoutTexture"), "the three members are where the dissolve looks for them");
        assertTrue(RenderTypeTextures.available());
        assertFalse(RenderTypeTextures.lookWith("net.minecraft.client.renderer.RenderType$CompositeRenderType",
                "net.minecraft.client.renderer.RenderType$CompositeState",
                "net.minecraft.client.renderer.RenderStateShard$EmptyTextureStateShard", "state", "noSuchField",
                "cutoutTexture"), "a missing member is refused, never guessed");
        assertFalse(RenderTypeTextures.available(), "and every type then fades");
        assertFalse(RenderTypeTextures.lookWith("net.minecraft.client.renderer.RenderType$CompositeRenderType",
                "net.minecraft.client.renderer.RenderType$CompositeState",
                "net.minecraft.client.renderer.RenderStateShard$EmptyTextureStateShard", "state", "cullState",
                "cutoutTexture"), "a member of another type is refused too");
    }
}
