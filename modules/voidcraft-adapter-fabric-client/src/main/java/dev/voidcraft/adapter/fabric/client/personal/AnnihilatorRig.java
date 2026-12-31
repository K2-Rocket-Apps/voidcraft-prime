package dev.voidcraft.adapter.fabric.client.personal;

import com.google.gson.Gson;
import com.mojang.blaze3d.vertex.PoseStack;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** AX-07 rigid tracks in item space. Resolve names and decode VMSH once per resource reload. */
final class AnnihilatorRig {
    interface Files {
        byte[] read(String location) throws IOException;
    }

    interface Draw {
        void mesh(String node, PhaserMesh mesh);
    }

    private record Document(int fps, float[] origin, Map<String, Bind> bind, Map<String, Clip> clips) { }
    private record Bind(String parent, String mesh, float[] translation, float[] rotation, float[] scale) { }
    private record Clip(int frames, List<Track> tracks) { }
    private record Track(String node, String path, float[][] values) { }

    private static final class Part {
        final String name;
        final PhaserMesh mesh;
        final List<Part> children = new ArrayList<>();
        final Map<String, Motion> motions = new HashMap<>();
        final Motion rest;

        Part(String name, Bind bind, Files files) throws IOException {
            this.name = name;
            mesh = bind.mesh == null ? null : PhaserMesh.read(files.read(bind.mesh));
            rest = new Motion();
            rest.translation = vectors(new float[][] {bind.translation});
            rest.rotation = rotations(new float[][] {bind.rotation});
            rest.scale = scales(new float[][] {bind.scale});
        }
    }

    private static final class Motion {
        Vector3f[] translation;
        Quaternionf[] rotation;
        float[] scale;
    }

    private final Document doc;
    private final Part root;
    private final Part[] socket;
    private final Vector3f tip = new Vector3f();
    private final Quaternionf vent = new Quaternionf();
    final PhaserMesh projectile;
    private final Vector3f translation = new Vector3f();
    private final Quaternionf rotation = new Quaternionf();

    AnnihilatorRig(Files files) throws IOException {
        byte[] json = files.read("voidcraft:models/mesh/ax07/rig.json");
        doc = new Gson().fromJson(new String(json, StandardCharsets.UTF_8), Document.class);
        require(doc.fps == 30 && doc.bind.size() <= 96 && doc.clips.size() <= 64);
        check(doc.origin, 3);
        Map<String, Part> parts = new HashMap<>();
        for (var entry : doc.bind.entrySet()) {
            parts.put(entry.getKey(), new Part(entry.getKey(), entry.getValue(), files));
        }
        root = Objects.requireNonNull(parts.get("AX07"));
        socket = new Part[] {Objects.requireNonNull(parts.get("Beam")),
                Objects.requireNonNull(parts.get("Carriage")), root};
        projectile = parts.get("Super_Torpedo").mesh;
        for (var entry : doc.bind.entrySet()) {
            Bind bind = entry.getValue();
            Part child = parts.get(entry.getKey());
            if (child == root) {
                require(bind.parent == null);
                continue;
            }
            parts.get(bind.parent).children.add(child);
            int depth = 0;
            while (bind.parent != null) {
                require(++depth <= 16);
                bind = doc.bind.get(bind.parent);
            }
        }
        for (var entry : doc.clips.entrySet()) {
            Clip clip = entry.getValue();
            require(clip.frames >= 2 && clip.frames <= 600);
            for (Track track : clip.tracks) {
                require(track.values.length == 2 || track.values.length == clip.frames);
                Part part = parts.get(track.node);
                Motion motion = part.motions.computeIfAbsent(entry.getKey(), key -> new Motion());
                switch (track.path) {
                    case "translation" -> motion.translation = vectors(track.values);
                    case "rotation" -> motion.rotation = rotations(track.values);
                    case "scale" -> motion.scale = scales(track.values);
                    default -> throw new IOException("Unknown transform " + track.path);
                }
            }
        }
        duration("AN_Deploy");
        for (var part : parts.values()) {
            if (part.name.startsWith("Vent_")) {
                Motion open = part.motions.get("AN_Vent_Open");
                require(open != null && open.rotation != null);
            }
        }
        for (AnnihilatorRenderer.Mode mode : AnnihilatorRenderer.Mode.values()) {
            duration(mode.idle);
            duration(mode.change);
            duration(mode.charge);
            duration(mode.discharge);
            duration(mode.cooldown);
        }
    }

    private static void require(boolean ok) throws IOException {
        if (!ok) {
            throw new IOException("Invalid AX-07 animation data");
        }
    }

    private static void check(float[] row, int size) throws IOException {
        require(row.length == size);
        for (float v : row) {
            require(Float.isFinite(v) && Math.abs(v) <= 8);
        }
    }

    private static Vector3f[] vectors(float[][] values) throws IOException {
        Vector3f[] result = new Vector3f[values.length];
        for (int i = 0; i < values.length; i++) {
            check(values[i], 3);
            result[i] = new Vector3f(values[i]);
        }
        return result;
    }

    private static Quaternionf[] rotations(float[][] values) throws IOException {
        Quaternionf[] result = new Quaternionf[values.length];
        for (int i = 0; i < values.length; i++) {
            float[] q = values[i];
            check(q, 4);
            result[i] = new Quaternionf(q[0], q[1], q[2], q[3]);
            require(Math.abs(result[i].lengthSquared() - 1) < 0.001f);
        }
        return result;
    }

    private static float[] scales(float[][] values) throws IOException {
        float[] result = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            float[] v = values[i];
            check(v, 3);
            require(v[0] > 0 && v[0] == v[1] && v[1] == v[2]);
            result[i] = v[0];
        }
        return result;
    }

    float duration(String clip) {
        return (doc.clips.get(clip).frames - 1) / (float) doc.fps;
    }

    /** Compose the animated emitter to the root, then return item pixels as used by the grip solver. */
    dev.voidcraft.client.personal.PhaserHold.Vec tip(String clip, float seconds) {
        float fraction = Math.max(0, Math.min(1, seconds / duration(clip)));
        tip.zero();
        for (Part part : socket) {
            interpolate(part, clip, fraction);
            rotation.transform(tip);
            tip.add(translation);
        }
        return new dev.voidcraft.client.personal.PhaserHold.Vec((tip.x + doc.origin[0]) * 16,
                (tip.y + doc.origin[1]) * 16, (tip.z + doc.origin[2]) * 16);
    }

    /** Only the render thread samples the published rig. Scratch vectors never escape the pose stack. */
    void sample(PoseStack poses, String clip, float seconds, Draw draw) {
        sample(poses, clip, seconds, 0, draw);
    }

    void sample(PoseStack poses, String clip, float seconds, float heat, Draw draw) {
        poses.pushPose();
        poses.translate(doc.origin[0], doc.origin[1], doc.origin[2]);
        visit(root, poses, clip, Math.max(0, Math.min(1, seconds / duration(clip))), heat, draw);
        poses.popPose();
    }

    private void interpolate(Part part, String clip, float fraction) {
        Motion motion = part.motions.getOrDefault(clip, part.rest);
        Vector3f[] p = motion.translation == null ? part.rest.translation : motion.translation;
        Quaternionf[] q = motion.rotation == null ? part.rest.rotation : motion.rotation;
        float t = fraction * (p.length - 1);
        int i = (int) t;
        p[i].lerp(p[Math.min(i + 1, p.length - 1)], t - i, translation);
        t = fraction * (q.length - 1);
        i = (int) t;
        q[i].slerp(q[Math.min(i + 1, q.length - 1)], t - i, rotation);
    }

    private void visit(Part part, PoseStack poses, String clip, float fraction, float heat, Draw draw) {
        if (part.mesh == null && part.children.isEmpty()) {
            return;
        }
        Motion motion = part.motions.getOrDefault(clip, part.rest);
        float[] scales = motion.scale == null ? part.rest.scale : motion.scale;
        float s = fraction * (scales.length - 1);
        int i = (int) s;
        float scale = scales[i] + (scales[Math.min(i + 1, scales.length - 1)] - scales[i]) * (s - i);
        if (scale < 0.001f) {
            return;
        }
        interpolate(part, clip, fraction);
        if (heat > 0 && part.name.startsWith("Vent_")) {
            var open = part.motions.get("AN_Vent_Open").rotation;
            vent.identity().slerp(open[open.length - 1], heat);
            if (Math.abs(vent.w) < Math.abs(rotation.w)) {
                rotation.set(vent);
            }
        }
        poses.pushPose();
        poses.translate(translation.x, translation.y, translation.z);
        poses.mulPose(rotation);
        poses.scale(scale, scale, scale);
        if (part.mesh != null) {
            draw.mesh(part.name, part.mesh);
        }
        for (Part child : part.children) {
            visit(child, poses, clip, fraction, heat, draw);
        }
        poses.popPose();
    }
}
