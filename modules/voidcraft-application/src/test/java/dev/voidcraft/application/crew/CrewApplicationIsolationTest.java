package dev.voidcraft.application.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #44's direct-mutation negative test for the crew framework's application half (ADR-0112 D5).
 *
 * <p>{@code CrewIsolationTest} keeps the scheduler from naming any other domain system. The classes here are the
 * ones that do hold systems — the station gateway, the repair gate, the knowledge ledger, the ship directory — so
 * this reads every method and field reference their compiled classes make to anything outside the crew packages,
 * the model, the immutable contract types and the JDK, and refuses one that is not on the list below: the
 * eleven-stage station pipeline's session operations, the repair gate's start and read, and reads — an observer's
 * own knowledge, narrowed by the same disclosure a player's console gets. A {@code takeOver}, a cast back to the repair
 * system, or a call to a solver fails the build here, whatever the source looked like. A seeded violator proves the
 * scan bites.
 */
class CrewApplicationIsolationTest {

    private static final String PACKAGE = "dev/voidcraft/application/crew/";

    /** Every outside member the crew's application classes may use, as {@code owner#name}. */
    private static final Set<String> ALLOWED = Set.of(
            "dev/voidcraft/application/station/StationGateway#openSession",
            "dev/voidcraft/application/station/StationGateway#acquire",
            "dev/voidcraft/application/station/StationGateway#submit",
            "dev/voidcraft/application/station/StationGateway#release",
            "dev/voidcraft/application/station/StationGateway#closeSession",
            "dev/voidcraft/application/station/StationGateway#touch",
            "dev/voidcraft/application/station/StationGateway#leaseOf",
            "dev/voidcraft/application/station/StationGateway#leasesAt",
            "dev/voidcraft/application/station/StationGateway#descriptor",
            "dev/voidcraft/application/station/StationGateway#stationsOf",
            "dev/voidcraft/application/station/StationGateway#sessionsOf",
            "dev/voidcraft/application/station/LeaseYield#yieldStation",
            "dev/voidcraft/application/station/LeaseYield#watchedOnSit",
            "dev/voidcraft/application/station/LeaseYield#ownsSession",
            "dev/voidcraft/application/repair/RepairActionGateway#taskAt",
            "dev/voidcraft/application/repair/RepairActionGateway#start",
            "dev/voidcraft/application/repair/RepairActionGateway#resultOf",
            "dev/voidcraft/application/repair/RepairActionGateway#interruptActor",
            "dev/voidcraft/domain/repair/RepairTaskSource#damageControlTasks",
            "dev/voidcraft/domain/repair/RepairTaskSource#taskVersion",
            "dev/voidcraft/domain/repair/DamageControlWork#merge",
            "dev/voidcraft/domain/ship/ShipDirectory#resolve",
            "dev/voidcraft/domain/ship/ShipDirectory#stateOf",
            "dev/voidcraft/domain/sensor/KnowledgeLedger#knowledgeOf",
            "dev/voidcraft/domain/sensor/ObserverKnowledge#contacts",
            "dev/voidcraft/domain/sensor/ObserverKnowledge#context",
            "dev/voidcraft/domain/sensor/ObserverContext#ship",
            "dev/voidcraft/application/sensor/ContactDisclosure#disclose");

    @Test
    @DisplayName("the crew's application classes use nothing outside the crew but the pipeline, the repair gate and"
            + " reads")
    void onlyThePipelineAndReads() throws IOException, URISyntaxException {
        Path root = Path.of(StationCrewActions.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        List<Path> classes;
        try (Stream<Path> files = Files.walk(root.resolve(PACKAGE))) {
            classes = files.filter(file -> file.toString().endsWith(".class")).sorted().toList();
        }
        assertTrue(classes.size() >= 4, "the scan found the crew classes: " + classes.size());
        List<String> violations = new ArrayList<>();
        for (Path file : classes) {
            for (String member : outsideMembers(Files.readAllBytes(file))) {
                if (!ALLOWED.contains(member)) {
                    violations.add(root.relativize(file) + " -> " + member);
                }
            }
        }
        assertEquals(List.of(), violations);
    }

    @Test
    @DisplayName("the scan flags a class that takes a console over or reaches past the repair gate")
    void scanBites() throws IOException {
        Set<String> found;
        try (InputStream in = CrewApplicationIsolationTest.class
                .getResourceAsStream("CrewApplicationIsolationTest$Violator.class")) {
            found = outsideMembers(in.readAllBytes());
        }
        assertTrue(found.contains("dev/voidcraft/application/station/StationGateway#takeOver"), found.toString());
        assertTrue(found.stream().noneMatch(ALLOWED::contains), found.toString());
    }

    /** A class that reaches past the pipeline, as a careless crew binding would. */
    static final class Violator {
        Object reach(dev.voidcraft.application.station.StationGateway gateway,
                dev.voidcraft.model.station.SessionKey key, dev.voidcraft.model.time.TickStamp tick) {
            return gateway.takeOver(key, tick);
        }
    }

    /**
     * Every field and method reference a class file makes to an owner outside the crew packages, the model, the
     * immutable contract types and {@code java/}, as {@code owner#name}.
     */
    static Set<String> outsideMembers(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != 0xCAFEBABE) {
            throw new IOException("not a class file");
        }
        in.readUnsignedShort();
        in.readUnsignedShort();
        int count = in.readUnsignedShort();
        String[] utf8 = new String[count];
        int[] classNames = new int[count];
        int[] refClass = new int[count];
        int[] refNameType = new int[count];
        int[] nameOf = new int[count];
        for (int index = 1; index < count; index++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> utf8[index] = in.readUTF();
                case 7 -> classNames[index] = in.readUnsignedShort();
                case 9, 10, 11 -> {
                    refClass[index] = in.readUnsignedShort();
                    refNameType[index] = in.readUnsignedShort();
                }
                case 12 -> {
                    nameOf[index] = in.readUnsignedShort();
                    in.readUnsignedShort();
                }
                case 3, 4, 17, 18 -> in.readInt();
                case 5, 6 -> {
                    in.readLong();
                    index++;
                }
                case 8, 16, 19, 20 -> in.readUnsignedShort();
                case 15 -> {
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                }
                default -> throw new IOException("unknown constant tag " + tag);
            }
        }
        Set<String> found = new TreeSet<>();
        for (int index = 1; index < count; index++) {
            if (refClass[index] == 0) {
                continue;
            }
            String owner = utf8[classNames[refClass[index]]];
            if (owner.startsWith("[") || owner.startsWith(PACKAGE) || owner.startsWith("dev/voidcraft/domain/crew/")
                    || owner.startsWith("dev/voidcraft/model/") || owner.startsWith("dev/voidcraft/contract/")
                    || owner.startsWith("java/")) {
                continue;
            }
            found.add(owner + "#" + utf8[nameOf[refNameType[index]]]);
        }
        return found;
    }
}
