package dev.voidcraft.client.lumen.runtime;

import dev.voidcraft.client.lumen.CancelToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

/**
 * Fetches catalog files onto the player's machine, only with the player's approval (ADR-0136 D10).
 *
 * <ul>
 *   <li><b>Approval.</b> {@link #plan} lists what would be fetched; {@link #download} refuses any plan its
 *       {@link DownloadPlan.Approval} was not made from.</li>
 *   <li><b>HTTPS to known hosts only.</b> Redirects are followed by hand, at most {@value #MAX_REDIRECTS}, and every
 *       hop must be HTTPS on the default port to a host on the allowlist: the official release, package and model
 *       hosts and the content-delivery hosts they redirect to (checked with one live HEAD request each on 2026-10-24:
 *       GitHub to {@code release-assets.githubusercontent.com}, Hugging Face to {@code *.hf.co} for large files and to
 *       a relative path on itself for small ones, PyPI's file host directly).</li>
 *   <li><b>Verified before use.</b> Bytes stream to {@code <name>.part}; the transfer is refused the moment it runs
 *       past the catalog size; at the end the size and the SHA-256 must both match, and only then is the file moved
 *       into place in one atomic rename. A mismatched, failed or cancelled transfer deletes its {@code .part}.</li>
 *   <li><b>Room first.</b> Free space is checked for the whole plan before the first request.</li>
 *   <li><b>One file at a time</b>, on the caller's thread, so a slow connection is shared by nothing else of ours.</li>
 * </ul>
 *
 * <p>A verified file is recorded beside itself in {@code <name>.verified} (its hash, size and modification time), so
 * planning again does not re-read gigabytes of weights; a file whose size or time no longer match is hashed again.
 */
public final class Downloader {

    /** The most redirects one download follows. */
    public static final int MAX_REDIRECTS = 5;

    /** Space left free beyond the download, so a full disk never stops the game saving its world. */
    public static final long DISK_MARGIN_BYTES = 256L << 20;

    /** Hosts a download may start at or be redirected to. */
    public static final Set<String> ALLOWED_HOSTS = Set.of("github.com", "objects.githubusercontent.com",
            "release-assets.githubusercontent.com", "huggingface.co", "files.pythonhosted.org");

    /**
     * Domains any of whose subdomains a download may start at or be redirected to: Hugging Face's content-delivery
     * hosts, and ModelScope's ({@code www.modelscope.cn}, which serves the wake-word model's author's own repository
     * and redirects its LFS files to {@code cdn-lfs-cn-1.modelscope.cn}, checked 2026-10-24; Issue #522).
     */
    public static final List<String> ALLOWED_DOMAINS = List.of("huggingface.co", "hf.co", "modelscope.cn");

    private static final Duration HEADERS_TIMEOUT = Duration.ofSeconds(60);
    private static final int CHUNK = 1 << 20;
    private static final long PROGRESS_STEP = 1L << 20;
    private static final String VERIFIED_SUFFIX = ".verified";

    /** Reads the usable space of the volume a directory is (or will be) on. */
    @FunctionalInterface
    interface FreeSpace {
        OptionalLong usableBytes(Path directory);
    }

    /**
     * A file wanted in a directory.
     *
     * @param file the catalog file
     * @param directory where it belongs
     */
    public record Wanted(ModelCatalog.CatalogFile file, Path directory) {

        public Wanted {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(directory, "directory");
        }

        /**
         * @param files catalog files
         * @param directory where they all belong
         * @return one want each
         */
        public static List<Wanted> all(List<ModelCatalog.CatalogFile> files, Path directory) {
            return files.stream().map(file -> new Wanted(file, directory)).toList();
        }
    }

    /**
     * One file fetched and verified.
     *
     * @param item the plan's item
     * @param hosts every host the download touched, in order, the last one having served the bytes
     * @param bytes the bytes received
     * @param elapsed how long it took
     */
    public record Fetched(DownloadPlan.Item item, List<String> hosts, long bytes, Duration elapsed) {

        public Fetched {
            hosts = List.copyOf(hosts);
        }
    }

    /** Hears a download's progress; every method runs on the downloading thread and must return quickly. */
    public interface Listener {

        /** A listener that hears nothing. */
        Listener NONE = new Listener() {
        };

        /**
         * @param item the file starting
         * @param index its position among the files fetched, from 0
         * @param count how many files are fetched
         */
        default void started(DownloadPlan.Item item, int index, int count) {
        }

        /**
         * @param item the file being fetched
         * @param fromHost the host that redirected
         * @param toHost the host it was sent to
         */
        default void redirected(DownloadPlan.Item item, String fromHost, String toHost) {
        }

        /**
         * @param item the file being fetched
         * @param fileBytes its bytes so far
         * @param planBytes the whole plan's bytes so far
         * @param planTotal the whole plan's bytes
         */
        default void progress(DownloadPlan.Item item, long fileBytes, long planBytes, long planTotal) {
        }

        /** @param fetched a file now in place and verified */
        default void verified(Fetched fetched) {
        }
    }

    /** Why a download was refused or failed. */
    public static final class DownloadException extends IOException {

        private static final long serialVersionUID = 1L;

        /** The kind of failure. */
        public enum Reason {
            /** A URL or a redirect was not HTTPS on the default port. */
            NOT_HTTPS,
            /** A URL or a redirect named a host not on the allowlist. */
            HOST_NOT_ALLOWED,
            /** More than {@value Downloader#MAX_REDIRECTS} redirects. */
            TOO_MANY_REDIRECTS,
            /** A redirect without a usable location. */
            BAD_REDIRECT,
            /** The server answered with an error status. */
            HTTP_STATUS,
            /** The bytes were more or fewer than the catalog's size. */
            SIZE_MISMATCH,
            /** The bytes did not hash to the catalog's SHA-256. */
            HASH_MISMATCH,
            /** The disk has no room for the plan. */
            INSUFFICIENT_DISK
        }

        private final Reason reason;

        DownloadException(Reason reason, String message) {
            super(message);
            this.reason = reason;
        }

        /** @return the kind of failure */
        public Reason reason() {
            return reason;
        }
    }

    private final HttpTransport http;
    private final FreeSpace freeSpace;

    /** @param http the transport */
    public Downloader(HttpTransport http) {
        this(http, HardwareProfile::freeDisk);
    }

    Downloader(HttpTransport http, FreeSpace freeSpace) {
        this.http = Objects.requireNonNull(http, "http");
        this.freeSpace = Objects.requireNonNull(freeSpace, "freeSpace");
    }

    /**
     * Whether a host is one a download may touch.
     *
     * @param host a host name
     * @return whether it is on the allowlist or under an allowed domain
     */
    public static boolean allowedHost(String host) {
        if (host == null || host.isEmpty() || host.endsWith(".")) {
            return false;
        }
        String name = host.toLowerCase(Locale.ROOT);
        if (ALLOWED_HOSTS.contains(name)) {
            return true;
        }
        for (String domain : ALLOWED_DOMAINS) {
            if (name.endsWith("." + domain) && name.length() > domain.length() + 1) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks one URL a download would request.
     *
     * @param uri the URL
     * @return it, unchanged
     * @throws DownloadException when it is not HTTPS on the default port to an allowed host
     */
    static URI admit(URI uri) throws DownloadException {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new DownloadException(DownloadException.Reason.NOT_HTTPS, "refused " + printable(uri)
                    + ": downloads use HTTPS on the default port only");
        }
        if (!allowedHost(uri.getHost())) {
            throw new DownloadException(DownloadException.Reason.HOST_NOT_ALLOWED, "refused " + printable(uri)
                    + ": " + uri.getHost() + " is not a host the catalog downloads from");
        }
        return uri;
    }

    /**
     * Lists what fetching these files would take. A file already in place is hashed (or its earlier verification
     * reused) and, when it matches, listed as present.
     *
     * @param wanted the files and where they belong
     * @param cancel stops hashing between chunks
     * @return the plan
     * @throws IOException when a present file cannot be read
     */
    public DownloadPlan plan(List<Wanted> wanted, CancelToken cancel) throws IOException {
        List<DownloadPlan.Item> items = new ArrayList<>();
        Set<Path> targets = new LinkedHashSet<>();
        for (Wanted want : wanted) {
            Path target = want.directory().toAbsolutePath().normalize().resolve(want.file().fileName());
            if (!targets.add(target)) {
                throw new IllegalArgumentException("two files would be saved as " + target);
            }
            boolean present = verifiedInPlace(want.file(), target, cancel);
            items.add(new DownloadPlan.Item(want.file(), target,
                    present ? DownloadPlan.Status.PRESENT : DownloadPlan.Status.FETCH));
        }
        return new DownloadPlan(items);
    }

    /**
     * Downloads every file the plan fetches, one at a time.
     *
     * @param plan the plan the player saw
     * @param approval the player's approval of exactly that plan
     * @param listener hears progress
     * @param cancel stops the transfer; its {@code .part} is deleted
     * @return the files fetched
     * @throws IOException when a file cannot be fetched or verified; files already finished stay in place
     * @throws IllegalArgumentException when the approval is not for this plan
     */
    public List<Fetched> download(DownloadPlan plan, DownloadPlan.Approval approval, Listener listener,
            CancelToken cancel) throws IOException {
        if (!approval.covers(plan)) {
            throw new IllegalArgumentException("this approval was given for a different download plan");
        }
        List<DownloadPlan.Item> fetch = plan.toFetch();
        checkRoom(fetch);
        long total = plan.downloadBytes();
        long done = 0;
        List<Fetched> fetched = new ArrayList<>();
        for (int i = 0; i < fetch.size(); i++) {
            cancel.check();
            DownloadPlan.Item item = fetch.get(i);
            listener.started(item, i, fetch.size());
            Fetched one = fetchOne(item, listener, done, total, cancel);
            done += one.bytes();
            fetched.add(one);
            listener.verified(one);
        }
        return List.copyOf(fetched);
    }

    private void checkRoom(List<DownloadPlan.Item> fetch) throws DownloadException {
        long needed = fetch.stream().mapToLong(i -> i.file().sizeBytes()).sum() + DISK_MARGIN_BYTES;
        Set<Path> directories = new LinkedHashSet<>();
        fetch.forEach(item -> directories.add(item.target().getParent()));
        // Each directory's volume must hold the whole plan: a conservative test that never under-counts when targets
        // share a volume, which in the layout they always do.
        for (Path directory : directories) {
            OptionalLong free = freeSpace.usableBytes(directory);
            if (free.isPresent() && free.getAsLong() < needed) {
                throw new DownloadException(DownloadException.Reason.INSUFFICIENT_DISK, "the download needs "
                        + DownloadPlan.size(needed) + " free (with a margin) and " + directory + " has "
                        + DownloadPlan.size(free.getAsLong()));
            }
        }
    }

    private Fetched fetchOne(DownloadPlan.Item item, Listener listener, long planDone, long planTotal,
            CancelToken cancel) throws IOException {
        ModelCatalog.CatalogFile file = item.file();
        Path target = item.target();
        Files.createDirectories(target.getParent());
        Path part = target.resolveSibling(file.fileName() + ".part");
        Files.deleteIfExists(part);
        long started = System.nanoTime();
        List<String> hosts = new ArrayList<>();
        URI uri = admit(file.url());
        hosts.add(uri.getHost().toLowerCase(Locale.ROOT));
        boolean finished = false;
        try {
            for (int hop = 0; ; hop++) {
                cancel.check();
                HttpTransport.Response response = send(uri);
                int status = response.status();
                if (isRedirect(status)) {
                    Optional<String> location = response.header("location");
                    response.close();
                    if (hop >= MAX_REDIRECTS) {
                        throw new DownloadException(DownloadException.Reason.TOO_MANY_REDIRECTS, file.fileName()
                                + " was redirected more than " + MAX_REDIRECTS + " times");
                    }
                    URI next = resolveLocation(uri, location, file);
                    admit(next);
                    listener.redirected(item, uri.getHost(), next.getHost());
                    hosts.add(next.getHost().toLowerCase(Locale.ROOT));
                    uri = next;
                    continue;
                }
                try (response) {
                    if (status != 200) {
                        throw new DownloadException(DownloadException.Reason.HTTP_STATUS, file.fileName() + ": "
                                + printable(uri) + " answered HTTP " + status);
                    }
                    long bytes = stream(item, response, part, listener, planDone, planTotal, cancel);
                    move(part, target);
                    recordVerified(file, target);
                    finished = true;
                    return new Fetched(item, hosts, bytes, Duration.ofNanos(System.nanoTime() - started));
                }
            }
        } finally {
            if (!finished) {
                Files.deleteIfExists(part);
            }
        }
    }

    private HttpTransport.Response send(URI uri) throws IOException {
        try {
            return http.send(new HttpTransport.Request("GET", uri, Map.of("User-Agent", "Voidcraft-Lumen"),
                    Optional.empty(), HEADERS_TIMEOUT));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("interrupted while connecting to " + uri.getHost());
        }
    }

    private static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    private static URI resolveLocation(URI from, Optional<String> location, ModelCatalog.CatalogFile file)
            throws DownloadException {
        if (location.isEmpty() || location.get().isBlank()) {
            throw new DownloadException(DownloadException.Reason.BAD_REDIRECT, file.fileName()
                    + " was redirected nowhere by " + from.getHost());
        }
        try {
            // Hugging Face sends small files to a path on itself; resolving keeps that on the same, checked host.
            URI next = from.resolve(new URI(location.get().trim()));
            if (next.getHost() == null) {
                throw new DownloadException(DownloadException.Reason.BAD_REDIRECT, file.fileName()
                        + " was redirected to a location with no host");
            }
            return next;
        } catch (URISyntaxException | IllegalArgumentException malformed) {
            throw new DownloadException(DownloadException.Reason.BAD_REDIRECT, file.fileName()
                    + " was redirected to a malformed location by " + from.getHost());
        }
    }

    /**
     * Streams a body to the {@code .part} file, refusing it the moment it is longer than the catalog says, then checks
     * its size and hash. A cancel interrupts a read that is waiting on the network, and only while one is. The
     * transport's timeout covers only the wait for headers; a body that stalls part-way is ended by cancelling it.
     */
    private long stream(DownloadPlan.Item item, HttpTransport.Response response, Path part, Listener listener,
            long planDone, long planTotal, CancelToken cancel) throws IOException {
        ModelCatalog.CatalogFile file = item.file();
        Optional<String> declared = response.header("content-length");
        if (declared.isPresent()) {
            try {
                long length = Long.parseLong(declared.get().trim());
                if (length != file.sizeBytes()) {
                    throw new DownloadException(DownloadException.Reason.SIZE_MISMATCH, file.fileName()
                            + " is " + length + " bytes at its source, not the catalog's " + file.sizeBytes());
                }
            } catch (NumberFormatException ignored) {
                // A malformed length is not trusted either way; the bytes themselves are counted below.
            }
        }
        MessageDigest digest = sha256();
        Reader reader = new Reader(Thread.currentThread(), response);
        cancel.onCancel(reader::cancel);
        long received = 0;
        long reported = 0;
        try (FileChannel channel = FileChannel.open(part, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                OutputStream out = Channels.newOutputStream(channel)) {
            InputStream in = response.body();
            byte[] chunk = new byte[CHUNK];
            int read;
            while ((read = in.read(chunk)) >= 0) {
                cancel.check();
                received += read;
                if (received > file.sizeBytes()) {
                    throw new DownloadException(DownloadException.Reason.SIZE_MISMATCH, file.fileName()
                            + " ran past the catalog's " + file.sizeBytes() + " bytes");
                }
                digest.update(chunk, 0, read);
                out.write(chunk, 0, read);
                if (received - reported >= PROGRESS_STEP || received == file.sizeBytes()) {
                    reported = received;
                    listener.progress(item, received, planDone + received, planTotal);
                }
            }
            out.flush();
            channel.force(true);
        } catch (IOException failed) {
            cancel.check();
            throw failed;
        } finally {
            reader.finish();
        }
        cancel.check();
        if (received != file.sizeBytes()) {
            throw new DownloadException(DownloadException.Reason.SIZE_MISMATCH, file.fileName() + " ended after "
                    + received + " of " + file.sizeBytes() + " bytes");
        }
        String actual = HexFormat.of().formatHex(digest.digest());
        if (!actual.equals(file.sha256())) {
            throw new DownloadException(DownloadException.Reason.HASH_MISMATCH, file.fileName()
                    + " does not hash to the catalog's SHA-256; it was deleted");
        }
        return received;
    }

    /** Lets a cancel interrupt the downloading thread while, and only while, it is reading a body. */
    private static final class Reader {

        private final Thread thread;
        private final HttpTransport.Response response;
        private boolean reading = true;
        private boolean interrupted;

        Reader(Thread thread, HttpTransport.Response response) {
            this.thread = thread;
            this.response = response;
        }

        synchronized void cancel() {
            if (!reading) {
                return;
            }
            interrupted = true;
            thread.interrupt();
            try {
                response.close();
            } catch (IOException ignored) {
                // Closing is a second way to wake the read; the interrupt is the first.
            }
        }

        void finish() {
            boolean clear;
            synchronized (this) {
                reading = false;
                clear = interrupted;
            }
            if (clear) {
                // The interrupt was ours, to wake a read; it must not leak into whatever the thread does next.
                Thread.interrupted();
            }
        }
    }

    private static void move(Path part, Path target) throws IOException {
        try {
            Files.move(part, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException notAtomic) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** What is known of a file without reading it. */
    public enum Presence {
        /** Absent, or not its published size. */
        MISSING,
        /** Its published size, and recorded as verified at its present size and modification time. */
        VERIFIED,
        /** Its published size, but not verified as it is now: only hashing it says whether it is the file. */
        UNVERIFIED
    }

    /**
     * Says what is known of a file from its size and its {@code .verified} record alone: cheap enough for a screen,
     * which must never hash a 4.6 GB model while it draws.
     *
     * @param file the catalog's file
     * @param target where it belongs
     * @return what is known
     */
    public static Presence presence(ModelCatalog.CatalogFile file, Path target) {
        try {
            if (!Files.isRegularFile(target) || Files.size(target) != file.sizeBytes()) {
                return Presence.MISSING;
            }
            Path marker = target.resolveSibling(file.fileName() + VERIFIED_SUFFIX);
            if (Files.isRegularFile(marker)
                    && Files.readString(marker, StandardCharsets.US_ASCII).trim().equals(markerText(file, target))) {
                return Presence.VERIFIED;
            }
            return Presence.UNVERIFIED;
        } catch (IOException | RuntimeException unreadable) {
            return Presence.MISSING;
        }
    }

    /**
     * Checks a file against its SHA-256, hashing it only when its {@code .verified} record does not match its size and
     * modification time, and records it when it passes.
     *
     * @param file the catalog's file
     * @param target where it is
     * @param cancel stops hashing between chunks
     * @return whether it is the catalog's file
     * @throws IOException when it cannot be read
     */
    public static boolean verify(ModelCatalog.CatalogFile file, Path target, CancelToken cancel) throws IOException {
        return verifiedInPlace(file, target, cancel);
    }

    private static boolean verifiedInPlace(ModelCatalog.CatalogFile file, Path target, CancelToken cancel)
            throws IOException {
        if (!Files.isRegularFile(target) || Files.size(target) != file.sizeBytes()) {
            return false;
        }
        Path marker = target.resolveSibling(file.fileName() + VERIFIED_SUFFIX);
        if (Files.isRegularFile(marker)) {
            String recorded = Files.readString(marker, StandardCharsets.US_ASCII).trim();
            if (recorded.equals(markerText(file, target))) {
                return true;
            }
        }
        MessageDigest digest = sha256();
        byte[] chunk = new byte[CHUNK];
        try (InputStream in = Files.newInputStream(target)) {
            int read;
            while ((read = in.read(chunk)) >= 0) {
                cancel.check();
                digest.update(chunk, 0, read);
            }
        }
        if (!HexFormat.of().formatHex(digest.digest()).equals(file.sha256())) {
            return false;
        }
        recordVerified(file, target);
        return true;
    }

    private static String markerText(ModelCatalog.CatalogFile file, Path target) throws IOException {
        return file.sha256() + " " + Files.size(target) + " " + Files.getLastModifiedTime(target).toMillis();
    }

    private static void recordVerified(ModelCatalog.CatalogFile file, Path target) throws IOException {
        Path marker = target.resolveSibling(file.fileName() + VERIFIED_SUFFIX);
        Path temporary = target.resolveSibling(file.fileName() + VERIFIED_SUFFIX + ".tmp");
        Files.writeString(temporary, markerText(file, target) + "\n", StandardCharsets.US_ASCII);
        move(temporary, marker);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every JVM provides SHA-256", impossible);
        }
    }

    /** A URL without its query, which on a content-delivery redirect is a signature not worth printing. */
    private static String printable(URI uri) {
        return uri.getScheme() + "://" + uri.getHost() + (uri.getRawPath() == null ? "" : uri.getRawPath());
    }
}
