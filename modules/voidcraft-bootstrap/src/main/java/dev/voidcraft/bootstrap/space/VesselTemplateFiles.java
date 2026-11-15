package dev.voidcraft.bootstrap.space;

import dev.voidcraft.bootstrap.config.StrictJson;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reads the templates a vessel declaration names, strictly (ADR-0111 D2, D9).
 *
 * <p>A template is read only if a declaration names it. The operator's copy,
 * {@code <content directory>/vessels/<namespace>/<path>.json}, wins over the jar's,
 * {@code /data/<namespace>/space/vessels/<path>.json}; a key whose path is not {@code [a-z0-9_]+(/[a-z0-9_]+)*}
 * is refused <i>before any file is opened</i>, so a key cannot climb out of the directory.
 *
 * <p>A file that is not acceptable is refused whole with one line that names it and the reason, and the declarations
 * that name it are dropped; nothing here ever throws to its caller, and nothing it reads is trusted before it has been
 * checked against the bounds, the volume of every operation included.
 */
final class VesselTemplateFiles {

    /** The largest template file accepted, in bytes. */
    static final int MAX_FILE_BYTES = 1 << 20;

    /** The most operations in one template. */
    static final int MAX_OPS = 4_096;

    /** The most cells all operations together may cover, so no combination of fills can cost a million cells. */
    static final long MAX_OP_VOLUME_SUM = 100_000L;

    private static final Pattern PATH = Pattern.compile("[a-z0-9_]+(/[a-z0-9_]+)*");
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]+");
    private static final Pattern PALETTE_KEY = Pattern.compile("[a-z0-9_]{1,16}");
    private static final Pattern BLOCK_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private VesselTemplateFiles() {
    }

    /** One template file refused, with the reason in one line. */
    static final class TemplateRefusal extends Exception {

        private static final long serialVersionUID = 1L;

        TemplateRefusal(String reason) {
            super(reason);
        }
    }

    /**
     * What attaching templates to content produced.
     *
     * @param contents the content with every readable template attached and every declaration that names an
     *     unreadable one dropped
     * @param errors one line per refusal, naming the declaration and the template and why
     * @param dropped how many declarations were dropped
     */
    record Attached(ContentContents contents, List<String> errors, int dropped) {

        Attached {
            Objects.requireNonNull(contents, "contents");
            errors = List.copyOf(errors);
        }
    }

    /**
     * Reads the template of every declaration that spawns, once per distinct key.
     *
     * @param contents parsed content, whose vessels may carry a spawn
     * @param contentDirectory the world's {@code voidcraft} directory, where an operator's templates live
     * @return the content with its templates, and what was dropped
     */
    static Attached attach(ContentContents contents, Path contentDirectory) {
        return attach(contents, contentDirectory, new LinkedHashMap<>());
    }

    /**
     * Reads the template of every declaration that spawns, once per distinct key, reusing what an earlier call read.
     *
     * @param contents parsed content, whose vessels may carry a spawn
     * @param contentDirectory the world's {@code voidcraft} directory, where an operator's templates live
     * @param read the templates already read by key (an unreadable one is empty), added to as more are read; a
     *     refusal is reported by the call that read the file, so the call that reports to the operator goes first
     * @return the content with its templates, and what was dropped
     */
    static Attached attach(ContentContents contents, Path contentDirectory,
            Map<CelestialKey, Optional<VesselTemplate>> read) {
        Objects.requireNonNull(contents, "contents");
        Objects.requireNonNull(contentDirectory, "contentDirectory");
        Objects.requireNonNull(read, "read");
        int maxBlocks = contents.limits().maxVesselBlocks();
        List<String> errors = new ArrayList<>();
        List<VesselDeclaration> kept = new ArrayList<>();
        int dropped = 0;
        for (VesselDeclaration vessel : contents.vessels()) {
            if (vessel.spawn().isEmpty()) {
                kept.add(vessel);
                continue;
            }
            CelestialKey templateKey = vessel.spawn().get().template();
            Optional<VesselTemplate> template = read.get(templateKey);
            if (template == null) {
                try {
                    template = Optional.of(readOne(templateKey, contentDirectory, maxBlocks));
                } catch (TemplateRefusal refused) {
                    template = Optional.empty();
                    errors.add("template " + templateKey + " was refused: " + refused.getMessage());
                }
                read.put(templateKey, template);
            }
            if (template.isEmpty()) {
                dropped++;
                errors.add("vessel " + vessel.key() + " was dropped: its template " + templateKey
                        + " cannot be used");
            } else {
                kept.add(vessel);
            }
        }
        List<VesselTemplate> templates = read.values().stream().flatMap(Optional::stream).toList();
        ContentContents attached = new ContentContents(contents.systems(), contents.bodies(), contents.appearances(),
                contents.types(), contents.regions(), contents.distributions(), contents.curated(), contents.tuning(),
                contents.limits(), kept, templates, contents.looks());
        return new Attached(attached, errors.stream().map(LogText::safe).toList(), dropped);
    }

    /**
     * Finds and reads one template: the operator's file first, then the jar's.
     *
     * @param key the template's key
     * @param contentDirectory the world's {@code voidcraft} directory
     * @param maxBlocks the most blocks a template may place
     * @return the template
     * @throws TemplateRefusal when the key is not acceptable, no file holds it, or the file is refused
     */
    static VesselTemplate readOne(CelestialKey key, Path contentDirectory, int maxBlocks) throws TemplateRefusal {
        if (!NAMESPACE.matcher(key.namespace()).matches() || !PATH.matcher(key.path()).matches()) {
            throw new TemplateRefusal("the key " + key + " is not one a template can be filed under: the path is "
                    + "[a-z0-9_]+(/[a-z0-9_]+)*");
        }
        Path operator = contentDirectory.resolve("vessels").resolve(key.namespace())
                .resolve(key.path() + ".json").normalize();
        Path root = contentDirectory.resolve("vessels").normalize();
        if (!operator.startsWith(root)) {
            throw new TemplateRefusal("the key " + key + " leads out of the template directory");
        }
        String text;
        String where;
        try {
            if (Files.isRegularFile(operator)) {
                where = operator.toString();
                long size = Files.size(operator);
                if (size > MAX_FILE_BYTES) {
                    throw new TemplateRefusal(where + " is " + size + " bytes, over the limit of " + MAX_FILE_BYTES);
                }
                text = decode(Files.readAllBytes(operator), where);
            } else {
                where = "the jar's " + key;
                byte[] bytes = jarBytes(key);
                if (bytes == null) {
                    throw new TemplateRefusal("no file holds it: neither " + operator + " nor the jar has it");
                }
                text = decode(bytes, where);
            }
        } catch (IOException unreadable) {
            throw new TemplateRefusal("cannot be read: " + unreadable.getMessage());
        }
        try {
            return parse(text, key, maxBlocks);
        } catch (TemplateRefusal refused) {
            throw new TemplateRefusal(where + ": " + refused.getMessage());
        }
    }

    private static byte[] jarBytes(CelestialKey key) throws IOException {
        String resource = "/data/" + key.namespace() + "/space/vessels/" + key.path() + ".json";
        try (InputStream in = VesselTemplateFiles.class.getResourceAsStream(resource)) {
            if (in == null) {
                return null;
            }
            byte[] bytes = in.readNBytes(MAX_FILE_BYTES + 1);
            if (bytes.length > MAX_FILE_BYTES) {
                throw new IOException(resource + " is over the limit of " + MAX_FILE_BYTES + " bytes");
            }
            return bytes;
        }
    }

    private static String decode(byte[] bytes, String where) throws TemplateRefusal {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(java.nio.ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException notUtf8) {
            throw new TemplateRefusal(where + " is not UTF-8 text");
        }
    }

    /**
     * Reads a template's text.
     *
     * @param text the file's text
     * @param key the key it is filed under, which its {@code id} must equal
     * @param maxBlocks the most blocks it may place
     * @return the template
     * @throws TemplateRefusal with the one-line reason when it is not acceptable
     */
    static VesselTemplate parse(String text, CelestialKey key, int maxBlocks) throws TemplateRefusal {
        Object parsed;
        try {
            parsed = StrictJson.parse(text);
        } catch (StrictJson.FormatException malformed) {
            throw new TemplateRefusal("not acceptable JSON: " + malformed.getMessage());
        }
        Map<String, Object> root = object(parsed, "a template is one JSON object");
        for (String name : root.keySet()) {
            if (!Set.of("schema", "id", "title", "palette", "ops").contains(name)) {
                throw new TemplateRefusal("unknown key \"" + name + "\"");
            }
        }
        if (!Long.valueOf(1).equals(root.get("schema"))) {
            throw new TemplateRefusal("schema must be 1, got " + root.get("schema"));
        }
        if (!key.toString().equals(root.get("id"))) {
            throw new TemplateRefusal("id " + root.get("id") + " is not the key it is filed under, " + key);
        }
        String title = "";
        if (root.containsKey("title")) {
            if (!(root.get("title") instanceof String given) || given.length() > VesselTemplate.MAX_TITLE_CHARS) {
                throw new TemplateRefusal("title must be a string of at most " + VesselTemplate.MAX_TITLE_CHARS
                        + " characters");
            }
            title = given;
        }
        Map<String, VesselTemplate.Block> palette = readPalette(root.get("palette"));
        if (!(root.get("ops") instanceof List<?> ops) || ops.isEmpty() || ops.size() > MAX_OPS) {
            throw new TemplateRefusal("ops must be an array of 1 to " + MAX_OPS + " operations");
        }
        Map<BlockCell, VesselTemplate.Block> cells = new LinkedHashMap<>();
        Set<BlockCell> removedPlate = new LinkedHashSet<>();
        Set<String> used = new HashSet<>();
        long volumeSum = 0;
        int index = 0;
        for (Object raw : ops) {
            Map<String, Object> op = object(raw, "op " + index + " must be an object");
            Object kind = op.get("op");
            BlockCell low;
            BlockCell high;
            if ("set".equals(kind)) {
                requireKeys(index, op, "op", "at", "with");
                low = cell(index, op.get("at"));
                high = low;
            } else if ("fill".equals(kind)) {
                requireKeys(index, op, "op", "from", "to", "with");
                low = cell(index, op.get("from"));
                high = cell(index, op.get("to"));
            } else if ("remove".equals(kind)) {
                requireKeys(index, op, "op", "from", "to");
                low = cell(index, op.get("from"));
                high = cell(index, op.get("to"));
            } else {
                throw new TemplateRefusal("op " + index + " is \"" + kind + "\"; expected set, fill or remove");
            }
            BlockCell min = new BlockCell(Math.min(low.x(), high.x()), Math.min(low.y(), high.y()),
                    Math.min(low.z(), high.z()));
            BlockCell max = new BlockCell(Math.max(low.x(), high.x()), Math.max(low.y(), high.y()),
                    Math.max(low.z(), high.z()));
            long volume = (long) (max.x() - min.x() + 1) * (max.y() - min.y() + 1) * (max.z() - min.z() + 1);
            volumeSum += volume;
            if (volume > maxBlocks || volumeSum > MAX_OP_VOLUME_SUM) {
                throw new TemplateRefusal("op " + index + " covers " + volume + " cells; one operation may cover at "
                        + "most " + maxBlocks + " and the operations together at most " + MAX_OP_VOLUME_SUM);
            }
            VesselTemplate.Block placement = null;
            if (!"remove".equals(kind)) {
                Object with = op.get("with");
                placement = with instanceof String name ? palette.get(name) : null;
                if (placement == null) {
                    throw new TemplateRefusal("op " + index + " uses palette entry \"" + with
                            + "\", which is not declared");
                }
                used.add((String) with);
            }
            for (int x = min.x(); x <= max.x(); x++) {
                for (int y = min.y(); y <= max.y(); y++) {
                    for (int z = min.z(); z <= max.z(); z++) {
                        BlockCell at = new BlockCell(x, y, z);
                        if (placement == null) {
                            cells.remove(at);
                            if (VesselTemplate.isPlateCell(at)) {
                                removedPlate.add(at);
                            }
                        } else {
                            cells.put(at, new VesselTemplate.Block(at, placement.type(), placement.facing()));
                            removedPlate.remove(at);
                        }
                    }
                }
            }
            index++;
        }
        for (String name : palette.keySet()) {
            if (!used.contains(name)) {
                throw new TemplateRefusal("palette entry \"" + name + "\" is declared and never used");
            }
        }
        if (cells.isEmpty()) {
            throw new TemplateRefusal("the operations leave no block");
        }
        if (cells.size() > maxBlocks) {
            throw new TemplateRefusal("the template places " + cells.size() + " blocks; at most " + maxBlocks);
        }
        try {
            return new VesselTemplate(key, title, cells.values(), removedPlate);
        } catch (IllegalArgumentException invalid) {
            throw new TemplateRefusal(invalid.getMessage());
        }
    }

    private static Map<String, VesselTemplate.Block> readPalette(Object raw) throws TemplateRefusal {
        if (!(raw instanceof Map<?, ?> entries) || entries.isEmpty() || entries.size() > 64) {
            throw new TemplateRefusal("palette must be an object of 1 to 64 entries");
        }
        Map<String, VesselTemplate.Block> palette = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : entries.entrySet()) {
            String name = (String) entry.getKey();
            if (!PALETTE_KEY.matcher(name).matches()) {
                throw new TemplateRefusal("palette key \"" + name + "\" is not 1 to 16 of a-z, 0-9, _");
            }
            Map<String, Object> value = object(entry.getValue(), "palette \"" + name + "\" must be an object");
            for (String field : value.keySet()) {
                if (!Set.of("block", "facing").contains(field)) {
                    throw new TemplateRefusal("palette \"" + name + "\" has unknown key \"" + field + "\"");
                }
            }
            if (!(value.get("block") instanceof String block) || !BLOCK_ID.matcher(block).matches()) {
                throw new TemplateRefusal("palette \"" + name + "\" needs a block of the form namespace:path");
            }
            if (block.equals("minecraft:air")) {
                throw new TemplateRefusal("palette \"" + name + "\" is air; use a remove operation to empty a cell");
            }
            Optional<BlockFacing> facing = Optional.empty();
            if (value.containsKey("facing")) {
                try {
                    facing = Optional.of(BlockFacing.valueOf(String.valueOf(value.get("facing"))
                            .toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException unknown) {
                    throw new TemplateRefusal("palette \"" + name + "\" has facing " + value.get("facing")
                            + "; expected north, south, east, west, up or down");
                }
            }
            String[] parts = block.split(":", 2);
            palette.put(name, new VesselTemplate.Block(new BlockCell(0, 0, 0), new BlockTypeId(parts[0], parts[1]),
                    facing));
        }
        return palette;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object raw, String refusal) throws TemplateRefusal {
        if (!(raw instanceof Map<?, ?> map)) {
            throw new TemplateRefusal(refusal);
        }
        return (Map<String, Object>) map;
    }

    private static void requireKeys(int index, Map<String, Object> op, String... allowed) throws TemplateRefusal {
        Set<String> ok = Set.of(allowed);
        for (String name : op.keySet()) {
            if (!ok.contains(name)) {
                throw new TemplateRefusal("op " + index + " has unknown key \"" + name + "\"");
            }
        }
        for (String name : allowed) {
            if (!op.containsKey(name)) {
                throw new TemplateRefusal("op " + index + " is missing \"" + name + "\"");
            }
        }
    }

    private static BlockCell cell(int index, Object raw) throws TemplateRefusal {
        if (!(raw instanceof List<?> list) || list.size() != 3 || !list.stream().allMatch(Long.class::isInstance)) {
            throw new TemplateRefusal("op " + index + " has a coordinate that is not three integers");
        }
        long x = (Long) list.get(0);
        long y = (Long) list.get(1);
        long z = (Long) list.get(2);
        // Compared, not Math.abs'd: abs of Long.MIN_VALUE is negative, and would pass for a cell of 0 once narrowed.
        if (x < -VesselTemplate.HALF_EXTENT || x > VesselTemplate.HALF_EXTENT || z < -VesselTemplate.HALF_EXTENT
                || z > VesselTemplate.HALF_EXTENT || y < VesselTemplate.MIN_Y || y > VesselTemplate.MAX_Y) {
            throw new TemplateRefusal("op " + index + " has a cell (" + x + ", " + y + ", " + z
                    + ") outside x and z within " + VesselTemplate.HALF_EXTENT + " and y " + VesselTemplate.MIN_Y
                    + ".." + VesselTemplate.MAX_Y + " of the plate centre");
        }
        return new BlockCell((int) x, (int) y, (int) z);
    }
}
