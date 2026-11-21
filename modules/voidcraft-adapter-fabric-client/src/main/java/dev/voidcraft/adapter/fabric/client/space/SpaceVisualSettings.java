package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.client.space.BodyDetail;
import java.lang.reflect.Method;
import java.util.Locale;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Which of ADR-0126's space visuals are on (ADR-0060 D9's compatibility policy, applied to the sky).
 *
 * <p>Each layer can be turned off on its own with a system property, so a frame-time problem or a driver
 * fault can be put on one layer or cleared of it, and so a before-and-after picture can be taken from one
 * build:
 *
 * <ul>
 *   <li>{@code -Dvoidcraft.space.cubeBodies=off}: stars, planets and moons as the plain discs they were;</li>
 *   <li>{@code -Dvoidcraft.space.backdrop=off}: no galaxy behind the stars;</li>
 *   <li>{@code -Dvoidcraft.space.sunlight=off}: no directional sunlight on ships and blocks;</li>
 *   <li>{@code -Dvoidcraft.space.motes=off}: no drifting dust;</li>
 *   <li>{@code -Dvoidcraft.space.bodyDetail=full|simple|disc}: the best level of detail a planet or moon is given
 *       ({@code BodyDetail}); the default is {@code full}, and a fast graphics setting or the viewscreen's nested
 *       pass lowers it to {@code simple} whatever this says.</li>
 * </ul>
 *
 * <p><b>Under an active shader pack</b> (Iris, detected without a compile-time dependency) the custom
 * programs and the post pass are off: the pack owns the frame, no shader-pack compatibility is claimed, and
 * the plain sky is what it is known to draw. The backdrop and motes use vanilla programs and stay on.
 */
public final class SpaceVisualSettings {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    private static final boolean CUBE_BODIES = enabled("voidcraft.space.cubeBodies");
    private static final boolean BACKDROP = enabled("voidcraft.space.backdrop");
    private static final boolean SUNLIGHT = enabled("voidcraft.space.sunlight");
    private static final boolean MOTES = enabled("voidcraft.space.motes");

    private static final BodyDetail BODY_DETAIL =
            BodyDetail.parse(System.getProperty("voidcraft.space.bodyDetail"), BodyDetail.FULL);

    private static Method shaderPackInUse;
    private static Object irisApi;
    private static boolean irisLooked;
    private static boolean irisFailed;

    private SpaceVisualSettings() {
    }

    /** @return whether bodies are drawn as cubes with the space shaders */
    public static boolean cubeBodies() {
        return CUBE_BODIES && !shaderPackActive();
    }

    /** @return the best level of detail the startup property allows a planet or moon */
    public static BodyDetail bodyDetailCap() {
        return BODY_DETAIL;
    }

    /** @return whether the galaxy backdrop is drawn */
    public static boolean backdrop() {
        return BACKDROP;
    }

    /** @return whether ships and blocks are lit by the star */
    public static boolean sunlight() {
        boolean enabled = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective().sunlight();
        return enabled && dev.voidcraft.client.graphics.EffectiveGraphicsProfile.sunlightAllowedNow(true,
                shaderPackActive());
    }

    /** @return whether dust drifts past the camera */
    public static boolean motes() {
        return dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective().motes();
    }

    /** @return whether the startup property permits dust */
    public static boolean motesPropertyEnabled() { return MOTES; }

    /** @return whether the startup property permits directional sunlight */
    public static boolean sunlightPropertyEnabled() { return SUNLIGHT; }

    /** @return whether Iris is loaded with a shader pack in use */
    public static boolean shaderPackActive() {
        if (!irisLooked) {
            irisLooked = true;
            if (FabricLoader.getInstance().isModLoaded("iris")) {
                try {
                    Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                    irisApi = api.getMethod("getInstance").invoke(null);
                    shaderPackInUse = api.getMethod("isShaderPackInUse");
                } catch (ReflectiveOperationException | LinkageError missing) {
                    LOGGER.warn("Iris is loaded but its API could not be read; the space visuals treat a shader pack "
                            + "as in use", missing);
                    irisFailed = true;
                }
            }
        }
        if (irisFailed) {
            return true;
        }
        if (shaderPackInUse == null) {
            return false;
        }
        try {
            return (Boolean) shaderPackInUse.invoke(irisApi);
        } catch (ReflectiveOperationException | RuntimeException failed) {
            irisFailed = true;
            return true;
        }
    }

    private static boolean enabled(String property) {
        String value = System.getProperty(property, "on").trim().toLowerCase(Locale.ROOT);
        return !value.equals("off") && !value.equals("false");
    }
}
