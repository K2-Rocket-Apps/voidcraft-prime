package dev.voidcraft.client.graphics;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Objects;

/** Selected mode, last named choice, and immutable profile, stored locally in schema version 1. */
public record GraphicsSettings(GraphicsPreset selected, GraphicsPreset lastNamed, GraphicsProfile profile,
        boolean legacyShieldEffects, TerrainLodSettings terrainLod) {
    /** Source-compatible constructor for callers that use the new default plasma visual mode. */
    public GraphicsSettings(GraphicsPreset selected, GraphicsPreset lastNamed, GraphicsProfile profile) {
        this(selected, lastNamed, profile, false);
    }
    public GraphicsSettings(GraphicsPreset selected, GraphicsPreset lastNamed, GraphicsProfile profile,
            boolean legacyShieldEffects) {
        this(selected, lastNamed, profile, legacyShieldEffects, TerrainLodSettings.defaults());
    }

    private static final int VERSION = 1;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public GraphicsSettings {
        Objects.requireNonNull(selected);
        Objects.requireNonNull(lastNamed);
        Objects.requireNonNull(profile);
        Objects.requireNonNull(terrainLod);
        if (lastNamed == GraphicsPreset.CUSTOM || (selected != GraphicsPreset.CUSTOM
                && (selected != lastNamed || !profile.equals(selected.profile())))) {
            throw new IllegalArgumentException("inconsistent preset");
        }
    }

    public static GraphicsSettings defaults() { return forPreset(GraphicsPreset.MEDIUM); }

    public static GraphicsSettings forPreset(GraphicsPreset preset) {
        if (preset == GraphicsPreset.CUSTOM) {
            throw new IllegalArgumentException("custom needs existing values");
        }
        return new GraphicsSettings(preset, preset, preset.profile());
    }

    public GraphicsSettings asCustom() {
        return new GraphicsSettings(GraphicsPreset.CUSTOM, lastNamed, profile, legacyShieldEffects, terrainLod);
    }

    public GraphicsSettings withMotes(boolean value) {
        return new GraphicsSettings(GraphicsPreset.CUSTOM, lastNamed,
                profile.withMotes(value), legacyShieldEffects, terrainLod);
    }

    public GraphicsSettings withViewscreenCap(int width, int height) {
        return new GraphicsSettings(GraphicsPreset.CUSTOM, lastNamed,
                profile.withViewscreenCap(width, height), legacyShieldEffects, terrainLod);
    }

    public GraphicsSettings withTargets(GraphicsTargets value) {
        return new GraphicsSettings(GraphicsPreset.CUSTOM, lastNamed,
                profile.withTargets(value), legacyShieldEffects, terrainLod);
    }

    public GraphicsSettings withWorkSharePercent(int value) {
        return new GraphicsSettings(GraphicsPreset.CUSTOM, lastNamed,
                profile.withWorkSharePercent(value), legacyShieldEffects, terrainLod);
    }

    public GraphicsSettings withSunlight(boolean value) {
        return new GraphicsSettings(GraphicsPreset.CUSTOM, lastNamed,
                profile.withSunlight(value), legacyShieldEffects, terrainLod);
    }

    /** Local-only visual preference, independent of the graphics quality preset or server simulation. */
    public GraphicsSettings withLegacyShieldEffects(boolean legacy) {
        return new GraphicsSettings(selected, lastNamed, profile, legacy, terrainLod);
    }

    public GraphicsSettings withTerrainLod(TerrainLodSettings settings) {
        return new GraphicsSettings(selected, lastNamed, profile, legacyShieldEffects, settings);
    }

    public static GraphicsSettings load(Path path) {
        if (!Files.isRegularFile(path)) {
            return defaults();
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            if (integer(root, "schemaVersion") != VERSION) {
                return defaults();
            }
            GraphicsPreset selected = GraphicsPreset.fromId(string(root, "selected")).orElseThrow();
            GraphicsPreset last = GraphicsPreset.fromId(string(root, "lastNamed")).orElseThrow();
            JsonObject p = root.getAsJsonObject("profile");
            GraphicsTargets targets = last.profile().targets();
            if (p.has("targets")) {
                JsonObject t = p.getAsJsonObject("targets");
                targets = new GraphicsTargets(integer(t, "coveragePercent"), integer(t, "hologramPixelsPerMetre"),
                        integer(t, "impactSequences"), integer(t, "trailPoints"), integer(t, "shieldEffects"),
                        integer(t, "hullSparksPerTick"));
            }
            GraphicsProfile profile = new GraphicsProfile(integer(p, "viewscreenWidth"),
                    integer(p, "viewscreenHeight"), bool(p, "motes"),
                    bool(p, "sunlight"), integer(p, "workSharePercent"), targets);
            return new GraphicsSettings(selected, last, profile,
                    root.has("legacyShieldEffects") && bool(root, "legacyShieldEffects"), readTerrainLod(root));
        } catch (IOException | RuntimeException badFile) {
            return defaults();
        }
    }

    private static TerrainLodSettings readTerrainLod(JsonObject root) {
        if (!root.has("terrainLod")) {
            return TerrainLodSettings.defaults();
        }
        try {
            JsonObject lod = root.getAsJsonObject("terrainLod");
            return new TerrainLodSettings(integer(lod, "chunks"), integer(lod, "gpuMiB"),
                    integer(lod, "uploadsPerFrame"), integer(lod, "pendingMeshes"), integer(lod, "drawsPerFrame"),
                    lod.has("samplingDutyPercent") ? integer(lod, "samplingDutyPercent")
                            : TerrainLodSettings.DEFAULT_SAMPLING_DUTY,
                    lod.has("targetFps") ? integer(lod, "targetFps") : 0);
        } catch (RuntimeException malformed) {
            return TerrainLodSettings.defaults();
        }
    }

    private static JsonPrimitive primitive(JsonObject object, String key) {
        return object.get(key).getAsJsonPrimitive();
    }

    private static int integer(JsonObject object, String key) {
        JsonPrimitive value = primitive(object, key);
        if (!value.isNumber()) {
            throw new IllegalArgumentException("expected number: " + key);
        }
        return value.getAsBigDecimal().intValueExact();
    }

    private static String string(JsonObject object, String key) {
        JsonPrimitive value = primitive(object, key);
        if (!value.isString()) {
            throw new IllegalArgumentException("expected string: " + key);
        }
        return value.getAsString();
    }

    private static boolean bool(JsonObject object, String key) {
        JsonPrimitive value = primitive(object, key);
        if (!value.isBoolean()) {
            throw new IllegalArgumentException("expected boolean: " + key);
        }
        return value.getAsBoolean();
    }

    static boolean isNewerVersion(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            return false;
        }
        try {
            JsonObject existing = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            return integer(existing, "schemaVersion") > VERSION;
        } catch (RuntimeException malformed) {
            return false;
        }
    }

    public void save(Path path) throws IOException {
        if (isNewerVersion(path)) {
            throw new IOException("refusing to overwrite newer graphics settings");
        }
        JsonObject root = new JsonObject();
        root.addProperty("schemaVersion", VERSION);
        root.addProperty("selected", selected.id());
        root.addProperty("lastNamed", lastNamed.id());
        root.addProperty("legacyShieldEffects", legacyShieldEffects);
        JsonObject terrain = new JsonObject();
        terrain.addProperty("chunks", terrainLod.chunks());
        terrain.addProperty("gpuMiB", terrainLod.gpuMiB());
        terrain.addProperty("uploadsPerFrame", terrainLod.uploadsPerFrame());
        terrain.addProperty("pendingMeshes", terrainLod.pendingMeshes());
        terrain.addProperty("drawsPerFrame", terrainLod.drawsPerFrame());
        terrain.addProperty("samplingDutyPercent", terrainLod.samplingDutyPercent());
        terrain.addProperty("targetFps", terrainLod.targetFps());
        root.add("terrainLod", terrain);
        root.add("profile", GSON.toJsonTree(profile));
        Path absolute = path.toAbsolutePath();
        Files.createDirectories(absolute.getParent());
        Path temp = Files.createTempFile(absolute.getParent(), "voidcraft-graphics-", ".tmp");
        try {
            Files.writeString(temp, GSON.toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
