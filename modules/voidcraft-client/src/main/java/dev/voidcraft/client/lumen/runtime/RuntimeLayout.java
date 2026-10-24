package dev.voidcraft.client.lumen.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Where the ship computer keeps what it downloads, all under {@code <gameDir>/voidcraft/lumen/} (ADR-0136 D10):
 * <pre>
 *   bin/llama/&lt;build id&gt;/   an unpacked llama-server build
 *   bin/sherpa/&lt;build id&gt;/  the unpacked sherpa-onnx wheels
 *   models/&lt;model id&gt;/      one model's files
 *   voices/                  the player's voice settings and samples
 *   cache/                   archives waiting to be unpacked, and other files safe to delete
 * </pre>
 * One directory per build and per model, so removing one is deleting a directory, two builds never share a library,
 * and a half-finished download of one never touches another. Nothing here is ever on the server.
 */
public final class RuntimeLayout {

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9._-]{0,63}");

    private final Path root;

    private RuntimeLayout(Path root) {
        this.root = root;
    }

    /**
     * @param gameDir the game directory
     * @return the layout under it
     */
    public static RuntimeLayout under(Path gameDir) {
        return new RuntimeLayout(Objects.requireNonNull(gameDir, "gameDir").toAbsolutePath().normalize()
                .resolve("voidcraft").resolve("lumen"));
    }

    /** @return {@code <gameDir>/voidcraft/lumen} */
    public Path root() {
        return root;
    }

    /** @return {@code bin/llama} */
    public Path llamaBin() {
        return root.resolve("bin").resolve("llama");
    }

    /** @return {@code bin/sherpa} */
    public Path sherpaBin() {
        return root.resolve("bin").resolve("sherpa");
    }

    /** @return {@code models} */
    public Path models() {
        return root.resolve("models");
    }

    /** @return {@code voices} */
    public Path voices() {
        return root.resolve("voices");
    }

    /** @return {@code cache} */
    public Path cache() {
        return root.resolve("cache");
    }

    /**
     * @param id a model id
     * @return {@code models/<id>}
     */
    public Path model(String id) {
        return models().resolve(requireId(id));
    }

    /**
     * @param model a catalog model
     * @return its directory
     */
    public Path model(ModelCatalog.ModelEntry model) {
        return model(model.id());
    }

    /**
     * @param build a catalog build
     * @return the directory it is unpacked into, under {@code bin/llama} or {@code bin/sherpa}
     */
    public Path build(ModelCatalog.RuntimeBuild build) {
        Path parent = build.component().equals("llama-server") ? llamaBin() : sherpaBin();
        return parent.resolve(requireId(build.id()));
    }

    /**
     * @param build a catalog build
     * @param program one of its programs' names
     * @return where that program is once the build is unpacked
     */
    public Path program(ModelCatalog.RuntimeBuild build, String program) {
        String relative = build.program(program).orElseThrow(
                () -> new IllegalArgumentException(build.id() + " has no program " + program));
        return build(build).resolve(relative);
    }

    /**
     * @param build a catalog build
     * @return where its shared libraries are once it is unpacked
     */
    public Path libraries(ModelCatalog.RuntimeBuild build) {
        return build.libraryDirectory().isEmpty() ? build(build) : build(build).resolve(build.libraryDirectory());
    }

    /**
     * Makes every top-level directory.
     *
     * @throws IOException when one cannot be made
     */
    public void createDirectories() throws IOException {
        for (Path dir : List.of(llamaBin(), sherpaBin(), models(), voices(), cache())) {
            Files.createDirectories(dir);
        }
    }

    private static String requireId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("an id is lower-case letters, digits, dots and dashes: " + id);
        }
        return id;
    }
}
