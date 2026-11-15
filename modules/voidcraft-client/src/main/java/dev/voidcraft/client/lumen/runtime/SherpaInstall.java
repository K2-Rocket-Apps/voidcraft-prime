package dev.voidcraft.client.lumen.runtime;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Finishes installing an unpacked sherpa-onnx build the way pip would (Issue #526): on Windows every library the
 * {@code sherpa-onnx-core} wheel installs beside the programs is copied beside them, because that is the only folder
 * Windows searches before {@code System32}, where Windows ML keeps an {@code onnxruntime.dll} far too old for
 * sherpa-onnx 2.0.0 ({@link ModelCatalog#sherpaCoreDataDirectory} has the whole story). On Linux and macOS nothing is
 * moved: the loader there is pointed at {@code sherpa_onnx/lib} by its search-path variable, which it reads first.
 *
 * <p><b>Checked, not trusted.</b> Each library is copied only when the core wheel's own {@code RECORD} names it with
 * the SHA-256 its bytes have, and when the wheel's second copy of it under {@code sherpa_onnx/lib}, if present, hashes
 * the same. The copy is written beside the target under a temporary name, hashed, and then moved into place, so a
 * program never sees a half-written library. A library already in place with the recorded hash is left alone.
 *
 * <p><b>Repairs what an earlier version left.</b> Lumen before Issue #526 unpacked both wheels and stopped, so an
 * existing install already holds everything this needs: {@link #prepare} called on it copies three files and nothing
 * is downloaded. An install whose libraries are missing from both places, or do not match their record, is reported
 * as such and needs the speech runtime downloaded again; nothing is fetched here.
 */
public final class SherpaInstall {

    /** What {@link #prepare} found and did. */
    public enum State {
        /** Every program and library was already where it is loaded from. */
        READY,
        /** Libraries were copied beside the programs; it is ready now. */
        REPAIRED,
        /** A program, the core wheel's record, or a library is missing from every place it could come from. */
        MISSING
    }

    /**
     * What one {@link #prepare} found and did.
     *
     * @param state the outcome
     * @param copied the libraries copied beside the programs, by file name
     * @param detail a sentence for the log or the player: what was copied, or what is missing
     */
    public record Report(State state, List<String> copied, String detail) {

        public Report {
            Objects.requireNonNull(state, "state");
            copied = List.copyOf(copied);
            Objects.requireNonNull(detail, "detail");
        }

        /** @return whether the programs can now be started */
        public boolean ready() {
            return state != State.MISSING;
        }
    }

    /** A library the core wheel's record names: its name, size and SHA-256 (lower-case hex). */
    record Library(String fileName, long size, String sha256) {
    }

    /** One lock a build directory: see {@link #lock}. A game has one or two, so the map never grows past that. */
    private static final Map<Path, ReentrantLock> LOCKS = new ConcurrentHashMap<>();

    private SherpaInstall() {
    }

    /**
     * Whether the build's programs can start as unpacked: every program is there and, on Windows, every library the
     * core wheel's record names is beside them at its recorded size. Cheap enough for planning a download: it reads
     * one small text file and looks at sizes, and hashes nothing.
     *
     * @param build a sherpa-onnx build
     * @param directory where it is unpacked
     * @return whether it is ready
     */
    public static boolean ready(ModelCatalog.RuntimeBuild build, Path directory) {
        if (!programsPresent(build, directory)) {
            return false;
        }
        if (!mergesLibraries(build)) {
            return true;
        }
        Optional<List<Library>> libraries = libraries(build, directory);
        if (libraries.isEmpty()) {
            return false;
        }
        Path programs = directory.resolve(ModelCatalog.sherpaProgramDirectory(build.platform().os()));
        return libraries.get().stream().allMatch(library -> sized(programs.resolve(library.fileName()),
                library.size()));
    }

    /**
     * Whether {@link #prepare} can make the build ready without a download: it is {@linkplain #ready ready}, or every
     * program is there and every recorded library is in the core wheel's folder at its recorded size.
     *
     * @param build a sherpa-onnx build
     * @param directory where it is unpacked
     * @return whether it is ready or can be made so in place
     */
    public static boolean installed(ModelCatalog.RuntimeBuild build, Path directory) {
        if (ready(build, directory)) {
            return true;
        }
        if (!programsPresent(build, directory) || !mergesLibraries(build)) {
            return false;
        }
        Optional<List<Library>> libraries = libraries(build, directory);
        if (libraries.isEmpty()) {
            return false;
        }
        Path source = directory.resolve(ModelCatalog.sherpaCoreDataDirectory(build.platform().os()));
        return libraries.get().stream().allMatch(library -> sized(source.resolve(library.fileName()),
                library.size()));
    }

    /**
     * The lock that keeps one build directory's unpacking and preparing to one thread at a time (Issue #526): the
     * voice's check before first use and a download that is unpacking the same build must not interleave, or one
     * finds the other's half-written files. {@link #prepare} takes it itself; a download holds it while it unpacks
     * the wheels and prepares them, so a check started meanwhile waits and then sees the whole build. It is
     * reentrant, so the download's own {@link #prepare} inside it does not wait on itself.
     *
     * @param directory a build directory
     * @return its lock, the same object for the same directory however it is spelt
     */
    public static ReentrantLock lock(Path directory) {
        return LOCKS.computeIfAbsent(directory.toAbsolutePath().normalize(), any -> new ReentrantLock());
    }

    /**
     * Makes the build ready to run, copying libraries beside the programs where Windows needs them. Safe to call every
     * session: a library already in place with its recorded hash is not copied again. It holds {@link #lock} while it
     * works, so two at once on one build take turns.
     *
     * @param build a sherpa-onnx build
     * @param directory where it is unpacked
     * @return what was found and done
     * @throws IOException when a library does not match its record (the install is damaged and must be downloaded
     *     again), or a file cannot be read or written
     */
    public static Report prepare(ModelCatalog.RuntimeBuild build, Path directory) throws IOException {
        ReentrantLock lock = lock(directory);
        lock.lock();
        try {
            return prepareLocked(build, directory);
        } finally {
            lock.unlock();
        }
    }

    private static Report prepareLocked(ModelCatalog.RuntimeBuild build, Path directory) throws IOException {
        List<String> missingPrograms = new ArrayList<>();
        for (Map.Entry<String, String> program : build.programs().entrySet()) {
            if (!Files.isRegularFile(directory.resolve(program.getValue()))) {
                missingPrograms.add(program.getKey());
            }
        }
        if (!missingPrograms.isEmpty()) {
            return new Report(State.MISSING, List.of(), "sherpa-onnx's " + String.join(", ", missingPrograms)
                    + " " + (missingPrograms.size() == 1 ? "is" : "are") + " not in " + directory);
        }
        if (!mergesLibraries(build)) {
            return new Report(State.READY, List.of(), "sherpa-onnx " + build.version() + " is in place");
        }
        Optional<List<Library>> recorded = libraries(build, directory);
        if (recorded.isEmpty()) {
            return new Report(State.MISSING, List.of(), "the sherpa-onnx-core wheel's record ("
                    + ModelCatalog.sherpaCoreRecord() + ") is not in " + directory);
        }
        Path programs = directory.resolve(ModelCatalog.sherpaProgramDirectory(build.platform().os()));
        Path source = directory.resolve(ModelCatalog.sherpaCoreDataDirectory(build.platform().os()));
        Path packaged = directory.resolve("sherpa_onnx").resolve("lib");
        List<String> copied = new ArrayList<>();
        for (Library library : recorded.get()) {
            Path target = programs.resolve(library.fileName());
            if (Files.isRegularFile(target) && library.sha256().equals(sha256(target))) {
                continue;
            }
            Path from = source.resolve(library.fileName());
            if (!Files.isRegularFile(from)) {
                return new Report(State.MISSING, copied, library.fileName() + " is neither beside sherpa-onnx's"
                        + " programs nor in " + source);
            }
            String hash = sha256(from);
            if (!hash.equals(library.sha256())) {
                throw new IOException(from + " does not match the sherpa-onnx-core wheel's record (SHA-256 " + hash
                        + ", recorded " + library.sha256() + "); download the speech runtime again");
            }
            Path twin = packaged.resolve(library.fileName());
            if (Files.isRegularFile(twin) && !hash.equals(sha256(twin))) {
                throw new IOException(twin + " differs from " + from + ", which the wheel says are the same library;"
                        + " download the speech runtime again");
            }
            copy(from, target, hash);
            copied.add(library.fileName());
        }
        if (copied.isEmpty()) {
            return new Report(State.READY, List.of(), "sherpa-onnx " + build.version() + "'s libraries are beside its"
                    + " programs");
        }
        return new Report(State.REPAIRED, copied, "copied " + String.join(", ", copied) + " beside sherpa-onnx's"
                + " programs in " + programs + ", as pip would have, so Windows loads them rather than an older"
                + " onnxruntime.dll from System32");
    }

    /** @return whether this build's programs need the core wheel's libraries beside them */
    static boolean mergesLibraries(ModelCatalog.RuntimeBuild build) {
        return build.platform().os() == Platform.Os.WINDOWS;
    }

    private static boolean programsPresent(ModelCatalog.RuntimeBuild build, Path directory) {
        return build.programs().values().stream().allMatch(path -> Files.isRegularFile(directory.resolve(path)));
    }

    /**
     * The libraries the core wheel installs beside the programs, from its record: every entry in
     * {@link ModelCatalog#sherpaCoreDataDirectory} that is a shared library ({@code .dll}).
     */
    static Optional<List<Library>> libraries(ModelCatalog.RuntimeBuild build, Path directory) {
        Path record = directory.resolve(ModelCatalog.sherpaCoreRecord());
        if (!Files.isRegularFile(record)) {
            return Optional.empty();
        }
        try {
            List<Library> libraries = parseRecord(Files.readString(record, StandardCharsets.UTF_8),
                    ModelCatalog.sherpaCoreDataDirectory(build.platform().os()));
            return libraries.isEmpty() ? Optional.empty() : Optional.of(libraries);
        } catch (IOException | IllegalArgumentException unreadable) {
            return Optional.empty();
        }
    }

    /**
     * Reads a wheel's {@code RECORD}: one {@code path,sha256=<urlsafe base64>,size} line a file. Only the shared
     * libraries directly in {@code folder} are kept.
     *
     * @param text the record
     * @param folder the folder, relative to the wheel's root, without a trailing slash
     * @return each library once, in the record's order
     */
    static List<Library> parseRecord(String text, String folder) {
        Map<String, Library> libraries = new LinkedHashMap<>();
        String prefix = folder + "/";
        for (String raw : text.split("\n")) {
            String line = raw.strip();
            int sizeComma = line.lastIndexOf(',');
            int hashComma = sizeComma < 0 ? -1 : line.lastIndexOf(',', sizeComma - 1);
            if (hashComma <= 0) {
                continue;
            }
            String path = line.substring(0, hashComma);
            String hash = line.substring(hashComma + 1, sizeComma);
            String size = line.substring(sizeComma + 1);
            if (!path.startsWith(prefix) || path.indexOf('/', prefix.length()) >= 0
                    || !path.toLowerCase(Locale.ROOT).endsWith(".dll") || !hash.startsWith("sha256=")) {
                continue;
            }
            String name = path.substring(prefix.length());
            if (!name.matches("[A-Za-z0-9][A-Za-z0-9._+-]*")) {
                continue;
            }
            byte[] digest = Base64.getUrlDecoder().decode(hash.substring("sha256=".length()));
            if (digest.length != 32) {
                throw new IllegalArgumentException("a record's SHA-256 is 32 bytes: " + line);
            }
            libraries.put(name, new Library(name, Long.parseLong(size), HexFormat.of().formatHex(digest)));
        }
        return List.copyOf(libraries.values());
    }

    private static boolean sized(Path file, long size) {
        OptionalLong actual = sizeOf(file);
        return actual.isPresent() && actual.getAsLong() == size;
    }

    private static OptionalLong sizeOf(Path file) {
        try {
            return Files.isRegularFile(file) ? OptionalLong.of(Files.size(file)) : OptionalLong.empty();
        } catch (IOException unreadable) {
            return OptionalLong.empty();
        }
    }

    private static void copy(Path from, Path target, String hash) throws IOException {
        // A name of its own each time, so two games sharing one install, which this lock does not reach, never write
        // one file, and a copy left by a crash is never mistaken for this one.
        Path partial = target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".part");
        try {
            Files.copy(from, partial, StandardCopyOption.REPLACE_EXISTING);
            String written = sha256(partial);
            if (!written.equals(hash)) {
                throw new IOException("the copy of " + from.getFileName() + " came out different (SHA-256 " + written
                        + "); the disk may be failing");
            }
            try {
                Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException notAtomic) {
                Files.move(partial, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every Java runtime has SHA-256", impossible);
        }
        byte[] buffer = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(file)) {
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
