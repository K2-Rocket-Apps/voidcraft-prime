package dev.voidcraft.adapter.fabric.client.defense;

import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.nio.FloatBuffer;
import java.util.Optional;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code voidcraft:hull_skin}, the GPU path of ADR-0148's polarization and its moments (Issue #600): each ship's skin
 * is uploaded once ({@link HullSkinMesh}) and every frame only these uniforms change.
 *
 * <p>Minecraft's shader JSON has no arrays, so the emitters, fronts, face-direction looks and ripples are set straight
 * on the program with {@code glUniform*} after {@link ShaderInstance#apply()} binds it; their locations are looked up
 * once per loaded program. A program the driver refuses is logged and left absent, and the renderer draws the same
 * arithmetic on the CPU ({@code HullSkinLook}) instead, so a failure costs frames, never the effect or the game.
 */
final class HullSkinShader {

    /** Emitters the program takes: the server's 63 covering slots, rounded up. */
    static final int MAX_EMITTERS = 64;
    /** Ripples one draw takes; more are drawn in further additive passes, never dropped. */
    static final int MAX_RIPPLES = 32;
    /** The bytes of one vertex: position (three floats) and colour (four bytes). */
    static final int STRIDE = 16;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final ResourceLocation NAME = new ResourceLocation("voidcraft", "hull_skin");

    private static ShaderInstance shader;
    private static Locations locations;

    /** Raw uniform locations of one loaded program. */
    record Locations(ShaderInstance owner, int emitterCount, int emitters, int fronts, int dirBase, int dirFlicker,
            int rippleCount, int rippleA, int rippleB, int rippleC) {
    }

    /** Scratch for uploading arrays, render thread only. */
    private static final FloatBuffer SCRATCH = MemoryUtil.memAllocFloat(Math.max(MAX_EMITTERS, MAX_RIPPLES) * 4);

    private HullSkinShader() {
    }

    /** Registers the program with Fabric; once, at client start. */
    static void register() {
        if (DefaultVertexFormat.POSITION_COLOR.getVertexSize() != STRIDE) {
            throw new IllegalStateException("the position-colour vertex is "
                    + DefaultVertexFormat.POSITION_COLOR.getVertexSize() + " bytes, not " + STRIDE
                    + ": the hull skin's vertex writer no longer matches it");
        }
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            // The instance the last reload made is closed by this one; nothing may draw with it.
            shader = null;
            locations = null;
            try {
                context.register(NAME, DefaultVertexFormat.POSITION_COLOR, loaded -> shader = loaded);
            } catch (Exception | LinkageError failure) {
                LOG.error("The hull skin shader did not load; hull polarization is drawn on the CPU instead", failure);
            }
        });
    }

    /** @return the program, when it loaded */
    static Optional<ShaderInstance> get() {
        return Optional.ofNullable(shader);
    }

    /**
     * The raw locations of the program's array uniforms, looked up once per loaded program.
     *
     * @param program the program
     * @return its locations
     */
    static Locations locations(ShaderInstance program) {
        Locations cached = locations;
        if (cached != null && cached.owner() == program) {
            return cached;
        }
        int id = program.getId();
        cached = new Locations(program, Uniform.glGetUniformLocation(id, "EmitterCount"),
                Uniform.glGetUniformLocation(id, "Emitters"), Uniform.glGetUniformLocation(id, "Fronts"),
                Uniform.glGetUniformLocation(id, "DirBase"), Uniform.glGetUniformLocation(id, "DirFlicker"),
                Uniform.glGetUniformLocation(id, "RippleCount"), Uniform.glGetUniformLocation(id, "RippleA"),
                Uniform.glGetUniformLocation(id, "RippleB"), Uniform.glGetUniformLocation(id, "RippleC"));
        locations = cached;
        return cached;
    }

    /**
     * Sets an int uniform on the bound program.
     *
     * @param location its location, or -1 (the driver optimised it away)
     * @param value the value
     */
    static void setInt(int location, int value) {
        if (location >= 0) {
            RenderSystem.glUniform1i(location, value);
        }
    }

    /**
     * Sets a vec4 array on the bound program.
     *
     * @param location its location, or -1
     * @param values four floats an element
     * @param count how many elements
     */
    static void setVec4(int location, float[] values, int count) {
        if (location < 0 || count <= 0) {
            return;
        }
        FloatBuffer buffer = scratch(count * 4);
        buffer.put(values, 0, count * 4).flip();
        RenderSystem.glUniform4(location, buffer);
        free(buffer);
    }

    /**
     * Sets a float array on the bound program.
     *
     * @param location its location, or -1
     * @param values the floats
     */
    static void setFloats(int location, float[] values) {
        if (location < 0 || values.length == 0) {
            return;
        }
        FloatBuffer buffer = scratch(values.length);
        buffer.put(values).flip();
        RenderSystem.glUniform1(location, buffer);
        free(buffer);
    }

    private static FloatBuffer scratch(int floats) {
        if (floats <= SCRATCH.capacity()) {
            SCRATCH.clear();
            return SCRATCH;
        }
        return MemoryUtil.memAllocFloat(floats);
    }

    private static void free(FloatBuffer buffer) {
        if (buffer != SCRATCH) {
            MemoryUtil.memFree(buffer);
        }
    }
}
