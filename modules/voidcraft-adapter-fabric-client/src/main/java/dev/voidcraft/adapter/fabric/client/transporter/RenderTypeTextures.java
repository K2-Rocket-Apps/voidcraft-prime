package dev.voidcraft.adapter.fabric.client.transporter;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.MappingResolver;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Which texture a render type binds (plan section 14.4), so the dissolve can draw an entity's own texture with its own
 * shader. Minecraft keeps that behind a package-private class, a protected method and a package-private field; they
 * are found by their intermediary names through Fabric's mapping resolver, so the same code reads them in development
 * and in a released jar, and nothing about Minecraft is widened or rewritten. When any of the three cannot be found or
 * read, every render type answers empty and the passenger is faded instead of dissolved: the fallback the plan keeps
 * for a shader pack. Render thread only.
 */
final class RenderTypeTextures {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");

    /** {@code RenderType.CompositeRenderType}, {@code RenderType.CompositeState}, {@code EmptyTextureStateShard}. */
    private static final String COMPOSITE = "net.minecraft.class_1921$class_4687";
    private static final String STATE = "net.minecraft.class_1921$class_4688";
    private static final String SHARD = "net.minecraft.class_4668$class_5939";

    private static boolean looked;
    private static Class<?> composite;
    private static Method state;
    private static Field texture;
    private static Method cutout;

    private RenderTypeTextures() {
    }

    /**
     * @param type a render type
     * @return the texture it binds; empty for one that binds none, is not a composite type, or cannot be read
     */
    static Optional<ResourceLocation> of(RenderType type) {
        if (!looked) {
            look();
        }
        if (composite == null || !composite.isInstance(type)) {
            return Optional.empty();
        }
        try {
            Object shard = texture.get(state.invoke(type));
            Object bound = shard == null ? null : cutout.invoke(shard);
            if (bound instanceof Optional<?> optional && optional.isPresent()
                    && optional.get() instanceof ResourceLocation location) {
                return Optional.of(location);
            }
            return Optional.empty();
        } catch (ReflectiveOperationException | RuntimeException unreadable) {
            LOG.warn("the transporter dissolve cannot read a render type's texture; passengers fade instead",
                    unreadable);
            composite = null;
            return Optional.empty();
        }
    }

    /** @return whether the three members were found */
    static boolean available() {
        if (!looked) {
            look();
        }
        return composite != null;
    }

    private static void look() {
        looked = true;
        try {
            MappingResolver names = FabricLoader.getInstance().getMappingResolver();
            String ns = "intermediary";
            lookWith(names.mapClassName(ns, COMPOSITE), names.mapClassName(ns, STATE),
                    names.mapClassName(ns, SHARD),
                    names.mapMethodName(ns, COMPOSITE, "method_35784", "()Lnet/minecraft/class_1921$class_4688;"),
                    names.mapFieldName(ns, STATE, "field_21406", "Lnet/minecraft/class_4668$class_5939;"),
                    names.mapMethodName(ns, SHARD, "method_23564", "()Ljava/util/Optional;"));
        } catch (RuntimeException | LinkageError missing) {
            LOG.warn("the transporter dissolve cannot find how a render type binds its texture; passengers fade "
                    + "instead", missing);
            composite = null;
        }
    }

    /**
     * Finds the three members by the names given: the runtime's own, as the mapping resolver gives them.
     *
     * @param compositeName the composite render type's class
     * @param stateName its state's class
     * @param shardName the texture shard's class
     * @param stateMethodName the composite type's state accessor
     * @param textureFieldName the state's texture shard field
     * @param cutoutMethodName the shard's texture accessor
     * @return whether all were found
     */
    static boolean lookWith(String compositeName, String stateName, String shardName, String stateMethodName,
            String textureFieldName, String cutoutMethodName) {
        looked = true;
        try {
            ClassLoader loader = RenderTypeTextures.class.getClassLoader();
            Class<?> compositeClass = Class.forName(compositeName, false, loader);
            Class<?> stateClass = Class.forName(stateName, false, loader);
            Class<?> shardClass = Class.forName(shardName, false, loader);
            Method stateMethod = compositeClass.getDeclaredMethod(stateMethodName);
            Field textureField = stateClass.getDeclaredField(textureFieldName);
            Method cutoutMethod = shardClass.getDeclaredMethod(cutoutMethodName);
            if (stateMethod.getReturnType() != stateClass || textureField.getType() != shardClass
                    || cutoutMethod.getReturnType() != Optional.class
                    || !RenderType.class.isAssignableFrom(compositeClass)) {
                throw new NoSuchFieldException("the render type members are not shaped as the dissolve reads them");
            }
            stateMethod.setAccessible(true);
            textureField.setAccessible(true);
            cutoutMethod.setAccessible(true);
            state = stateMethod;
            texture = textureField;
            cutout = cutoutMethod;
            composite = compositeClass;
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError missing) {
            LOG.warn("the transporter dissolve cannot find how a render type binds its texture; passengers fade "
                    + "instead", missing);
            composite = null;
            return false;
        }
    }
}
