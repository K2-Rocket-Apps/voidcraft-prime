package dev.voidcraft.client.lumen.runtime;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;

/**
 * An unpacked sherpa-onnx build as Lumen before Issue #526 left it: both wheels' files where a plain unzip puts them,
 * with the core wheel's record of its libraries, and the libraries not yet beside the programs. The programs are empty
 * files and each library a few bytes of its own, so tests can tell a copy from its source.
 */
public final class SherpaFixture {

    /** The three libraries the 2.0.0 core wheel installs beside the programs on Windows. */
    public static final List<String> LIBRARIES = List.of("onnxruntime.dll", "sherpa-onnx-c-api.dll",
            "sherpa-onnx-cxx-api.dll");

    private SherpaFixture() {
    }

    /**
     * Lays the build out.
     *
     * @param build a sherpa-onnx build
     * @param directory where it is unpacked
     * @throws IOException when a file cannot be written
     */
    public static void unpacked(ModelCatalog.RuntimeBuild build, Path directory) throws IOException {
        for (String program : build.programs().values()) {
            Path path = directory.resolve(program);
            Files.createDirectories(path.getParent());
            Files.write(path, new byte[0]);
        }
        Platform.Os os = build.platform().os();
        Path core = directory.resolve(ModelCatalog.sherpaCoreDataDirectory(os));
        Path lib = directory.resolve("sherpa_onnx").resolve("lib");
        Files.createDirectories(core);
        Files.createDirectories(lib);
        StringBuilder record = new StringBuilder();
        for (String name : LIBRARIES) {
            byte[] bytes = ("the library " + name).getBytes(StandardCharsets.UTF_8);
            Files.write(core.resolve(name), bytes);
            Files.write(lib.resolve(name), bytes);
            String hash = recordHash(bytes);
            record.append("sherpa_onnx/lib/").append(name).append(",sha256=").append(hash).append(',')
                    .append(bytes.length).append('\n');
            record.append(ModelCatalog.sherpaCoreDataDirectory(os)).append('/').append(name).append(",sha256=")
                    .append(hash).append(',').append(bytes.length).append('\n');
        }
        record.append(ModelCatalog.sherpaCoreDataDirectory(os)).append("/sherpa-onnx-c-api.lib,sha256=")
                .append(recordHash(new byte[] {1})).append(",1\n");
        record.append(ModelCatalog.sherpaCoreRecord()).append(",,\n");
        Path recordFile = directory.resolve(ModelCatalog.sherpaCoreRecord());
        Files.createDirectories(recordFile.getParent());
        Files.writeString(recordFile, record.toString(), StandardCharsets.UTF_8);
    }

    /** @return a SHA-256 as a wheel's record writes it: URL-safe base64 without padding */
    public static String recordHash(byte[] bytes) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                    .digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
