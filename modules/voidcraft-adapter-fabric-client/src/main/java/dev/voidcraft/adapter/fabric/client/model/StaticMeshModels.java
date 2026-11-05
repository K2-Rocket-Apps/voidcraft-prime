package dev.voidcraft.adapter.fabric.client.model;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resource-owned static meshes. Preparation stores identifiers and geometry, never old atlas sprites.
 *
 * <p>A mesh is loaded only when an owned index names its file: {@code asset_pipeline_index.json}, which
 * {@code scripts/asset_pipeline.py} writes for the Blockbench assets, and {@code hull_shape_index.json}, which
 * {@code scripts/render-hull-shapes.py} writes for the sculpted hull's wedges (ADR-0131 Amendment 1), and
 * {@code transporter_console_index.json}, which {@code scripts/render-transporter-console.py} writes for the
 * Transporter Operations console, and
 * {@code hull_defense_index.json}, which {@code scripts/render-hull-defense-assets.py} writes for the Defense Console
 * (ADR-0148). Each script owns its own index, so no script's drift check sees another's files.
 */
public final class StaticMeshModels {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/static-mesh");
    /** The owned indexes, each required. */
    static final List<ResourceLocation> INDEXES = List.of(
            new ResourceLocation("voidcraft", "asset_pipeline_index.json"),
            new ResourceLocation("voidcraft", "hull_shape_index.json"),
            new ResourceLocation("voidcraft", "hull_defense_index.json"),
            new ResourceLocation("voidcraft", "transporter_console_index.json"));
    private static final int MAX_RESOURCE_BYTES = 262_144;
    private static final int MAX_INDEX_ENTRIES = 4_096;

    record Prepared(StaticMeshData data, String metadata, String error) { }

    private StaticMeshModels() { }

    public static void register() {
        PreparableModelLoadingPlugin.register(
                (resources, executor) -> CompletableFuture.supplyAsync(() -> prepare(resources), executor),
                (prepared, plugin) -> plugin.resolveModel().register(context -> {
                    Prepared mesh = prepared.get(context.id());
                    return mesh == null ? null : new StaticMeshModel(mesh);
                }));
    }

    private static Map<ResourceLocation, Prepared> prepare(ResourceManager resources) {
        Map<ResourceLocation, Prepared> result = new HashMap<>();
        for (ResourceLocation index : INDEXES) {
            prepare(resources, index, result);
        }
        return Map.copyOf(result);
    }

    private static void prepare(ResourceManager resources, ResourceLocation index,
            Map<ResourceLocation, Prepared> result) {
        Resource indexResource = resources.getResource(index).orElse(null);
        if (indexResource == null) {
            throw new IllegalStateException("Voidcraft static mesh asset index is missing: " + index);
        }
        try {
            JsonObject generated = JsonParser.parseString(read(indexResource)).getAsJsonObject()
                    .getAsJsonObject("generated");
            if (generated == null || generated.size() > MAX_INDEX_ENTRIES) {
                throw new IllegalArgumentException("invalid owned asset index");
            }
            for (String path : generated.keySet().stream().sorted().toList()) {
                if (!path.matches("models/(block|item)/[a-z0-9_]+\\.json")) {
                    continue;
                }
                ResourceLocation id = new ResourceLocation("voidcraft", path.substring(7, path.length() - 5));
                try {
                    Resource resource = resources.getResource(new ResourceLocation("voidcraft", path)).orElseThrow(
                            () -> new IOException("owned model resource is missing"));
                    String source = read(resource);
                    JsonObject model = JsonParser.parseString(source).getAsJsonObject();
                    if (model.has("voidcraft_mesh_v1")) {
                        result.put(id, new Prepared(StaticMeshData.parse(model), source, null));
                    }
                } catch (IOException | RuntimeException failure) {
                    String diagnostic = failure.getClass().getSimpleName();
                    LOG.error("Cannot prepare owned model {}: {}", id, diagnostic);
                    result.put(id, new Prepared(null, "{\"parent\":\"minecraft:block/block\"}", diagnostic));
                }
            }
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Voidcraft static mesh asset index cannot be prepared: " + index, failure);
        }
    }

    private static String read(Resource resource) throws IOException {
        try (var stream = resource.open()) {
            byte[] bytes = stream.readNBytes(MAX_RESOURCE_BYTES + 1);
            if (bytes.length > MAX_RESOURCE_BYTES) {
                throw new IOException("static mesh resource exceeds byte limit");
            }
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        }
    }
}
