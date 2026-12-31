package dev.voidcraft.bootstrap.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionConfigFiles;
import dev.voidcraft.model.collision.CollisionConfigLoad;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.CollisionLayerKind;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.MechanicalToGameEnergy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Issue #660: a missing, corrupt, oversized or newer-version file leaves collisions off and never throws. */
class CollisionConfigHolderTest {

    @TempDir
    Path dir;

    private Path file() {
        return dir.resolve(CollisionConfigFiles.FILE);
    }

    private static CollisionConfigHolder holder(Path dir, String property, Set<CollisionGate> implemented) {
        return new CollisionConfigHolder(dir, () -> property, implemented);
    }

    @Test
    void aMissingFileIsTheDefaultsWithEveryImplementedGateOnAndCalibrated() {
        // Owner decision D-18: collision damage is on for survival. A stock jar with no file deals it.
        CollisionConfigHolder holder = holder(dir, null, CollisionGate.IMPLEMENTED);
        assertEquals(CollisionConfigLoad.Outcome.NO_FILE, holder.current().outcome());
        assertEquals(CollisionConfig.DEFAULTS, holder.config());
        assertTrue(holder.current().bootLine().startsWith("Collisions: ON"), holder.current().bootLine());
        assertInstanceOf(MechanicalToGameEnergy.Converted.class,
                holder.config().energy().convert(new Joules(1_000), CollisionLayerKind.MATERIAL));
        holder.logBootLine();
    }

    @Test
    void aCorruptFileKeepsCollisionsOff() throws IOException {
        for (byte[] corrupt : new byte[][] {
            {(byte) 0xff, (byte) 0xfe, 0, 1, 2, 3},
            "gate.shipTerrainDamage = \\u12".getBytes(StandardCharsets.UTF_8),
            "this is not a properties file\nversion=1\ngate.shipTerrainDamage=true".getBytes(StandardCharsets.UTF_8),
            "version=1\nsurprise=1\n".getBytes(StandardCharsets.UTF_8)}) {
            Files.write(file(), corrupt);
            CollisionConfigHolder holder = holder(dir, null, EnumSet.allOf(CollisionGate.class));
            assertEquals(CollisionConfigLoad.Outcome.REFUSED, holder.current().outcome());
            assertFalse(holder.config().anyGateOn());
            assertTrue(holder.config().calibration().isEmpty());
            assertInstanceOf(MechanicalToGameEnergy.Refused.class,
                    holder.config().energy().convert(new Joules(1_000), CollisionLayerKind.MATERIAL));
            holder.logBootLine();
        }
    }

    @Test
    void aNewerVersionFileKeepsCollisionsOffAndSaysSo() throws IOException {
        Files.writeString(file(), "version=2\ngate.shipTerrainDamage=true\n");
        CollisionConfigHolder holder = holder(dir, null, EnumSet.allOf(CollisionGate.class));
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, holder.current().outcome());
        assertFalse(holder.config().anyGateOn());
        assertTrue(holder.current().bootLine().contains("newer build"), holder.current().bootLine());
    }

    @Test
    void anOversizedOrUnreadableFileKeepsCollisionsOff() throws IOException {
        Files.write(file(), new byte[70 * 1024]);
        CollisionConfigHolder big = holder(dir, null, EnumSet.allOf(CollisionGate.class));
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, big.current().outcome());
        assertTrue(big.current().bootLine().contains("byte limit"), big.current().bootLine());
        Files.delete(file());
        Files.createDirectory(file());
        CollisionConfigHolder directory = holder(dir, null, EnumSet.allOf(CollisionGate.class));
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, directory.current().outcome());
        assertFalse(directory.config().anyGateOn());
    }

    @Test
    void aDanglingLinkIsRefusedNotTakenForNoFile() throws IOException, InterruptedException {
        try {
            Files.createSymbolicLink(file(), dir.resolve("nowhere.properties"));
        } catch (FileSystemException denied) {
            if (!org.junit.jupiter.api.condition.OS.WINDOWS.isCurrentOs()) {
                throw denied;
            }
            // Stock Windows accounts lack the symlink privilege. A dangling NTFS junction
            // exercises the same missing-target check and needs no elevated permissions.
            Process junction = new ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J",
                    CollisionConfigFiles.FILE, "nowhere.properties").directory(dir.toFile()).start();
            assertEquals(0, junction.waitFor(), denied.toString());
        }
        assertTrue(Files.exists(file(), LinkOption.NOFOLLOW_LINKS));
        assertFalse(Files.exists(file()));
        CollisionConfigHolder holder = holder(dir, null, EnumSet.allOf(CollisionGate.class));
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, holder.current().outcome());
        assertFalse(holder.config().anyGateOn());
    }

    @Test
    void aGateTurnedOnBeforeItsBehaviourExistsLeavesCollisionsOff() throws IOException {
        Files.writeString(file(), "gate.shieldOnShield=true\n");
        CollisionConfigHolder holder = new CollisionConfigHolder(dir, () -> null);
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, holder.current().outcome());
        assertFalse(holder.config().anyGateOn());
        assertTrue(holder.current().bootLine().contains("shieldOnShield")
                && holder.current().bootLine().contains("C6 #673"), holder.current().bootLine());
    }

    @Test
    void theKillSwitchOverridesAValidFile() throws IOException {
        Files.writeString(file(), "gate.shipTerrainDamage=true\n");
        Set<CollisionGate> landed = EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE);
        assertTrue(holder(dir, null, landed).config().anyGateOn());
        CollisionConfigHolder killed = holder(dir, "off", landed);
        assertEquals(CollisionConfigLoad.Outcome.KILL_SWITCH, killed.current().outcome());
        assertFalse(killed.config().anyGateOn());
    }

    @Test
    void aReloadReadsTheFileAgainAndKeepsEarlierConversionsAsTheyWere() throws IOException {
        Set<CollisionGate> landed = EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE);
        AtomicReference<String> kill = new AtomicReference<>();
        Files.writeString(file(), "gate.shipTerrainDamage=true\ncalibration.version=1\n"
                + "calibration.eu_per_rate=1\ncalibration.joules_per_rate=1000\n");
        CollisionConfigHolder holder = new CollisionConfigHolder(dir, kill::get, landed);
        MechanicalToGameEnergy.Converted before = assertInstanceOf(MechanicalToGameEnergy.Converted.class,
                holder.config().energy().convert(new Joules(5_000_000), CollisionLayerKind.SHIELD));
        assertEquals(5_000, before.eu());
        assertEquals(1, before.calibrationVersion());

        Files.writeString(file(), "gate.shipTerrainDamage=true\ncalibration.version=2\n"
                + "calibration.eu_per_rate=1\ncalibration.joules_per_rate=500\n");
        holder.reload();
        MechanicalToGameEnergy.Converted after = assertInstanceOf(MechanicalToGameEnergy.Converted.class,
                holder.config().energy().convert(new Joules(5_000_000), CollisionLayerKind.SHIELD));
        assertEquals(10_000, after.eu());
        assertEquals(2, after.calibrationVersion());
        assertEquals(5_000, before.eu(), "an episode's stored conversion is not rewritten");
        assertEquals(1, before.calibrationVersion());

        // A bad edit on a running server turns collisions off, not on.
        Files.writeString(file(), "gate.shipTerrainDamage=perhaps\n");
        assertEquals(CollisionConfigLoad.Outcome.REFUSED, holder.reload().outcome());
        assertFalse(holder.config().anyGateOn());
        // And the kill switch is read again on reload.
        Files.writeString(file(), "gate.shipTerrainDamage=true\n");
        assertTrue(holder.reload().config().anyGateOn());
        kill.set("off");
        assertFalse(holder.reload().config().anyGateOn());
    }
}
