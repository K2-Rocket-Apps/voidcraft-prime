package dev.voidcraft.trial;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;

public final class Trial implements DedicatedServerModInitializer {
    private record Cell(BlockPos pos, BlockState state) {}
    private static final List<java.lang.ref.WeakReference<ShipLevel>> references = new ArrayList<>();
    private static int entities;
    private static final int BASE = 12_582_912;

    @Override public void onInitializeServer() {
        if (!Boolean.getBoolean("voidcraft.levelTrial")) {
            throw new IllegalStateException("Remove the level trial fixture from the server");
        }
        if (Boolean.getBoolean("voidcraft.trial.network")) {
            var network = new dev.voidcraft.bootstrap.engine.own.NetworkTrial();
            network.install();
            ServerLifecycleEvents.SERVER_STARTED.register(server -> {
                try {
                    if (!"level-trial".equals(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                            .getFileName().toString())) throw new IllegalStateException("Not a trial world");
                    var level = new ShipLevel(server, server.overworld());
                    ScriptedPlate.build().forEach((pos, state) -> DeckTrial.put(level, pos, state));
                    network.start(server, area -> DeckTrial.nearby(level, area));
                    ServerLifecycleEvents.SERVER_STOPPING.register(stopping -> {
                        try {
                            if (stopping == server) level.close();
                        } catch (Exception error) {
                            throw new IllegalStateException(error);
                        }
                    });
                } catch (Exception error) {
                    throw new IllegalStateException(error);
                }
            });
            return;
        }
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try {
                if (!"level-trial".equals(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                        .getFileName().toString())) throw new IllegalStateException("Not a trial world");
                if (Boolean.getBoolean("voidcraft.deckTrial")) {
                    DeckTrial.run(server);
                } else {
                    run(server);
                }
                System.out.println("LEVEL_TRIAL PASS");
            } catch (Throwable t) {
                t.printStackTrace();
                System.out.println("LEVEL_TRIAL FAIL");
            }
        });
    }

    private static List<Cell> design() throws Exception {
        List<Cell> result = new ArrayList<>();
        try (var input = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(Trial.class.getResourceAsStream("/endeavour.txt"))))) {
            for (String line : input.lines().toList()) {
                String[] data = line.split(" ");
                BlockPos pos = new BlockPos(Integer.parseInt(data[0]) + BASE,
                        Integer.parseInt(data[1]) + 1280, Integer.parseInt(data[2]) + BASE);
                var key = new ResourceLocation(data[3]);
                var block = BuiltInRegistries.BLOCK.getOptional(key).orElseThrow(() -> new AssertionError(key));
                result.add(new Cell(pos, block.defaultBlockState()));
            }
        }
        check(result.size() == 2388 && result.stream().map(Cell::pos).distinct().count() == result.size());
        return result;
    }

    private static void check(boolean yes) {
        if (!yes) throw new AssertionError();
    }

    private static List<ShipLevel> build(MinecraftServer server, int count, List<Cell> cells) throws Exception {
        var result = new ArrayList<ShipLevel>();
        for (int i = 0; i < count; i++) {
            var level = new ShipLevel(server, server.overworld());
            check(level.getChunkSource() instanceof ShipChunkCache);
            check(level.getChunkSource().chunkMap.getPlayers(new ChunkPos(0, 0), false).isEmpty());
            check(level.getChunkSource().getLoadedChunksCount() == 0);
            check(level.getMinBuildHeight() == 1024 && level.getMaxBuildHeight() == 1536);
            check(level.dimension() == server.overworld().dimension());
            check(level.getServer() == server && server.getLevel(level.dimension()) != level);
            for (Cell cell : cells) {
                BlockPos p = cell.pos();
                var column = level.getChunk(p.getX() >> 4, p.getZ() >> 4);
                var section = column.getSection(level.getSectionIndex(p.getY()));
                section.setBlockState(p.getX() & 15, p.getY() & 15, p.getZ() & 15, cell.state(), false);
            }
            for (Cell cell : cells) {
                check(level.getBlockState(cell.pos()) == cell.state());
                if (cell.state().hasBlockEntity()) {
                    var entity = level.getBlockEntity(cell.pos());
                    if (entity == null || entity.getLevel() != level) throw new AssertionError("Missing " + cell);
                    entities++;
                }
            }
            result.add(level);
        }
        return result;
    }

    private static void close(List<ShipLevel> levels) throws Exception {
        for (ShipLevel level : levels) {
            level.close();
            references.add(new java.lang.ref.WeakReference<>(level));
        }
        levels.clear();
    }

    private static int live() {
        return (int) references.stream().filter(r -> r.get() != null).count();
    }

    private static long used() {
        for (int collect = 0; collect < 4; collect++) System.gc();
        return ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
    }

    private static Set<Path> paths(Path root) throws Exception {
        try (var stream = Files.walk(root)) { return stream.collect(Collectors.toSet()); }
    }

    private static Map<Long, String> threads() {
        return Thread.getAllStackTraces().keySet().stream().collect(Collectors.toMap(Thread::getId, Thread::getName));
    }

    private static void run(MinecraftServer server) throws Exception {
        Path world = server.getWorldPath(LevelResource.ROOT);
        var cells = design();
        var originalFiles = paths(world);
        var originalThreads = threads();
        System.out.println("LEVEL_TRIAL START cells=" + cells.size());
        close(build(server, 4, cells));
        entities = 0;
        long base = used();
        int survivedWarm = live();
        var empty = build(server, 400, List.of());
        long held = used();
        var activeThreads = threads();
        activeThreads.keySet().removeAll(originalThreads.keySet());
        System.out.printf("LEVEL_TRIAL EMPTY count=%d delta=%d per=%d newThreads=%s%n",
                empty.size(), held-base, (held-base)/empty.size(), activeThreads);
        close(empty);
        long after = used();
        int survivedEmpty = live();
        var full = build(server, 66, cells);
        long loaded = used();
        System.out.println("LEVEL_TRIAL ENTITIES count=" + entities);
        int columns = full.stream().mapToInt(level -> level.getChunkSource().getLoadedChunksCount()).sum();
        System.out.printf("LEVEL_TRIAL HULL count=%d cells=%d columns=%d delta=%d per=%d%n",
                full.size(), full.size()*cells.size(), columns, loaded-after, (loaded-after)/full.size());
        var newThreads = threads();
        newThreads.keySet().removeAll(originalThreads.keySet());
        var written = paths(world);
        written.removeAll(originalFiles);
        close(full);
        var finalFiles = paths(world);
        finalFiles.removeAll(originalFiles);
        var left = threads();
        left.keySet().removeAll(originalThreads.keySet());
        System.out.printf("LEVEL_TRIAL END files=%s afterClose=%s newThreads=%s retained=%s baseline=%d final=%d%n",
                written, finalFiles, newThreads, left, base, used());
        long last = used();
        System.out.printf("LEVEL_TRIAL LIVE warm=%d empty=%d final=%d afterEmpty=%d afterHull=%d%n",
                survivedWarm, survivedEmpty, live(), after, last);
        check(columns == 528 && entities == 3894);
        check(live() == 0 && survivedWarm == 0 && survivedEmpty == 0);
        check(written.isEmpty() && finalFiles.isEmpty() && newThreads.isEmpty() && left.isEmpty()
                && activeThreads.isEmpty());
    }
}
