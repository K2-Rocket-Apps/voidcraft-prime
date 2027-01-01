package dev.voidcraft.bootstrap.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.JarURLConnection;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Phase 3 reports unmatched world queries and readers without requiring a functioning game runtime. */
final class WorldReaderInventoryTest {

    private static final String LEVEL = "net/minecraft/world/level/";
    private static final String SERVER = "net/minecraft/server/level/ServerLevel";
    private static final String CLIENT = "net/minecraft/client/multiplayer/ClientLevel";
    private static final Set<String> TYPES = types();
    private static final Path INVENTORY = Path.of("docs/ship-engine-inventory");
    private static final Path REPORTS = Path.of("build/reports/ship-engine");

    private static Set<String> types() {
        var types = new HashSet<>(List.of(SERVER, CLIENT));
        for (String name : List.of("BlockAndTintGetter", "CollisionGetter", "CommonLevelAccessor", "BlockGetter",
                "EntityGetter", "LevelHeightAccessor", "LevelTimeAccess", "LevelSimulatedReader", "LevelAccessor",
                "LevelWriter", "LevelReader", "SignalGetter", "ServerLevelAccessor", "WorldGenLevel", "Level")) {
            types.add(LEVEL + name);
        }
        return Set.copyOf(types);
    }

    private record Call(String reader, String receiver, String query, boolean reference) {
    }

    private static Set<String> questions() throws IOException {
        var result = new TreeSet<String>();
        for (String type : TYPES) {
            try (var input = WorldReaderInventoryTest.class.getResourceAsStream("/" + type + ".class")) {
                if (input == null) {
                    throw new IOException("missing mapped Minecraft type " + type);
                }
                new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public MethodVisitor visitMethod(int flags, String name, String desc, String signature,
                            String[] exceptions) {
                        if ((flags & (Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNTHETIC)) == Opcodes.ACC_PUBLIC
                                && !name.startsWith("<")) {
                            result.add(name + desc);
                        }
                        return null;
                    }
                }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            }
        }
        return result;
    }

    private static Map<String, String> planned() throws IOException {
        var answers = new TreeMap<String, String>();
        var lines = Files.readAllLines(INVENTORY.resolve("world-questions.tsv"));
        var allowed = Set.of("raw", "not-spatial", "ship-aware", "ship-blocks");
        for (String line : lines.subList(1, lines.size())) {
            var fields = line.split("\t", -1);
            if (fields.length != 4 || !allowed.contains(fields[2]) || fields[3].isBlank()
                    || answers.put(fields[0] + fields[1], fields[2]) != null) {
                throw new IOException("invalid world question decision " + line);
            }
        }
        return answers;
    }

    private static final class Scan {
        private final Set<String> questions;
        private final Map<String, List<String>> parents = new HashMap<>();
        private final List<Call> calls = new ArrayList<>();

        Scan(Set<String> questions) {
            this.questions = questions;
        }

        void inspect(ClassReader type) {
            var supers = new ArrayList<>(List.of(type.getInterfaces()));
            if (type.getSuperName() != null) {
                supers.add(type.getSuperName());
            }
            parents.put(type.getClassName(), supers);
            type.accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int flags, String name, String desc, String signature,
                        String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int opcode, String receiver, String method, String descriptor,
                                boolean isInterface) {
                            recordCall(receiver, method, descriptor, false);
                        }

                        @Override
                        public void visitInvokeDynamicInsn(String invokedName, String invokedType, Handle bootstrap,
                                Object... arguments) {
                            // A bound reference such as this::getBlockState is a bootstrap argument.
                            // Lambda bodies compiled into separate methods already have their own call sites.
                            for (Object argument : arguments) {
                                if (argument instanceof Handle target && target.getTag() >= Opcodes.H_INVOKEVIRTUAL) {
                                    recordCall(target.getOwner(), target.getName(), target.getDesc(), true);
                                }
                            }
                        }

                        private void recordCall(String owner, String method, String descriptor, boolean reference) {
                            String query = method + descriptor;
                            if (questions.contains(query)) {
                                calls.add(new Call(type.getClassName() + "." + name + desc, owner, query, reference));
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }

        void inspect(JarFile jar) throws IOException {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.getName().endsWith(".class")) {
                    try (var in = jar.getInputStream(entry)) {
                        inspect(new ClassReader(in));
                    }
                }
            }
        }

        // Follow the receiver's actual inheritance chain. An unrelated class can also declare tick()V.
        boolean world(String type) {
            if (TYPES.contains(type)) {
                return true;
            }
            for (String parent : parents.getOrDefault(type, List.of())) {
                if (world(parent)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static void inspectMinecraft(Scan scan) throws IOException {
        Set<String> visited = new LinkedHashSet<>();
        for (String type : List.of(SERVER, CLIENT)) {
            var source = WorldReaderInventoryTest.class.getResource("/" + type + ".class");
            if (source == null || !(source.openConnection() instanceof JarURLConnection jar)) {
                throw new IOException("expected a mapped Minecraft jar for " + type);
            }
            if (visited.add(jar.getJarFileURL().toExternalForm())) {
                jar.setUseCaches(false);
                try (var file = jar.getJarFile()) {
                    scan.inspect(file);
                }
            }
        }
    }

    @Test
    void aStreamMappingPositionsThroughAWorldMethodReferenceIsAReader() throws IOException {
        var scan = new Scan(questions());
        String getter = LEVEL + "BlockGetter";
        try (var input = WorldReaderInventoryTest.class.getResourceAsStream("/" + getter + ".class")) {
            scan.inspect(new ClassReader(input));
        }
        assertTrue(scan.calls.stream().anyMatch(call -> call.reader().startsWith(getter + ".getBlockStates(")
                && call.receiver().equals(getter) && call.query().startsWith("getBlockState(")),
                "getBlockStates reads blocks through a method reference");
    }

    private static List<String> differences(List<String> expected, List<String> actual) {
        var unseen = new TreeSet<>(actual);
        var retired = new TreeSet<>(expected);
        unseen.removeAll(new HashSet<>(expected));
        retired.removeAll(new HashSet<>(actual));
        var delta = new ArrayList<String>();
        unseen.forEach(row -> delta.add("unlisted\t" + row));
        retired.forEach(row -> delta.add("stale\t" + row));
        return delta;
    }

    @Test
    void reportCallerChangesEvenWhenEveryQuestionIsClassifiedAndTheTotalsMatch() {
        String query = "\tgetBlockState(Lnet/minecraft/core/BlockPos;)"
                + "Lnet/minecraft/world/level/block/state/BlockState;";
        String unchanged = "same()V" + query + "\tship-blocks";
        String removed = "old()V" + query + "\tship-blocks";
        String added = "new()V" + query + "\tship-blocks";
        assertEquals(List.of("unlisted\t" + added, "stale\t" + removed),
                differences(List.of(unchanged, removed), List.of(added, unchanged)));
        assertTrue(differences(List.of(removed, unchanged), List.of(unchanged, removed)).isEmpty());
    }

    @Test
    void reportTheReadersAndEveryMissingDecision() throws IOException {
        var questions = questions();
        var planned = planned();
        var scan = new Scan(questions);
        inspectMinecraft(scan);
        var readers = new TreeMap<String, Set<String>>();
        int sites = 0;
        int references = 0;
        for (var call : scan.calls) {
            if (scan.world(call.receiver())) {
                sites++;
                if (call.reference()) {
                    references++;
                }
                readers.computeIfAbsent(call.reader(), ignored -> new TreeSet<>()).add(call.query());
            }
        }
        assertFalse(readers.isEmpty(), "expected mapped world readers on the game test classpath");
        Files.createDirectories(REPORTS);
        var rows = new ArrayList<String>();
        rows.add("reader\tquery\tpolicy");
        for (var reader : readers.entrySet()) {
            for (String query : reader.getValue()) {
                rows.add(reader.getKey() + "\t" + query + "\t" + planned.getOrDefault(query, "unclassified"));
            }
        }
        Files.write(REPORTS.resolve("world-readers.tsv"), rows);
        var baseline = Files.readAllLines(INVENTORY.resolve("world-reader-calls.tsv"));
        var delta = differences(baseline, rows);
        Files.write(REPORTS.resolve("world-reader-changes.tsv"), delta);
        var missing = new TreeSet<>(questions);
        missing.removeAll(planned.keySet());
        var stale = new TreeSet<>(planned.keySet());
        stale.removeAll(questions);
        var report = List.of("classes " + scan.parents.size(), "world questions " + questions.size(),
                "call sites " + sites, "direct call sites " + (sites - references), "method references " + references,
                "reader methods " + readers.size(), "missing decisions " + missing,
                "stale decisions " + stale, "reader changes " + delta.size());
        Files.write(REPORTS.resolve("world-readers.txt"), report);
        report.forEach(System.out::println);
        delta.forEach(System.out::println);
    }
}
