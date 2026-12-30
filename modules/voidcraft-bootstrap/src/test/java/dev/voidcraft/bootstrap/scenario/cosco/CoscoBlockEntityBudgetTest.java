package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereIds;
import dev.voidcraft.adapter.fabric.bridge.BridgeIds;
import dev.voidcraft.adapter.fabric.ewar.EwarIds;
import dev.voidcraft.adapter.fabric.gravity.GravityIds;
import dev.voidcraft.adapter.fabric.hangar.HangarIds;
import dev.voidcraft.adapter.fabric.hull.HullIds;
import dev.voidcraft.adapter.fabric.launcher.LauncherIds;
import dev.voidcraft.adapter.fabric.pointdefense.PointDefenseIds;
import dev.voidcraft.adapter.fabric.power.PowerIds;
import dev.voidcraft.adapter.fabric.propulsion.PropulsionIds;
import dev.voidcraft.adapter.fabric.repair.RepairIds;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatIds;
import dev.voidcraft.adapter.fabric.seat.SeatIds;
import dev.voidcraft.adapter.fabric.sensor.SensorIds;
import dev.voidcraft.adapter.fabric.shield.ShieldIds;
import dev.voidcraft.adapter.fabric.tractor.TractorIds;
import dev.voidcraft.adapter.fabric.transit.TurboliftIds;
import dev.voidcraft.adapter.fabric.weapon.WeaponIds;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Her block entities, counted over the generator's whole output (Issue #279).
 *
 * <p>Measured live on the fitted Cosco: the client level held 4,530 block-entity tickers, every one a
 * {@code minecraft:chest} (the lid animation, run every client tick, and a chest renderer drawn every
 * frame within 64 blocks), and they were 18-38% of the client's render thread. The server held 368
 * brewing-stand tickers. So every vanilla block she places is asked of the vanilla registry itself: is it
 * an {@link EntityBlock}, and does its {@code getTicker} answer on the client or on the server? A vanilla
 * block entity may appear only when it has neither a ticker nor a block-entity renderer
 * ({@link #VANILLA_WITHOUT_RENDERER}: the barrel her stores and workshops are stocked in), plus the few
 * lecterns her bridges' ready rooms keep ({@link #VANILLA_CAPPED}).
 *
 * <p>Voidcraft's own blocks cannot be constructed outside Fabric's launch (see
 * {@code ClientAssetCompletenessTest}), so they are classified from source: every class in the Fabric
 * adapter that is an {@link EntityBlock} (checked by loading it, not by its name), and every
 * {@code *Registrations} field {@code FOO_BLOCK = new ThatClass(...)}, paired with its {@code *Ids}
 * constant {@code FOO}. Each such id she places must be one of {@link #VOIDCRAFT_CAPS}, within its cap.
 * The total block-entity count is printed, so a regression shows up as a number.
 */
class CoscoBlockEntityBudgetTest {

    /** Vanilla block entities with no ticker on either side and no block-entity renderer. */
    private static final Set<String> VANILLA_WITHOUT_RENDERER = Set.of("minecraft:barrel");

    /**
     * Vanilla blocks with a renderer she may still carry, and how many. The two lecterns are the bridges'
     * ready rooms' ({@code BridgeDeck}).
     */
    private static final Map<String, Long> VANILLA_CAPPED = Map.of("minecraft:lectern", 2L);

    /**
     * Voidcraft block entities she may carry, and how many of each: the consoles of her two bridges (and
     * each bridge's viewscreen console and, since the Lumen computer fit-out, its Computer Station), her main
     * viewscreens' panels, her turbolift pads, and the cross-ties between her buses. Each console and viewscreen
     * panel ticks on the server. Her computer cores are plain blocks, not block entities. Her tractor emitters carry
     * tractor v2's drawing-only block entity (no ticker; a renderer the client draws by distance level), up to the
     * twelve beams a ship may show.
     */
    private static final Map<String, Long> VOIDCRAFT_CAPS = Map.ofEntries(
            Map.entry("voidcraft:helm_console", 2L),
            Map.entry("voidcraft:tactical_console", 2L),
            Map.entry("voidcraft:captain_console", 2L),
            Map.entry("voidcraft:science_console", 2L),
            Map.entry("voidcraft:damage_control_console", 2L),
            Map.entry("voidcraft:engineering_console", 2L),
            Map.entry("voidcraft:viewscreen_console", 2L),
            Map.entry("voidcraft:computer_station", 2L),
            Map.entry("voidcraft:viewscreen", 256L),
            Map.entry("voidcraft:turbolift", 256L),
            Map.entry("voidcraft:power_breaker", 256L),
            Map.entry("voidcraft:tractor_emitter", 12L),
            Map.entry("voidcraft:tractor_emitter_capital", 12L));

    private static final Class<?>[] ID_CLASSES = {
        dev.voidcraft.adapter.fabric.assembly.AssemblyIds.class,
        RepairIds.class, BridgeIds.class, EwarIds.class, PropulsionIds.class, ShieldIds.class, SensorIds.class,
        PowerIds.class, AtmosphereIds.class, WeaponIds.class, LauncherIds.class, HullIds.class,
        PointDefenseIds.class, HangarIds.class, TractorIds.class, TurboliftIds.class, GravityIds.class,
        SeatIds.class, PersonalCombatIds.class, dev.voidcraft.adapter.fabric.transporter.TransporterIds.class,
        dev.voidcraft.adapter.fabric.drone.RepairDroneIds.class,
    };

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void sheCarriesNoVanillaBlockEntityThatTicksOrRenders(HullProfile profile) throws ReflectiveOperationException {
        CoscoRaster raster = CoscoRaster.of(profile);
        Map<CoscoBlocks.Block, Long> counts = new TreeMap<>();
        for (byte code : raster.blocks) {
            if (code != 0) {
                counts.merge(CoscoBlocks.Block.ofCode(code), 1L, Long::sum);
            }
        }
        bootstrapVanilla();
        Level server = level(false);
        Level client = level(true);
        // The probe itself, on the blocks the live census found: a chest ticks on the client only, a brewing
        // stand on the server only, and a barrel on neither. A probe that answered "no" to everything would
        // pass the budget below vacuously.
        assertEquals(List.of(false, true), sides("minecraft:chest", server, client), "a chest's lid ticks");
        assertEquals(List.of(true, false), sides("minecraft:brewing_stand", server, client), "a stand brews");
        assertEquals(List.of(false, false), sides("minecraft:barrel", server, client), "a barrel is still");
        List<String> failures = new ArrayList<>();
        Map<String, String> voidcraftEntities = voidcraftBlockEntityIds(failures);

        Map<String, Long> blockEntities = new TreeMap<>();
        long tickingServer = 0;
        long tickingClient = 0;
        for (Map.Entry<CoscoBlocks.Block, Long> entry : counts.entrySet()) {
            String id = entry.getKey().id().toString();
            long count = entry.getValue();
            if (id.startsWith("voidcraft:")) {
                String type = voidcraftEntities.get(id);
                if (type == null) {
                    continue;
                }
                blockEntities.put(id, count);
                Long cap = VOIDCRAFT_CAPS.get(id);
                if (cap == null) {
                    failures.add(id + " is a block entity (" + type + ") and is not budgeted: " + count + " placed");
                } else if (count > cap) {
                    failures.add(id + ": " + count + " placed, over its budget of " + cap);
                }
                continue;
            }
            ResourceLocation location = new ResourceLocation(id);
            assertTrue(BuiltInRegistries.BLOCK.containsKey(location), id + " is a vanilla block");
            Block block = BuiltInRegistries.BLOCK.get(location);
            if (!(block instanceof EntityBlock entityBlock)) {
                continue;
            }
            blockEntities.put(id, count);
            BlockState state = block.defaultBlockState();
            BlockEntity entity = entityBlock.newBlockEntity(BlockPos.ZERO, state);
            boolean serverTicks = ticks(entityBlock, server, state, entity);
            boolean clientTicks = ticks(entityBlock, client, state, entity);
            tickingServer += serverTicks ? count : 0;
            tickingClient += clientTicks ? count : 0;
            if (serverTicks || clientTicks) {
                failures.add(id + " ticks on the " + (serverTicks && clientTicks ? "server and the client"
                        : serverTicks ? "server" : "client") + ": " + count + " placed");
            } else if (VANILLA_CAPPED.containsKey(id)) {
                if (count > VANILLA_CAPPED.get(id)) {
                    failures.add(id + " has a block-entity renderer: " + count + " placed, over its cap of "
                            + VANILLA_CAPPED.get(id));
                }
            } else if (!VANILLA_WITHOUT_RENDERER.contains(id)) {
                failures.add(id + " is a vanilla block entity not known to be without a renderer: " + count
                        + " placed");
            }
        }
        long total = blockEntities.values().stream().mapToLong(Long::longValue).sum();
        System.out.println(profile + " block entities " + total + " " + blockEntities + "; vanilla tickers: server "
                + tickingServer + ", client " + tickingClient + "; mass " + String.format("%.4e", raster.hull.massKg())
                + " kg, centre of mass " + java.util.Arrays.toString(raster.hull.centreOfMass()));
        assertTrue(failures.isEmpty(), String.join("\n", failures));
        assertEquals(0L, tickingServer + tickingClient, "no vanilla block of hers ticks");
    }

    /** Whether a vanilla block's entity ticks on the server and on the client, in that order. */
    private static List<Boolean> sides(String id, Level server, Level client) {
        EntityBlock block = (EntityBlock) BuiltInRegistries.BLOCK.get(new ResourceLocation(id));
        BlockState state = ((Block) block).defaultBlockState();
        BlockEntity entity = block.newBlockEntity(BlockPos.ZERO, state);
        return List.of(ticks(block, server, state, entity), ticks(block, client, state, entity));
    }

    /**
     * Whether a block's entity has a ticker in a level.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static boolean ticks(EntityBlock block, Level level, BlockState state, BlockEntity entity) {
        return block.getTicker(level, state, (BlockEntityType) entity.getType()) != null;
    }

    /** Vanilla's registries, once per JVM; its bootstrap redirects the standard streams, so they are kept. */
    private static void bootstrapVanilla() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        try {
            SharedConstants.tryDetectVersion();
            Bootstrap.bootStrap();
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    /**
     * A level that answers only the one question {@code getTicker} asks of it, which side it is on: never
     * constructed, so it touches no server, and its {@code isClientSide} set by reflection.
     */
    private static Level level(boolean clientSide) throws ReflectiveOperationException {
        Field theUnsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        theUnsafe.setAccessible(true);
        Object unsafe = theUnsafe.get(null);
        Level level = (Level) unsafe.getClass().getMethod("allocateInstance", Class.class)
                .invoke(unsafe, ServerLevel.class);
        Field side = Level.class.getDeclaredField("isClientSide");
        side.setAccessible(true);
        side.setBoolean(level, clientSide);
        assertEquals(clientSide, level.isClientSide, "the stand-in level is on the side asked for");
        return level;
    }

    /**
     * Every Voidcraft block id whose block is an {@link EntityBlock}, with that block's class name: the
     * adapter's {@code EntityBlock} classes found in its source and confirmed by loading them (without
     * initialising them), and the {@code *Registrations} fields constructed as one, paired with the
     * {@code *Ids} constant of the same name. An {@code EntityBlock} class no field is constructed as
     * directly is a failure: its ids could not be classified.
     */
    private static Map<String, String> voidcraftBlockEntityIds(List<String> failures)
            throws ReflectiveOperationException {
        Map<String, String> idByName = new HashMap<>();
        for (Class<?> ids : ID_CLASSES) {
            for (Field field : ids.getFields()) {
                if (field.getType() == ResourceLocation.class && Modifier.isStatic(field.getModifiers())) {
                    idByName.put(field.getName(), field.get(null).toString());
                }
            }
        }
        Path root = sourceRoot();
        Map<String, String> sources = new TreeMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                sources.put(root.relativize(file).toString(), Files.readString(file, StandardCharsets.UTF_8));
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("cannot read " + root, unreadable);
        }
        // Anchored to a declaration line, so "class and ..." in a comment cannot swallow the real declaration.
        Pattern declaration = Pattern.compile("(?m)^[ \\t]*(?:public |protected |private |static |final |abstract )*"
                + "class (\\w+)[^{]*\\b(BaseEntityBlock|EntityBlock)\\b[^{]*\\{");
        Set<String> entityClasses = new TreeSet<>();
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Matcher m = declaration.matcher(source.getValue());
            while (m.find()) {
                String fqn = source.getKey().replace('\\', '.').replace('/', '.').replaceAll("\\.java$", "");
                if (!fqn.endsWith("." + m.group(1))) {
                    continue;
                }
                Class<?> type = Class.forName(fqn, false, CoscoBlockEntityBudgetTest.class.getClassLoader());
                if (EntityBlock.class.isAssignableFrom(type)) {
                    entityClasses.add(m.group(1));
                }
            }
        }
        assertTrue(entityClasses.contains("BridgeStationBlock"), "the scan finds the consoles: " + entityClasses);
        Pattern constructed = Pattern.compile("(\\w+)_BLOCK\\s*=\\s*new\\s+(\\w+)\\s*\\(");
        Map<String, String> entities = new TreeMap<>();
        Set<String> seen = new TreeSet<>();
        for (Map.Entry<String, String> source : sources.entrySet()) {
            if (!source.getKey().endsWith("Registrations.java")) {
                continue;
            }
            Matcher m = constructed.matcher(source.getValue());
            while (m.find()) {
                if (!entityClasses.contains(m.group(2))) {
                    continue;
                }
                seen.add(m.group(2));
                String id = idByName.get(m.group(1));
                if (id == null) {
                    failures.add(m.group(1) + "_BLOCK (" + m.group(2) + ") has no *Ids constant " + m.group(1));
                } else {
                    entities.put(id, m.group(2));
                }
            }
        }
        for (String type : entityClasses) {
            if (!seen.contains(type)) {
                failures.add(type + " is an EntityBlock no *Registrations field constructs directly, so its ids"
                        + " cannot be classified here");
            }
        }
        return entities;
    }

    /** The Fabric adapter's main sources, found above the compiled test classes. */
    private static Path sourceRoot() {
        Path at;
        try {
            at = Path.of(CoscoBlockEntityBudgetTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (URISyntaxException unlocatable) {
            throw new IllegalStateException("cannot locate compiled test classes", unlocatable);
        }
        Path relative = Path.of("modules", "voidcraft-adapter-fabric", "src", "main", "java");
        while (at != null) {
            if (Files.isDirectory(at.resolve(relative))) {
                return at.resolve(relative);
            }
            at = at.getParent();
        }
        throw new IllegalStateException("could not locate " + relative);
    }
}
