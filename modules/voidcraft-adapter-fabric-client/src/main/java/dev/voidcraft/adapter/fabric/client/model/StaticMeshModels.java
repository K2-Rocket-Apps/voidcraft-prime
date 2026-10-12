package dev.voidcraft.adapter.fabric.client.model;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.model.loading.v1.PreparableModelLoadingPlugin;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Resource-owned static meshes. Preparation stores identifiers and geometry, never old atlas sprites. */
public final class StaticMeshModels {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/static-mesh");
    private static final ResourceLocation INDEX = new ResourceLocation("voidcraft", "asset_pipeline_index.json");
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
        Resource indexResource = resources.getResource(INDEX).orElse(null);
        if (indexResource == null) {
            throw new IllegalStateException("Voidcraft static mesh asset index is missing: " + INDEX);
        }
        Map<ResourceLocation, Prepared> result = new HashMap<>();
        try {
            JsonObject index = JsonParser.parseString(read(indexResource)).getAsJsonObject();
            JsonObject generated = index.getAsJsonObject("generated");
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
            throw new IllegalStateException("Voidcraft static mesh asset index cannot be prepared", failure);
        }
        return Map.copyOf(result);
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
