package dev.voidcraft.adapter.vs;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.refmap.IReferenceMapper;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * Which chunks the game's per-chunk spawning check ({@code ChunkMap.anyPlayerCloseEnoughForSpawning}) can be answered
 * for without Valkyrien Skies' conversion of the chunk to world coordinates, and the check that they were answered
 * the same ({@code -Dvoidcraft.spawnCheck=verify}). The mixin, {@code ChunkMapSpawnCheckMixin}, has the reasons.
 */
public final class SpawnCheckShortcut {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/spawn-check");

    /** How the shortcut runs: {@code on} (the default), {@code verify} or {@code off}. */
    public enum Mode { ON, VERIFY, OFF }

    /** What is known about one chunk before the method runs. */
    public enum Known {
        /** In the shipyard and claimed by a loaded ship: Valkyrien Skies answers true whatever else holds. */
        LOADED_SHIP,
        /** Outside the shipyard: the conversion is the identity, so the game's own answer is the answer. */
        OUTSIDE_SHIPYARD,
        /** In the shipyard and no loaded ship's: the conversion moves the chunk, so the method answers. */
        LEFT_TO_THE_METHOD
    }

    /** Read once: a check made 1,450 times a tick. */
    public static final Mode MODE = mode(System.getProperty("voidcraft.spawnCheck", "on"));

    private static final AtomicLong COMPARED = new AtomicLong();
    private static final AtomicLong DIFFERED = new AtomicLong();
    private static final long REPORT_EVERY = 100_000L;

    /** Both spawning checks, by every name a selector can give them: Mojang's and intermediary's. */
    private static final Set<String> CHECKS = Set.of("anyPlayerCloseEnoughForSpawning", "method_38783",
            "getPlayersCloseForSpawning", "method_37907");
    /** The handlers on them the shortcut accounts for: Valkyrien Skies' two, and its own. */
    private static final Set<String> ACCOUNTED = Set.of(
            "org.valkyrienskies.mod.mixin.feature.tick_ship_chunks.MixinChunkMap#noPlayersCloseForSpawning",
            "org.valkyrienskies.mod.mixin.server.world.MixinChunkMap#onHasPlayersNearby",
            "dev.voidcraft.adapter.vs.mixin.ChunkMapSpawnCheckMixin#voidcraft$answerWithoutTheConversion");
    private static final String OWN_MIXIN = "dev.voidcraft.adapter.vs.mixin.ChunkMapSpawnCheckMixin";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";

    /** Whether no other handler acts on either check, decided on the first chunk asked; {@code null} until then. */
    private static Boolean othersStayOut;

    private SpawnCheckShortcut() {
    }

    static Mode mode(String value) {
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "verify" -> Mode.VERIFY;
            case "off", "false" -> Mode.OFF;
            default -> Mode.ON;
        };
    }

    /**
     * @param level the level the chunk is in
     * @param chunkX the chunk's x
     * @param chunkZ the chunk's z
     * @return what is known about it
     */
    public static Known classify(ServerLevel level, int chunkX, int chunkZ) {
        if (!ValkyrienSkies.api().isChunkInShipyard(level, chunkX, chunkZ)) {
            return Known.OUTSIDE_SHIPYARD;
        }
        return classifyShipyard(ValkyrienSkies.api().getServerShipWorld(level.getServer()), chunkX, chunkZ,
                ValkyrienSkies.api().getDimensionId(level));
    }

    static Known classifyShipyard(ServerShipWorld world, int chunkX, int chunkZ, String dimension) {
        return world != null && world.getLoadedShips().getByChunkPos(chunkX, chunkZ, dimension) != null
                ? Known.LOADED_SHIP : Known.LEFT_TO_THE_METHOD;
    }

    /**
     * Records one chunk answered both ways in verify mode; logs every difference and, every 100,000 chunks, the tally.
     *
     * @param level the level
     * @param chunkX the chunk's x
     * @param chunkZ the chunk's z
     * @param known what the shortcut knew
     * @param shortcut its answer
     * @param method the method's own answer, which the game is given
     */
    public static void compared(ServerLevel level, int chunkX, int chunkZ, Known known, boolean shortcut,
            boolean method) {
        long count = COMPARED.incrementAndGet();
        if (shortcut != method) {
            long differed = DIFFERED.incrementAndGet();
            LOGGER.warn("spawn check differed at chunk {} {} in {} ({}): shortcut {}, method {} ({} of {})",
                    chunkX, chunkZ, level.dimension().location(), known, shortcut, method, differed, count);
        }
        if (count % REPORT_EVERY == 0) {
            LOGGER.info("spawn check verified {} chunks, {} differed", count, DIFFERED.get());
        }
    }

    /**
     * One mixin applied to {@code ChunkMap}: its class, and how its configuration's reference map renames a selector.
     *
     * @param className the mixin's class, with dots
     * @param node its class as compiled
     * @param remap the reference map's name for a selector, or the selector when it has none
     */
    public record MixinSource(String className, ClassNode node, UnaryOperator<String> remap) {
    }

    /**
     * The handlers among these mixins that act on either spawning check, other than the ones the shortcut accounts for.
     *
     * @param mixins every mixin applied to {@code ChunkMap}
     * @return each such handler as {@code class#method}, in the order found
     */
    public static List<String> otherHandlers(Collection<MixinSource> mixins) {
        List<String> found = new ArrayList<>();
        for (MixinSource mixin : mixins) {
            for (MethodNode method : mixin.node().methods) {
                if (actsOnACheck(method, mixin.remap())) {
                    String handler = mixin.className() + "#" + method.name;
                    if (!ACCOUNTED.contains(handler)) {
                        found.add(handler);
                    }
                }
            }
        }
        return found;
    }

    /**
     * Why the shortcut may not answer, given Mixin's record of what targets {@code ChunkMap}: another handler on
     * either check, or a record that does not even hold the shortcut's own mixin and so cannot be complete.
     *
     * @param mixins the record
     * @return the reasons; empty when the shortcut may answer
     */
    public static List<String> refusals(Collection<MixinSource> mixins) {
        if (mixins.stream().noneMatch(mixin -> mixin.className().equals(OWN_MIXIN))) {
            return List.of("the record of ChunkMap's mixins does not hold the shortcut's own");
        }
        return otherHandlers(mixins);
    }

    private static boolean actsOnACheck(MethodNode method, UnaryOperator<String> remap) {
        List<AnnotationNode> annotations = new ArrayList<>();
        if (method.visibleAnnotations != null) {
            annotations.addAll(method.visibleAnnotations);
        }
        if (method.invisibleAnnotations != null) {
            annotations.addAll(method.invisibleAnnotations);
        }
        for (AnnotationNode annotation : annotations) {
            if (annotation.desc.equals(OVERWRITE)) {
                if (names(method.name)) {
                    return true;
                }
            } else if (annotation.desc.startsWith("Lorg/spongepowered/asm/mixin/injection/")
                    || annotation.desc.contains("/mixinextras/injector/")) {
                for (String selector : selectors(annotation)) {
                    if (names(selector) || names(remap.apply(selector))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The method selectors of one injector; a {@code @Desc} target, which is not read here, counts as any method. */
    private static List<String> selectors(AnnotationNode annotation) {
        List<String> selectors = new ArrayList<>();
        if (annotation.values == null) {
            return selectors;
        }
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            Object key = annotation.values.get(i);
            Object value = annotation.values.get(i + 1);
            if ("target".equals(key)) {
                selectors.add("*");
            } else if ("method".equals(key)) {
                if (value instanceof List<?> list) {
                    list.forEach(each -> selectors.add(String.valueOf(each)));
                } else {
                    selectors.add(String.valueOf(value));
                }
            }
        }
        return selectors;
    }

    /** A selector that names either check, or that could: a wildcard or a regular expression. */
    private static boolean names(String selector) {
        if (selector == null) {
            return false;
        }
        if (selector.contains("*") || selector.startsWith("/")) {
            return true;
        }
        for (String check : CHECKS) {
            if (selector.contains(check)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the shortcut may answer at all: no mixin applied to {@code ChunkMap} but the ones it accounts for acts on
     * either spawning check. Read from Mixin's record of what targets the class, once, on the first chunk asked (the
     * class is loaded by then); a record without the shortcut's own mixin, or anything that cannot be read, counts as
     * another handler, so the method answers as before.
     * Server thread only.
     *
     * @return true when the shortcut's answer is the method's
     */
    public static boolean othersStayOut() {
        Boolean known = othersStayOut;
        if (known == null) {
            known = readApplied();
            othersStayOut = known;
        }
        return known;
    }

    private static boolean readApplied() {
        try {
            ClassInfo chunkMap = ClassInfo.forName(ChunkMap.class.getName().replace('.', '/'));
            if (chunkMap == null) {
                LOGGER.warn("spawn check shortcut off: Mixin has no record of ChunkMap");
                return false;
            }
            List<MixinSource> applied = new ArrayList<>();
            for (IMixinInfo mixin : targeting(chunkMap)) {
                ClassNode node = mixin.getClassNode(0);
                if (node == null) {
                    LOGGER.warn("spawn check shortcut off: {} could not be read", mixin.getClassName());
                    return false;
                }
                applied.add(new MixinSource(mixin.getClassName(), node, remapOf(mixin)));
            }
            List<String> refused = refusals(applied);
            if (!refused.isEmpty()) {
                LOGGER.warn("spawn check shortcut off ({} mixins on ChunkMap read): {}", applied.size(), refused);
                return false;
            }
            LOGGER.info("spawn check shortcut on: {} mixins on ChunkMap, none but the accounted ones on its spawning "
                    + "checks", applied.size());
            return true;
        } catch (RuntimeException | ReflectiveOperationException | LinkageError unreadable) {
            LOGGER.warn("spawn check shortcut off: the mixins on ChunkMap could not be read", unreadable);
            return false;
        }
    }

    /**
     * Every mixin that targets the class: the ones Mixin prepared for it (its private {@code mixins}, filled from every
     * config before the class is woven) and the ones it records as applied. {@code getAppliedMixins} alone came back
     * empty in a live run, so it cannot be the whole record.
     */
    private static java.util.Set<IMixinInfo> targeting(ClassInfo target) throws ReflectiveOperationException {
        java.util.Set<IMixinInfo> all = new java.util.LinkedHashSet<>();
        java.lang.reflect.Field prepared = ClassInfo.class.getDeclaredField("mixins");
        prepared.setAccessible(true);
        for (Object mixin : (java.util.Set<?>) prepared.get(target)) {
            all.add((IMixinInfo) mixin);
        }
        all.addAll(target.getAppliedMixins());
        return all;
    }

    /** The mixin's configuration's reference map; Mixin's configuration class is not public, its getter is. */
    private static UnaryOperator<String> remapOf(IMixinInfo mixin) throws ReflectiveOperationException {
        IMixinConfig config = mixin.getConfig();
        Method getter = config.getClass().getMethod("getReferenceMapper");
        getter.setAccessible(true);
        IReferenceMapper mapper = (IReferenceMapper) getter.invoke(config);
        if (mapper == null) {
            return UnaryOperator.identity();
        }
        String owner = mixin.getClassRef();
        return selector -> mapper.remap(owner, selector);
    }

    /** @return how many chunks verify mode has compared */
    public static long compared() {
        return COMPARED.get();
    }

    /** @return how many of them were answered differently */
    public static long differed() {
        return DIFFERED.get();
    }
}
