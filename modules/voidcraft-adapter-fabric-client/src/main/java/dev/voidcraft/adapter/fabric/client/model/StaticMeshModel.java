package dev.voidcraft.adapter.fabric.client.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockModel;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.Material;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ModelBakery;
import net.minecraft.client.resources.model.ModelState;
import net.minecraft.client.resources.model.SimpleBakedModel;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Immutable vanilla quads baked once per model/state, consumed by normal chunk and item rendering. */
final class StaticMeshModel implements UnbakedModel {

    private final StaticMeshModels.Prepared prepared;
    private final BlockModel metadata;

    StaticMeshModel(StaticMeshModels.Prepared prepared) {
        this.prepared = prepared;
        this.metadata = BlockModel.fromString(prepared.metadata());
    }

    @Override
    public Collection<ResourceLocation> getDependencies() {
        return metadata.getDependencies();
    }

    @Override
    public void resolveParents(Function<ResourceLocation, UnbakedModel> models) {
        metadata.resolveParents(models);
    }

    @Override
    public BakedModel bake(ModelBaker baker, Function<Material, TextureAtlasSprite> sprites,
            ModelState state, ResourceLocation id) {
        if (prepared.error() != null) {
            return baker.bake(ModelBakery.MISSING_MODEL_LOCATION, state);
        }
        if (state.isUvLocked()) {
            throw new IllegalArgumentException("Static mesh " + id + " does not support uvlock");
        }
        Matrix4f rotation = state.getRotation().getMatrix();
        StaticMeshData data = prepared.data();
        List<BakedQuad> unculled = new ArrayList<>();
        Map<Direction, List<BakedQuad>> culled = new EnumMap<>(Direction.class);
        for (Direction direction : Direction.values()) {
            culled.put(direction, new ArrayList<>());
        }
        for (StaticMeshData.Face face : data.faces()) {
            TextureAtlasSprite sprite = sprite(sprites, face.texture());
            Vector3f normal = normal(data, face);
            rotation.transformDirection(normal).normalize();
            Direction nominal = Direction.getNearest(normal.x(), normal.y(), normal.z());
            int[] packed = pack(data, face, rotation, normal, sprite);
            BakedQuad quad = new BakedQuad(packed, -1, nominal, sprite, true);
            if (face.cullface() == null) {
                unculled.add(quad);
            } else {
                Direction cull = Direction.rotate(rotation, Direction.byName(face.cullface()));
                culled.get(cull).add(quad);
            }
        }
        Map<Direction, List<BakedQuad>> owned = new EnumMap<>(Direction.class);
        culled.forEach((direction, quads) -> owned.put(direction, List.copyOf(quads)));
        return new SimpleBakedModel(List.copyOf(unculled), Map.copyOf(owned), true, true, true,
                sprite(sprites, data.particle()), metadata.getTransforms(), ItemOverrides.EMPTY);
    }

    private static TextureAtlasSprite sprite(Function<Material, TextureAtlasSprite> sprites, String texture) {
        return sprites.apply(new Material(TextureAtlas.LOCATION_BLOCKS, new ResourceLocation(texture)));
    }

    private static Vector3f normal(StaticMeshData data, StaticMeshData.Face face) {
        // Dyadic grid coordinates and their products are exact in double here. Float
        // cross products can cancel the smallest valid grid faces to zero before lighting.
        var origin = data.vertices().get(face.vertices().get(0));
        var first = data.vertices().get(face.vertices().get(1));
        var second = data.vertices().get(face.vertices().get(2));
        double ax = first.x() - origin.x();
        double ay = first.y() - origin.y();
        double az = first.z() - origin.z();
        double bx = second.x() - origin.x();
        double by = second.y() - origin.y();
        double bz = second.z() - origin.z();
        return new Vector3f((float) (ay * bz - az * by), (float) (az * bx - ax * bz),
                (float) (ax * by - ay * bx)).normalize();
    }

    private static Vector3f point(StaticMeshData.Vertex vertex) {
        return new Vector3f((float) vertex.x() / 16, (float) vertex.y() / 16, (float) vertex.z() / 16);
    }

    private static int[] pack(StaticMeshData data, StaticMeshData.Face face, Matrix4f rotation,
            Vector3f normal, TextureAtlasSprite sprite) {
        int[] packed = new int[32];
        double centerU = face.uv().stream().mapToDouble(StaticMeshData.Uv::u).average().orElseThrow();
        double centerV = face.uv().stream().mapToDouble(StaticMeshData.Uv::v).average().orElseThrow();
        float shrink = sprite.uvShrinkRatio();
        int normals = (Math.round(normal.x() * 127) & 255)
                | (Math.round(normal.y() * 127) & 255) << 8 | (Math.round(normal.z() * 127) & 255) << 16;
        for (int vertex = 0; vertex < 4; vertex++) {
            int source = Math.min(vertex, face.vertices().size() - 1);
            Vector3f position = point(data.vertices().get(face.vertices().get(source))).sub(.5f, .5f, .5f);
            rotation.transformPosition(position).add(.5f, .5f, .5f);
            StaticMeshData.Uv uv = face.uv().get(source);
            int offset = vertex * 8;
            packed[offset] = Float.floatToRawIntBits(position.x());
            packed[offset + 1] = Float.floatToRawIntBits(position.y());
            packed[offset + 2] = Float.floatToRawIntBits(position.z());
            packed[offset + 3] = -1;
            packed[offset + 4] = Float.floatToRawIntBits(sprite.getU(uv.u() + (centerU - uv.u()) * shrink));
            packed[offset + 5] = Float.floatToRawIntBits(sprite.getV(uv.v() + (centerV - uv.v()) * shrink));
            packed[offset + 6] = 0;
            packed[offset + 7] = normals;
        }
        return packed;
    }
}
