package dev.voidcraft.domain.crew;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * Issue #44's direct-mutation negative test: the crew framework's compiled classes name no other domain system.
 *
 * <p>ADR-0002's module rule lets everything in {@code voidcraft-domain} name everything else in it, so the rule
 * cannot say "the crew scheduler must not reach the power solver". This reads every class file under
 * {@code dev/voidcraft/domain/crew/} and refuses any constant-pool reference to a {@code dev/voidcraft/domain/}
 * package other than {@code crew} and the few read-only foundations it is allowed (time and threading
 * annotations live in the model). An AI actor's only way to change a ship is therefore the
 * {@link CrewActionPort} — whose production binding is the station pipeline — and the test proves it of the
 * bytecode, not of the source a reviewer happened to read. A seeded violator proves the scan bites.
 */
class CrewIsolationTest {

    private static final String DOMAIN = "dev/voidcraft/domain/";
    private static final String CREW = DOMAIN + "crew/";

    @Test
    @DisplayName("no crew framework class references another domain package")
    void crewNamesNoOtherDomainSystem() throws IOException, URISyntaxException {
        Path root = Path.of(CrewSystem.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path crew = root.resolve(CREW);
        List<Path> classes;
        try (Stream<Path> files = Files.list(crew)) {
            classes = files.filter(file -> file.toString().endsWith(".class")).sorted().toList();
        }
        assertTrue(classes.size() >= 10, "the scan found the crew classes: " + classes.size());
        List<String> violations = new ArrayList<>();
        for (Path file : classes) {
            for (String reference : foreignDomainReferences(Files.readAllBytes(file))) {
                violations.add(root.relativize(file) + " -> " + reference);
            }
        }
        assertEquals(List.of(), violations);
    }

    @Test
    @DisplayName("the scan flags a class that names a mutable domain system")
    void scanBites() throws IOException {
        Set<String> found;
        try (InputStream in = Violator.class.getResourceAsStream("CrewIsolationTest$Violator.class")) {
            found = foreignDomainReferences(in.readAllBytes());
        }
        assertTrue(found.stream().anyMatch(reference -> reference.startsWith("dev/voidcraft/domain/repair/")),
                "the seeded reference to RepairSystem was found: " + found);
        assertFalse(found.stream().anyMatch(reference -> reference.startsWith(CREW)));
    }

    /** A class that reaches past the action port, as a careless policy would. */
    static final class Violator {
        int reach(dev.voidcraft.domain.repair.RepairSystem repairs) {
            return repairs.hashCode();
        }
    }

    /** Every {@code dev/voidcraft/domain/...} name in a class's UTF-8 constants that is not the crew package. */
    static Set<String> foreignDomainReferences(byte[] bytes) throws IOException {
        Set<String> found = new TreeSet<>();
        for (String constant : utf8Constants(bytes)) {
            int at = constant.indexOf(DOMAIN);
            while (at >= 0) {
                int end = at;
                while (end < constant.length() && constant.charAt(end) != ';' && constant.charAt(end) != '<'
                        && constant.charAt(end) != ')' && constant.charAt(end) != '$') {
                    end++;
                }
                String name = constant.substring(at, end);
                if (!name.startsWith(CREW)) {
                    found.add(name);
                }
                at = constant.indexOf(DOMAIN, end);
            }
        }
        return found;
    }

    /** The UTF-8 entries of a class file's constant pool (JVMS 4.4). */
    private static List<String> utf8Constants(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readInt() != 0xCAFEBABE) {
            throw new IOException("not a class file");
        }
        in.readUnsignedShort();
        in.readUnsignedShort();
        int count = in.readUnsignedShort();
        List<String> strings = new ArrayList<>();
        for (int index = 1; index < count; index++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> strings.add(in.readUTF());
                case 3, 4 -> in.readInt();
                case 5, 6 -> {
                    in.readLong();
                    index++;
                }
                case 7, 8, 16, 19, 20 -> in.readUnsignedShort();
                case 9, 10, 11, 12, 17, 18 -> in.readInt();
                case 15 -> {
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                }
                default -> throw new IOException("unknown constant tag " + tag);
            }
        }
        return strings;
    }
}
