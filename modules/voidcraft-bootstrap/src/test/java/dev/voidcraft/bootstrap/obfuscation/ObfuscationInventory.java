package dev.voidcraft.bootstrap.obfuscation;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.client.VoidcraftClientBootstrap;
import dev.voidcraft.application.automation.EngageAllAutomation;
import dev.voidcraft.bootstrap.VoidcraftBootstrap;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.tactical.FireResultProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.crew.CrewIdentities;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.helm.AutopilotView;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.inventory.AbstractContainerMenu;

/**
 * Works out, from the code itself, every Voidcraft class whose name the distributed jar cannot change (Issue #702,
 * ADR-0162), and writes it as ProGuard keep rules: {@code obfuscation/compatibility-inventory.pro}.
 *
 * <p>Six sources are read, none of them typed in by hand:
 * <ol>
 * <li>the entrypoints {@code fabric.mod.json} names, which Fabric Loader loads by name;
 * <li>every class each of the eight mixin configs names, which Mixin loads by name and Loom's refmap keys by name;
 * <li>every Voidcraft interface a mixin class implements: Mixin copies it onto a Minecraft or Valkyrien Skies class,
 * so its method names are called on a class ProGuard never sees as implementing it;
 * <li>every type {@code RecordCodec} reaches from the crew snapshot and identity marks, by RecordCodec's own rules:
 * sealed variants are written by their simple name, records rebuilt by component order and canonical constructor,
 * and {@code HelmIntent.handling} is matched by name for schemas before 3;
 * <li>every record {@code RecordJson} reaches from the projections {@code ReadTools} renders for Lumen, whose
 * component names become the JSON keys the model reads;
 * <li>every Voidcraft {@code Screen} and container menu, whose simple names the Bug Recorder writes into a recording
 * and matches again on replay.
 * </ol>
 *
 * <p>Run {@code ./gradlew writeObfuscationInventory} to rewrite the file; {@code ObfuscationInventoryTest} fails when
 * the committed file is not what this class writes.
 */
public final class ObfuscationInventory {

    /** The generated rules, relative to the repository root. */
    public static final Path INVENTORY = Path.of("obfuscation/compatibility-inventory.pro");

    static final Path MAIN_RESOURCES = Path.of("modules/voidcraft-bootstrap/src/main/resources");
    static final List<Path> RESOURCE_ROOTS = List.of(
            MAIN_RESOURCES,
            Path.of("modules/voidcraft-client/src/main/resources"),
            Path.of("modules/voidcraft-adapter-fabric-client/src/main/resources"),
            Path.of("modules/voidcraft-adapter-vs-client/src/main/resources"));

    /** The crew files' two frames (CrewCodec.encode and encodeIdentities). */
    static final List<Class<?>> RECORD_CODEC_ROOTS = List.of(CrewShipSnapshot.class, CrewIdentities.class);

    /**
     * The declared types of what ReadTools hands RecordJson: each tool renders one of these or a component of one,
     * which the walk reaches from here. {@code RecordJsonRootsTest} fails when a render call names another type.
     */
    static final List<Class<?>> RECORD_JSON_ROOTS = List.of(
            AutopilotView.class,
            BridgeReadoutProjection.class,
            EngageAllAutomation.View.class,
            FireResultProjection.class,
            ScienceProjection.class,
            ShipAlertProjection.class,
            ShipSystemsProjection.class,
            TacticalReadinessProjection.class);

    /**
     * Component types RecordJson renders but no static walk can follow, each with why it needs no rule. A new one
     * fails the test until it is understood and listed here.
     */
    static final Map<String, String> RECORD_JSON_OPEN_TYPES = Map.of();

    private ObfuscationInventory() {
    }

    /**
     * Writes the inventory to {@link #INVENTORY}.
     *
     * @param args unused
     * @throws IOException when the file cannot be written
     */
    public static void main(String[] args) throws IOException {
        Inventory inventory = compute();
        if (!inventory.problems().isEmpty()) {
            throw new IllegalStateException("the inventory has problems:\n  " + String.join("\n  ",
                    inventory.problems()));
        }
        Files.writeString(INVENTORY, inventory.render(), StandardCharsets.UTF_8);
        System.out.println("wrote " + INVENTORY + " (" + inventory.keptClassCount() + " classes)");
    }

    /**
     * What the code says must be kept, and anything that stops the inventory being trusted.
     *
     * @param sections each section's title and its rules, in order
     * @param problems what is wrong; empty when the inventory is complete
     */
    record Inventory(Map<String, List<String>> sections, List<String> problems) {

        int keptClassCount() {
            return sections.values().stream().mapToInt(List::size).sum();
        }

        String render() {
            StringBuilder out = new StringBuilder();
            out.append("# GENERATED by ObfuscationInventory (Issue #702, ADR-0162). Do not edit by hand.\n");
            out.append("# Regenerate with ./gradlew writeObfuscationInventory; ObfuscationInventoryTest fails\n");
            out.append("# when this file is not what the code requires. obfuscation/voidcraft.pro holds the\n");
            out.append("# posture, attributes and the rules that are not derived from a class list.\n");
            sections.forEach((title, rules) -> {
                out.append('\n');
                for (String line : title.split("\n")) {
                    out.append("# ").append(line).append('\n');
                }
                rules.forEach(rule -> out.append(rule).append('\n'));
            });
            return out.toString();
        }
    }

    /**
     * Reads the code and returns the inventory.
     *
     * @return the inventory
     */
    static Inventory compute() {
        List<String> problems = new ArrayList<>();
        Map<String, List<String>> sections = new LinkedHashMap<>();

        JsonObject mod = json(MAIN_RESOURCES.resolve("fabric.mod.json"));

        TreeSet<String> entrypoints = new TreeSet<>();
        for (Map.Entry<String, JsonElement> side : mod.getAsJsonObject("entrypoints").entrySet()) {
            side.getValue().getAsJsonArray().forEach(each -> entrypoints.add(each.isJsonObject()
                    ? each.getAsJsonObject().get("value").getAsString() : each.getAsString()));
        }
        for (Class<?> expected : List.of(VoidcraftBootstrap.class, VoidcraftClientBootstrap.class)) {
            if (!entrypoints.contains(expected.getName())) {
                problems.add("fabric.mod.json no longer names " + expected.getName());
            }
        }
        sections.put("1. Fabric entrypoints named in fabric.mod.json (Loader loads them by name).",
                entrypoints.stream().map(name -> keep(name, false)).toList());

        TreeMap<String, String> mixinClasses = new TreeMap<>();
        List<String> configs = new ArrayList<>();
        for (JsonElement entry : mod.getAsJsonArray("mixins")) {
            configs.add(entry.isJsonObject() ? entry.getAsJsonObject().get("config").getAsString()
                    : entry.getAsString());
        }
        Set<String> onDisk = new TreeSet<>();
        for (Path root : RESOURCE_ROOTS) {
            try (Stream<Path> files = Files.list(root)) {
                files.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".mixins.json"))
                        .forEach(onDisk::add);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
        if (!onDisk.equals(new TreeSet<>(configs))) {
            problems.add("mixin configs on disk " + onDisk + " are not the ones fabric.mod.json names " + configs);
        }
        for (String config : configs) {
            JsonObject body = json(resource(config));
            if (body.has("plugin")) {
                mixinClasses.put(body.get("plugin").getAsString(), config + " (config plugin)");
            }
            if (body.has("refmap")) {
                problems.add(config + " names a refmap by hand; the inventory assumes Loom stamps it");
            }
            String pkg = body.get("package").getAsString();
            for (String list : List.of("mixins", "client", "server")) {
                if (body.has(list)) {
                    body.getAsJsonArray(list).forEach(name -> mixinClasses.put(pkg + "." + name.getAsString(),
                            config));
                }
            }
        }
        for (String sourceMixin : mixinsInSource(problems)) {
            if (!mixinClasses.containsKey(sourceMixin)) {
                problems.add(sourceMixin + " carries @Mixin but no mixin config names it");
            }
        }
        List<String> mixinRules = new ArrayList<>();
        mixinClasses.forEach((name, config) -> mixinRules.add(keep(name, false) + "  # " + config));
        sections.put("2. " + configs.size() + " mixin configs, " + mixinClasses.size()
                + " classes: Mixin loads each by name and Loom's refmap is keyed by it.", mixinRules);

        TreeSet<String> ducks = new TreeSet<>();
        for (String name : mixinClasses.keySet()) {
            Class<?> mixin = load(name, problems);
            if (mixin == null) {
                continue;
            }
            for (Class<?> implemented : mixin.getInterfaces()) {
                if (implemented.getName().startsWith("dev.voidcraft.") && !mixinClasses.containsKey(
                        implemented.getName())) {
                    ducks.add(implemented.getName());
                }
            }
            if (mixin.getSuperclass() != null && mixin.getSuperclass().getName().startsWith("dev.voidcraft.")) {
                problems.add(name + " extends a Voidcraft class, which the inventory does not handle");
            }
        }
        sections.put("3. Voidcraft interfaces a mixin copies onto a Minecraft or Valkyrien Skies class.",
                ducks.stream().map(name -> keep(name, false)).toList());

        TreeSet<String> crew = new TreeSet<>();
        for (Class<?> root : RECORD_CODEC_ROOTS) {
            walkRecordCodec(root, crew, problems);
        }
        sections.put("4. RecordCodec's crew graph from CrewShipSnapshot and CrewIdentities: sealed variants are\n"
                + "written by simple name, records rebuilt by component order through the canonical constructor,\n"
                + "and HelmIntent.handling is matched by name for crew schemas 1 and 2.",
                crew.stream().map(name -> keep(name, false)).toList());

        TreeSet<String> rendered = new TreeSet<>();
        TreeSet<String> seen = new TreeSet<>();
        for (Class<?> root : RECORD_JSON_ROOTS) {
            walkRecordJson(root, rendered, seen, problems);
        }
        rendered.removeAll(crew);
        sections.put("5. Records RecordJson renders for Lumen from ReadTools' projections: their component names are\n"
                + "the JSON keys. Class names may change; member names may not.",
                rendered.stream().map(name -> "-keepclassmembernames class " + name + " { <fields>; <methods>; }")
                        .toList());

        TreeSet<String> screens = new TreeSet<>();
        for (String name : compiledVoidcraftClasses(problems)) {
            Class<?> type = load(name, problems);
            if (type != null && !type.isInterface() && (Screen.class.isAssignableFrom(type)
                    || AbstractContainerMenu.class.isAssignableFrom(type))) {
                screens.add(name);
            }
        }
        sections.put("6. Voidcraft screens and container menus: the Bug Recorder records their simple names and\n"
                + "replay matches them, including against a recording made on an unprotected build.",
                screens.stream().map(name -> "-keepnames class " + name).toList());

        return new Inventory(sections, problems);
    }

    private static String keep(String name, boolean namesOnly) {
        return (namesOnly ? "-keepnames class " : "-keep class ") + name + " { *; }";
    }

    private static void walkRecordCodec(Type type, Set<String> kept, List<String> problems) {
        Class<?> raw = raw(type);
        if (raw == null) {
            problems.add("RecordCodec reaches " + type.getTypeName() + ", which has no concrete class");
            return;
        }
        if (raw.isPrimitive() || raw.getName().startsWith("java.")) {
            if (type instanceof ParameterizedType parameterized) {
                for (Type argument : parameterized.getActualTypeArguments()) {
                    walkRecordCodec(argument, kept, problems);
                }
            } else if (raw == List.class || raw == Set.class || raw == Optional.class) {
                problems.add("RecordCodec reaches a raw " + raw.getName());
            }
            return;
        }
        if (!kept.add(raw.getName())) {
            return;
        }
        if (raw.isEnum()) {
            return;
        }
        if (raw.isRecord()) {
            for (RecordComponent component : raw.getRecordComponents()) {
                walkRecordCodec(component.getGenericType(), kept, problems);
            }
            return;
        }
        if (raw.isSealed()) {
            for (Class<?> permitted : raw.getPermittedSubclasses()) {
                walkRecordCodec(permitted, kept, problems);
            }
            return;
        }
        problems.add("RecordCodec reaches " + raw.getName() + ", which is not a record, sealed type or enum");
    }

    private static void walkRecordJson(Type type, Set<String> records, Set<String> seen, List<String> problems) {
        if (type instanceof GenericArrayType array) {
            walkRecordJson(array.getGenericComponentType(), records, seen, problems);
            return;
        }
        if (type instanceof WildcardType || type instanceof TypeVariable<?>) {
            open(type.getTypeName(), "a type variable or wildcard", problems);
            return;
        }
        if (type instanceof ParameterizedType parameterized) {
            walkRecordJson(parameterized.getRawType(), records, seen, problems);
            for (Type argument : parameterized.getActualTypeArguments()) {
                walkRecordJson(argument, records, seen, problems);
            }
            return;
        }
        Class<?> raw = (Class<?>) type;
        if (raw.isArray()) {
            walkRecordJson(raw.getComponentType(), records, seen, problems);
            return;
        }
        if (!seen.add(raw.getName())) {
            return;
        }
        if (raw.isPrimitive() || raw.isEnum() || raw == String.class || Number.class.isAssignableFrom(raw)
                || raw == Boolean.class || raw == Character.class || raw == OptionalInt.class
                || raw == OptionalLong.class || raw == OptionalDouble.class) {
            return;
        }
        if (raw.getName().startsWith("java.")) {
            if (raw == Object.class) {
                open(raw.getName(), "Object", problems);
            }
            return;
        }
        if (raw.isRecord()) {
            records.add(raw.getName());
            for (RecordComponent component : raw.getRecordComponents()) {
                walkRecordJson(component.getGenericType(), records, seen, problems);
            }
            return;
        }
        if (raw.isSealed()) {
            for (Class<?> permitted : raw.getPermittedSubclasses()) {
                walkRecordJson(permitted, records, seen, problems);
            }
            return;
        }
        if (raw.isInterface() || Modifier.isAbstract(raw.getModifiers())) {
            open(raw.getName(), "an open interface or abstract class", problems);
        }
        // A concrete class that is not a record is rendered by toString(), which names no member.
    }

    private static void open(String name, String what, List<String> problems) {
        if (!RECORD_JSON_OPEN_TYPES.containsKey(name)) {
            problems.add("RecordJson reaches " + name + " (" + what + "): its runtime records cannot be listed; "
                    + "follow it by hand and add it to RECORD_JSON_OPEN_TYPES with the reason");
        }
    }

    private static Class<?> raw(Type type) {
        if (type instanceof Class<?> raw) {
            return raw;
        }
        if (type instanceof ParameterizedType parameterized && parameterized.getRawType() instanceof Class<?> raw) {
            return raw;
        }
        return null;
    }

    private static final Pattern MIXIN = Pattern.compile("^@Mixin\\b", Pattern.MULTILINE);
    private static final Pattern PACKAGE = Pattern.compile("^package ([\\w.]+);", Pattern.MULTILINE);

    private static Set<String> mixinsInSource(List<String> problems) {
        Set<String> found = new TreeSet<>();
        try (Stream<Path> modules = Files.list(Path.of("modules"))) {
            for (Path module : modules.toList()) {
                Path sources = module.resolve("src/main/java");
                if (!Files.isDirectory(sources)) {
                    continue;
                }
                try (Stream<Path> files = Files.walk(sources)) {
                    for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                        String text = Files.readString(file);
                        if (MIXIN.matcher(text).find()) {
                            var pkg = PACKAGE.matcher(text);
                            if (!pkg.find()) {
                                problems.add(file + " has no package line");
                                continue;
                            }
                            String simple = file.getFileName().toString().replace(".java", "");
                            found.add(pkg.group(1) + "." + simple);
                        }
                    }
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return found;
    }

    private static Set<String> compiledVoidcraftClasses(List<String> problems) {
        Set<String> names = new TreeSet<>();
        for (Class<?> anchor : List.of(VoidcraftBootstrap.class, VoidcraftClientBootstrap.class)) {
            Path root;
            try {
                root = Path.of(anchor.getProtectionDomain().getCodeSource().getLocation().toURI());
            } catch (URISyntaxException failure) {
                throw new IllegalStateException(failure);
            }
            if (!Files.isDirectory(root)) {
                problems.add(anchor.getName() + " was not loaded from a class directory but " + root);
                continue;
            }
            try (Stream<Path> files = Files.walk(root)) {
                files.filter(path -> path.toString().endsWith(".class"))
                        .map(path -> root.relativize(path).toString().replace('/', '.').replace('\\', '.'))
                        .map(name -> name.substring(0, name.length() - ".class".length()))
                        .filter(name -> name.startsWith("dev.voidcraft.") && !name.endsWith("package-info")
                                && !name.endsWith("module-info"))
                        .forEach(names::add);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
        return names;
    }

    private static Class<?> load(String name, List<String> problems) {
        try {
            return Class.forName(name, false, ObfuscationInventory.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError failure) {
            problems.add("cannot load " + name + ": " + failure);
            return null;
        }
    }

    private static Path resource(String name) {
        return RESOURCE_ROOTS.stream().map(root -> root.resolve(name)).filter(Files::exists).findFirst()
                .orElseThrow(() -> new IllegalStateException("no resource root holds " + name));
    }

    private static JsonObject json(Path path) {
        try {
            return JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
