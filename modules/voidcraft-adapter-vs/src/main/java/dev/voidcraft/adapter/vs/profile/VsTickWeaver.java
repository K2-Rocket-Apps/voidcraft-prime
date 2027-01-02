package dev.voidcraft.adapter.vs.profile;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * The plugin of {@code voidcraft.engine-tick.mixins.json}: once Valkyrien Skies 2's mixins are in
 * {@code MinecraftServer} and {@code ServerLevel}, it marks the engine's four server-tick hooks and the server's whole
 * tick for the tick overlay ({@link VsTickWeaving}). Its two mixins add nothing themselves; their priority, above the
 * engine's, is what makes Mixin hand this plugin each class after the engine's hooks are in it.
 *
 * <p>Nothing here may stop the game: a hook that is not found, or any failure, leaves the class as the other mixins
 * made it and is logged once, and the engine's time is then counted as Minecraft's.
 */
public final class VsTickWeaver implements IMixinConfigPlugin {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/profile");
    private static final String SERVER_CARRIER = "dev.voidcraft.adapter.vs.mixin.tick.MinecraftServerTickMarks";
    private static final String LEVEL_CARRIER = "dev.voidcraft.adapter.vs.mixin.tick.ServerLevelTickMarks";
    /** What was woven into each class, by the carrier's name; read by {@code EngineTickMarksRegistrationTest}. */
    private static final Map<String, VsTickWeaving.Woven> WOVEN = new ConcurrentHashMap<>();

    /** @return what was woven into each class so far, by the name of the mixin that carried it */
    public static Map<String, VsTickWeaving.Woven> woven() {
        return Map.copyOf(WOVEN);
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        try {
            VsTickWeaving.Woven woven;
            if (SERVER_CARRIER.equals(mixinClassName)) {
                woven = VsTickWeaving.weave(targetClass, VsTickWeaving.SERVER_MIXIN,
                        Set.of("preTick", "preConnectionTick", "postTick"), Set.of("preTick", "postTick"));
            } else if (LEVEL_CARRIER.equals(mixinClassName)) {
                woven = VsTickWeaving.weave(targetClass, VsTickWeaving.LEVEL_MIXIN, Set.of("postTick"), Set.of());
            } else {
                return;
            }
            WOVEN.put(mixinClassName, woven);
            if (woven.problem().isEmpty()) {
                LOGGER.info("Tick overlay: Valkyrien Skies 2's server tick hooks timed in {}: {}{}", targetClassName,
                        woven.calls(), woven.edged().isEmpty() ? "" : ", whole tick " + woven.edged());
            } else {
                LOGGER.warn("Tick overlay: {}; Valkyrien Skies 2's time there is counted as Minecraft's",
                        woven.problem());
            }
        } catch (RuntimeException | LinkageError failed) {
            LOGGER.warn("Tick overlay: could not mark Valkyrien Skies 2's hooks in {}; its time there is counted as"
                    + " Minecraft's", targetClassName, failed);
        }
    }
}
