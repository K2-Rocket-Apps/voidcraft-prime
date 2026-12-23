package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.StreamSupport;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.storage.ChunkStorage;
import net.minecraft.world.level.chunk.storage.IOWorker;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

/**
 * What {@code ChunkMapUnloadPaceMixin} takes for granted about the game's {@code ChunkMap.processUnloads}, and what
 * the two do together: the tests marked {@link InTheGame} run the real method with the mixin in it.
 */
class ChunkMapUnloadPaceContractTest {

    @Test
    @DisplayName("it takes chunks up from toDrop while its one iterator has more, and puts them in pendingUnloads")
    void takingUp() throws IOException {
        MethodNode unloads = processUnloads();
        MethodInsnNode more = only(unloads, "it/unimi/dsi/fastutil/longs/LongIterator", "hasNext");
        assertEquals("()Z", more.desc);
        FieldInsnNode from = (FieldInsnNode) only(unloads, "it/unimi/dsi/fastutil/longs/LongSet", "iterator")
                .getPrevious();
        assertEquals("toDrop", from.name);
        MethodInsnNode put = only(unloads, "it/unimi/dsi/fastutil/longs/Long2ObjectLinkedOpenHashMap", "put");
        AbstractInsnNode before = put;
        while (!(before instanceof FieldInsnNode)) {
            before = before.getPrevious();
        }
        assertEquals("pendingUnloads", ((FieldInsnNode) before).name);
    }

    @Test
    @DisplayName("its one Math.max is how many it saves whatever the time: all that wait above the limit")
    void savingWhateverTheTime() throws IOException {
        MethodInsnNode max = only(processUnloads(), "java/lang/Math", "max");
        assertEquals("(II)I", max.desc);
        assertEquals(Opcodes.ISUB, max.getPrevious().getOpcode());
        assertEquals(ChunkUnloadPace.MOST_WAITING, ((IntInsnNode) max.getPrevious().getPrevious()).operand);
        assertTrue(max.getPrevious().getPrevious().getPrevious() instanceof MethodInsnNode size
                && size.name.equals("size") && ((FieldInsnNode) size.getPrevious()).name.equals("unloadQueue"));
    }

    @Test
    @DisplayName("toDrop is only ever used as a LongSet, so another kind of set may take its place")
    void nothingReliesOnTheKindOfSet() throws IOException {
        int uses = 0;
        for (String name : List.of("ChunkMap", "ChunkMap$DistanceManager")) {
            for (MethodNode method : read(name).methods) {
                for (AbstractInsnNode each : method.instructions) {
                    if (each instanceof FieldInsnNode field && field.name.equals("toDrop")) {
                        assertEquals("Lit/unimi/dsi/fastutil/longs/LongSet;", field.desc);
                        uses++;
                    }
                    assertFalse(each instanceof TypeInsnNode cast && cast.getOpcode() == Opcodes.CHECKCAST
                            && cast.desc.endsWith("/LongOpenHashSet"), name + "." + method.name);
                }
            }
        }
        // It is made, a ticket is put on a chunk or its last one taken off, two questions, and three uses in unloading.
        assertEquals(7, uses);
    }

    @InTheGame
    @DisplayName("2,000 chunks that are still being made do not keep the finished ones behind them from being saved")
    void chunksStillBeingMadeTakeNoRoom() throws Exception {
        Chunks chunks = new Chunks();
        List<CompletableFuture<ChunkAccess>> beingMade = new ArrayList<>();
        for (int i = 0; i < 2_000; i++) {
            beingMade.add(new CompletableFuture<>());
            chunks.letGoOf(i, beingMade.get(i));
        }
        chunks.tick(IN_TIME);
        assertEquals(2_000, chunks.takenUp().size(), "they are taken up, and wait till they are made");
        for (int i = 2_000; i < 5_000; i++) {
            chunks.letGoOf(i, finished());
        }
        for (int tick = 0; tick < 10; tick++) {
            chunks.tick(IN_TIME);
        }
        assertEquals(0, chunks.toDrop().size(), "finished chunks not taken up in ten ticks with time for them all");
        assertEquals(2_000, chunks.takenUp().size(), "only those still being made are left");

        beingMade.forEach(each -> each.complete(null));
        chunks.tick(IN_TIME);
        assertEquals(0, chunks.left(), "and they are saved once they are made");
    }

    @InTheGame
    @DisplayName("chunks are taken up in the order they were let go of")
    void firstComeFirstServed() throws Exception {
        Chunks chunks = new Chunks();
        for (int i = 0; i < 12_000; i++) {
            chunks.letGoOf(i, finished());
        }
        for (int tick = 0; tick < 100; tick++) {
            chunks.tick(LATE);
            int waiting = chunks.toDrop().size();
            for (int i = 0; i < 12_000 - waiting; i++) {
                assertFalse(chunks.toDrop().contains(at(i)),
                        "tick " + tick + ": chunk " + i + " still waits, and one that came later does not");
            }
        }
    }

    @InTheGame
    @DisplayName("a late tick saves a small share of what waits, and leaves no more than 2,000 saves in the queue")
    void aLateTickSavesASmallShare() throws Exception {
        Chunks chunks = new Chunks();
        for (int i = 0; i < 4_000; i++) {
            chunks.letGoOf(i, finished());
        }
        for (int tick = 0; tick < 100; tick++) {
            int before = chunks.left();
            chunks.tick(LATE);
            int saved = before - chunks.left();
            assertTrue(saved > 0 && saved <= 20, "saved in late tick " + tick + ": " + saved);
            assertTrue(chunks.saves().size() <= ChunkUnloadPace.MOST_WAITING, "saves: " + chunks.saves().size());
        }
    }

    @InTheGame
    @DisplayName("a flush takes up and saves every chunk nobody holds, however many there are")
    void aFlushSavesEverything() throws Exception {
        Chunks chunks = new Chunks();
        for (int i = 0; i < 5_000; i++) {
            chunks.letGoOf(i, finished());
        }
        chunks.flush();
        assertEquals(0, chunks.left(), "chunks a flush left unsaved");
    }

    @InTheGame(with = "unloads-replaced")
    @DisplayName("with a mod that unloads its own way the game starts, that mod has its way, and one line says so")
    void anotherModHasReplacedIt() throws Exception {
        theGameStarts();
        List<String> log = logOf("voidcraft/chunk-unload");
        for (int level = 0; level < 3; level++) {
            thatModHasItsWay();
        }
        assertEquals(1, log.size(), () -> "lines in the log: " + log);
        assertTrue(log.get(0).contains("ReplacedUnloadsMixin"), () -> "it names what replaced it: " + log);
    }

    @InTheGame(with = "unloads-replaced-last")
    @DisplayName("the same with a mod that lets no other mod touch what it has replaced")
    void anotherModHasReplacedItForGood() throws Exception {
        theGameStarts();
        thatModHasItsWay();
    }

    private static void theGameStarts() {
        assertDoesNotThrow(() -> Class.forName("net.minecraft.server.level.ChunkMap", false,
                ChunkMapUnloadPaceContractTest.class.getClassLoader()), "the game starts");
    }

    /** It takes all chunks up at once, which the pace would not have. */
    private static void thatModHasItsWay() throws Exception {
        Chunks chunks = new Chunks();
        for (int i = 0; i < 5_000; i++) {
            chunks.letGoOf(i, finished());
        }
        chunks.tick(LATE);
        assertEquals(5_000, chunks.takenUp().size());
    }

    /** What is written to one of the game's logs from now on. */
    private static List<String> logOf(String name) {
        List<String> lines = new ArrayList<>();
        var appender = new AbstractAppender("test", null, null, false, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                lines.add(event.getMessage().getFormattedMessage());
            }
        };
        appender.start();
        ((org.apache.logging.log4j.core.Logger) LogManager.getLogger(name)).addAppender(appender);
        return lines;
    }

    private static final BooleanSupplier IN_TIME = () -> true;
    private static final BooleanSupplier LATE = () -> false;

    /** A chunk that is made. There is nothing in it, so saving it writes nothing. */
    private static CompletableFuture<ChunkAccess> finished() {
        return CompletableFuture.completedFuture(null);
    }

    /** Where the chunk with this number is: they lie about as those of a hundred ships do. */
    private static long at(int chunk) {
        return ChunkPos.asLong(chunk % 100 * 1_000 + chunk / 100 % 47, chunk / 4_700);
    }

    /**
     * The game's own chunk map. Its constructor asks for a whole world, so this is made without, and what unloading
     * chunks needs of it is put in here.
     */
    private static final class Chunks {
        private final ChunkMap map = without(ChunkMap.class);
        private final Path folder = Files.createTempDirectory(FabricLoader.getInstance().getGameDir(), "level");

        static {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        }

        private Chunks() throws Exception {
            ServerLevel level = without(ServerLevel.class);
            field(Level.class, "profiler").set(level, (Supplier<?>) () -> InactiveProfiler.INSTANCE);
            set("level", level);
            set("poiManager", new PoiManager(folder, null, false, RegistryAccess.EMPTY,
                    LevelHeightAccessor.create(0, 256)));
            set("toDrop", new LongOpenHashSet());
            set("updatingChunkMap", new Long2ObjectLinkedOpenHashMap<>());
            set("visibleChunkMap", new Long2ObjectLinkedOpenHashMap<>());
            set("pendingUnloads", new Long2ObjectLinkedOpenHashMap<>());
            set("unloadQueue", new ConcurrentLinkedQueue<>());
            // Nothing has run a constructor, so what the mixin adds is not there either.
            for (Field field : ChunkMap.class.getDeclaredFields()) {
                if (field.getType() == ChunkUnloadPace.class) {
                    field.setAccessible(true);
                    field.set(map, new ChunkUnloadPace());
                }
            }
            var disk = IOWorker.class.getDeclaredConstructor(Path.class, boolean.class, String.class);
            disk.setAccessible(true);
            field(ChunkStorage.class, "worker").set(map, disk.newInstance(folder, false, "chunks"));
            // A level ticks before anything in it is let go of.
            tick(LATE);
        }

        /** The last ticket on a chunk is gone. */
        private void letGoOf(int chunk, CompletableFuture<ChunkAccess> made) throws ReflectiveOperationException {
            ChunkHolder holder = without(ChunkHolder.class);
            field(ChunkHolder.class, "chunkToSave").set(holder, made);
            this.<Long2ObjectLinkedOpenHashMap<ChunkHolder>>get("updatingChunkMap").put(at(chunk), holder);
            toDrop().add(at(chunk));
        }

        private void tick(BooleanSupplier hasMoreTime) throws ReflectiveOperationException {
            var tick = ChunkMap.class.getDeclaredMethod("tick", BooleanSupplier.class);
            tick.setAccessible(true);
            tick.invoke(map, hasMoreTime);
        }

        private void flush() throws ReflectiveOperationException {
            var save = ChunkMap.class.getDeclaredMethod("saveAllChunks", boolean.class);
            save.setAccessible(true);
            save.invoke(map, true);
        }

        /** Chunks nobody holds that have not been taken up yet. */
        private LongSet toDrop() throws ReflectiveOperationException {
            return get("toDrop");
        }

        /** Chunks that were taken up and are not saved yet. */
        private Long2ObjectLinkedOpenHashMap<ChunkHolder> takenUp() throws ReflectiveOperationException {
            return get("pendingUnloads");
        }

        private Queue<Runnable> saves() throws ReflectiveOperationException {
            return get("unloadQueue");
        }

        private int left() throws ReflectiveOperationException {
            return toDrop().size() + takenUp().size();
        }

        @SuppressWarnings("unchecked")
        private <T> T get(String name) throws ReflectiveOperationException {
            return (T) field(ChunkMap.class, name).get(map);
        }

        private void set(String name, Object value) throws ReflectiveOperationException {
            field(ChunkMap.class, name).set(map, value);
        }

        private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        @SuppressWarnings("unchecked")
        private static <T> T without(Class<T> type) throws ReflectiveOperationException {
            Object unsafe = field(Class.forName("sun.misc.Unsafe"), "theUnsafe").get(null);
            return (T) unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, type);
        }
    }

    private static MethodInsnNode only(MethodNode method, String owner, String name) {
        List<MethodInsnNode> calls = StreamSupport.stream(method.instructions.spliterator(), false)
                .filter(MethodInsnNode.class::isInstance).map(MethodInsnNode.class::cast)
                .filter(call -> call.owner.equals(owner) && call.name.equals(name)).toList();
        assertEquals(1, calls.size(), owner + "." + name);
        return calls.get(0);
    }

    private static MethodNode processUnloads() throws IOException {
        return read("ChunkMap").methods.stream().filter(method -> method.name.equals("processUnloads")).findFirst()
                .orElseThrow();
    }

    private static ClassNode read(String name) throws IOException {
        try (var input = ChunkMapUnloadPaceContractTest.class.getResourceAsStream(
                "/net/minecraft/server/level/" + name + ".class")) {
            assertNotNull(input);
            var type = new ClassNode();
            new ClassReader(input).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return type;
        }
    }
}
