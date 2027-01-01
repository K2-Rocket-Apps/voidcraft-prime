package dev.voidcraft.adapter.fabric.client.defense;

import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.nio.FloatBuffer;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The programs of the GPU path of ADR-0148's polarization and its moments (Issue #600): each ship's skin is uploaded
 * once ({@link HullSkinMesh}) and every frame only these uniforms change. What they draw is {@code hull_armour.fsh}.
 *
 * <p>Minecraft's shader JSON has no arrays, so the emitters, fronts, sections and hits are set straight on the program
 * with {@code glUniform*} after {@link ShaderInstance#apply()} binds it; their locations are looked up once per loaded
 * program. Programs the driver refuses, or that fail while drawing, are logged and left alone until the next reload,
 * and the renderer draws the same coverage on the CPU ({@code HullSkinLook}) instead, so a failure costs looks and
 * frames, never the effect or the game.
 */
final class HullSkinShader {

    /** One shader each. The first two are one program, on the world and in the light; the last two are shared. */
    enum Part {
        PLATE("hull_plate", DefaultVertexFormat.POSITION_COLOR),
        LIGHT("hull_light", DefaultVertexFormat.POSITION_COLOR),
        SPARK("hull_spark", DefaultVertexFormat.POSITION),
        BLUR("shield_blur", DefaultVertexFormat.POSITION),
        GLOW("shield_glow", DefaultVertexFormat.POSITION);

        final String file;
        final VertexFormat corners;

        Part(String file, VertexFormat corners) {
            this.file = file;
            this.corners = corners;
        }
    }

    /** Emitters the program takes: the server's 63 covering slots, rounded up. */
    static final int MAX_EMITTERS = 64;
    /** Ripples one draw takes; more are drawn in further additive passes, never dropped. */
    static final int MAX_RIPPLES = 32;
    /** The bytes of one vertex: position (three floats) and colour (four bytes). */
    static final int STRIDE = 16;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final Map<Part, ShaderInstance> LOADED = new EnumMap<>(Part.class);
    private static final Map<ShaderInstance, Locations> LOCATIONS = new IdentityHashMap<>();

    /** Raw uniform locations of one loaded program. */
    record Locations(int emitterCount, int emitters, int fronts, int charge, int worn, int failing, int rippleCount,
            int rippleA, int rippleB, int rippleC) {
    }

    /** Scratch for uploading arrays, render thread only. */
    private static final FloatBuffer SCRATCH = MemoryUtil.memAllocFloat(Math.max(MAX_EMITTERS, MAX_RIPPLES) * 4);

    private HullSkinShader() {
    }

    /** Registers the programs with Fabric; once, at client start. */
    static void register() {
        if (DefaultVertexFormat.POSITION_COLOR.getVertexSize() != STRIDE) {
            throw new IllegalStateException("the position-colour vertex is "
                    + DefaultVertexFormat.POSITION_COLOR.getVertexSize() + " bytes, not " + STRIDE
                    + ": the hull skin's vertex writer no longer matches it");
        }
        CoreShaderRegistrationCallback.EVENT.register(context -> {
            // The instances the last reload made are closed by this one; nothing may draw with them.
            LOADED.clear();
            LOCATIONS.clear();
            for (Part part : Part.values()) {
                try {
                    context.register(new ResourceLocation("voidcraft", part.file), part.corners,
                            shader -> LOADED.put(part, shader));
                } catch (Exception | LinkageError failure) {
                    LOG.error("Hull shader {} did not load; polarization is drawn on the CPU instead", part.file,
                            failure);
                }
            }
        });
    }

    /** @return whether every program loaded and none has failed since */
    static boolean loaded() {
        return LOADED.size() == Part.values().length;
    }

    static ShaderInstance get(Part part) {
        return LOADED.get(part);
    }

    /** Drops them after a failure while drawing, until the next resource reload. */
    static void failed(Throwable failure) {
        LOADED.clear();
        LOCATIONS.clear();
        LOG.error("Hull polarization failed at draw time; it is drawn on the CPU until reload", failure);
    }

    /**
     * The raw locations of a program's array uniforms, looked up once per loaded program.
     *
     * @param program the program
     * @return its locations
     */
    static Locations locations(ShaderInstance program) {
        return LOCATIONS.computeIfAbsent(program, owner -> {
            int id = owner.getId();
            return new Locations(Uniform.glGetUniformLocation(id, "EmitterCount"),
                    Uniform.glGetUniformLocation(id, "Emitters"), Uniform.glGetUniformLocation(id, "Fronts"),
                    Uniform.glGetUniformLocation(id, "Charge"), Uniform.glGetUniformLocation(id, "Worn"),
                    Uniform.glGetUniformLocation(id, "Failing"), Uniform.glGetUniformLocation(id, "RippleCount"),
                    Uniform.glGetUniformLocation(id, "RippleA"), Uniform.glGetUniformLocation(id, "RippleB"),
                    Uniform.glGetUniformLocation(id, "RippleC"));
        });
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
