package dev.voidcraft.client.lumen.runtime;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lumen.CancelToken;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0136 D10: nothing is fetched without approval, from an unlisted host, or into place unverified. */
class DownloaderTest {

    private static final String COMMIT = "f7b96bb6bef5c5da4d3aa4f4e0498fbbf62dc78b";
    private static final byte[] TOKENS = "a 0\nb 1\nc 2\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] LICENCE = "Permission is hereby granted".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path temp;

    private final FakeTransport http = new FakeTransport();
    private final Downloader downloader = new Downloader(http, dir -> OptionalLong.of(1L << 40));

    private static ModelCatalog.CatalogFile file(String name, byte[] content) {
        return new ModelCatalog.CatalogFile(name,
                URI.create("https://huggingface.co/csukuangfj/kokoro/resolve/" + COMMIT + "/" + name),
                content.length, sha256(content), "Apache-2.0");
    }

    private DownloadPlan plan(ModelCatalog.CatalogFile... files) throws IOException {
        return downloader.plan(Downloader.Wanted.all(List.of(files), temp.resolve("models")), CancelToken.NONE);
    }

    @Test
    @DisplayName("the plan lists every file with its host, size and licence, and the total")
    void planDescribesEverything() throws IOException {
        DownloadPlan plan = plan(file("tokens.txt", TOKENS), file("LICENSE", LICENCE));
        assertEquals(2, plan.toFetch().size());
        assertEquals(TOKENS.length + LICENCE.length, plan.downloadBytes());
        List<String> lines = plan.describe();
        assertEquals(3, lines.size());
        String first = lines.get(0);
        assertTrue(first.contains("tokens.txt") && first.contains("huggingface.co") && first.contains("Apache-2.0")
                && first.contains(TOKENS.length + " bytes"), first);
        assertTrue(lines.get(2).startsWith("Total to download: 40 bytes in 2 files"), lines.get(2));
        assertTrue(http.requested.isEmpty(), "planning fetches nothing");
    }

    @Test
    @DisplayName("an approved file is followed through its redirects, verified, and moved into place")
    void downloadsThroughRedirects() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        URI cdn = URI.create("https://cas-bridge.xethub.hf.co/xet/abc?signature=secret-ish");
        http.redirect(tokens.url(), 302, cdn.toString());
        http.body(cdn, TOKENS);
        DownloadPlan plan = plan(tokens);
        List<String> heard = new ArrayList<>();
        List<Downloader.Fetched> fetched = downloader.download(plan, plan.approve(), new Downloader.Listener() {
            @Override
            public void redirected(DownloadPlan.Item item, String fromHost, String toHost) {
                heard.add(fromHost + "->" + toHost);
            }

            @Override
            public void progress(DownloadPlan.Item item, long fileBytes, long planBytes, long planTotal) {
                heard.add(fileBytes + "/" + planTotal);
            }
        }, CancelToken.NONE);
        assertEquals(List.of("huggingface.co", "cas-bridge.xethub.hf.co"), fetched.get(0).hosts());
        assertEquals(List.of("huggingface.co->cas-bridge.xethub.hf.co", TOKENS.length + "/" + TOKENS.length), heard);
        Path target = temp.resolve("models").resolve("tokens.txt");
        assertArrayEquals(TOKENS, Files.readAllBytes(target));
        assertFalse(Files.exists(target.resolveSibling("tokens.txt.part")));
        assertTrue(Files.exists(target.resolveSibling("tokens.txt.verified")));
        assertEquals("Voidcraft-Lumen", http.headers.get(0).get("User-Agent"));
    }

    @Test
    @DisplayName("a relative redirect, as Hugging Face sends for small files, stays on the host that sent it")
    void relativeRedirect() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        URI cached = URI.create("https://huggingface.co/api/resolve-cache/models/csukuangfj/kokoro/" + COMMIT
                + "/tokens.txt?etag=%22x%22");
        http.redirect(tokens.url(), 307, "/api/resolve-cache/models/csukuangfj/kokoro/" + COMMIT
                + "/tokens.txt?etag=%22x%22");
        http.body(cached, TOKENS);
        DownloadPlan plan = plan(tokens);
        List<Downloader.Fetched> fetched = downloader.download(plan, plan.approve(), Downloader.Listener.NONE,
                CancelToken.NONE);
        assertEquals(List.of("huggingface.co", "huggingface.co"), fetched.get(0).hosts());
        assertEquals(List.of(tokens.url(), cached), http.requested);
    }

    @Test
    @DisplayName("an approval is for one plan: another plan, even of the same files, is refused before any request")
    void approvalIsForOnePlan() throws IOException {
        DownloadPlan one = plan(file("tokens.txt", TOKENS));
        DownloadPlan other = plan(file("LICENSE", LICENCE));
        assertThrows(IllegalArgumentException.class,
                () -> downloader.download(other, one.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        DownloadPlan elsewhere = downloader.plan(Downloader.Wanted.all(List.of(file("tokens.txt", TOKENS)),
                temp.resolve("elsewhere")), CancelToken.NONE);
        assertThrows(IllegalArgumentException.class,
                () -> downloader.download(elsewhere, one.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        assertTrue(one.approve().covers(one));
        assertTrue(http.requested.isEmpty());
    }

    @Test
    @DisplayName("a redirect to a host not on the allowlist is refused, and that host is never asked")
    void unlistedHostRefused() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        http.redirect(tokens.url(), 302, "https://evil.example/tokens.txt");
        DownloadPlan plan = plan(tokens);
        Downloader.DownloadException refused = assertThrows(Downloader.DownloadException.class,
                () -> downloader.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        assertEquals(Downloader.DownloadException.Reason.HOST_NOT_ALLOWED, refused.reason());
        assertEquals(List.of(tokens.url()), http.requested);
        assertNothingLeft("tokens.txt");
    }

    @Test
    @DisplayName("a redirect down to plain HTTP, or to another port, is refused")
    void downgradeRefused() throws IOException {
        for (String location : List.of("http://huggingface.co/x/tokens.txt", "https://huggingface.co:8443/tokens.txt",
                "https://user@huggingface.co/tokens.txt")) {
            FakeTransport fake = new FakeTransport();
            ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
            fake.redirect(tokens.url(), 301, location);
            Downloader own = new Downloader(fake, dir -> OptionalLong.empty());
            DownloadPlan plan = own.plan(Downloader.Wanted.all(List.of(tokens), temp.resolve("m")), CancelToken.NONE);
            Downloader.DownloadException refused = assertThrows(Downloader.DownloadException.class,
                    () -> own.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE));
            assertEquals(Downloader.DownloadException.Reason.NOT_HTTPS, refused.reason(), location);
            assertEquals(1, fake.requested.size());
        }
    }

    @Test
    @DisplayName("five redirects are followed and a sixth is refused")
    void redirectLimit() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        URI at = tokens.url();
        for (int hop = 1; hop <= 6; hop++) {
            URI next = URI.create("https://huggingface.co/hop/" + hop + "/tokens.txt");
            http.redirect(at, 302, next.toString());
            at = next;
        }
        http.body(at, TOKENS);
        DownloadPlan plan = plan(tokens);
        Downloader.DownloadException refused = assertThrows(Downloader.DownloadException.class,
                () -> downloader.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        assertEquals(Downloader.DownloadException.Reason.TOO_MANY_REDIRECTS, refused.reason());
        assertEquals(6, http.requested.size(), "the original request and five redirects");

        FakeTransport five = new FakeTransport();
        at = tokens.url();
        for (int hop = 1; hop <= 5; hop++) {
            URI next = URI.create("https://huggingface.co/hop/" + hop + "/tokens.txt");
            five.redirect(at, 302, next.toString());
            at = next;
        }
        five.body(at, TOKENS);
        Downloader fiveHops = new Downloader(five, dir -> OptionalLong.empty());
        DownloadPlan again = fiveHops.plan(Downloader.Wanted.all(List.of(tokens), temp.resolve("five")),
                CancelToken.NONE);
        assertEquals(6, fiveHops.download(again, again.approve(), Downloader.Listener.NONE, CancelToken.NONE).get(0)
                .hosts().size());
    }

    @Test
    @DisplayName("bytes that do not hash to the catalog value are deleted, never moved into place")
    void hashMismatchDeletes() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        byte[] tampered = TOKENS.clone();
        tampered[0] = 'z';
        http.body(tokens.url(), tampered);
        DownloadPlan plan = plan(tokens);
        Downloader.DownloadException refused = assertThrows(Downloader.DownloadException.class,
                () -> downloader.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        assertEquals(Downloader.DownloadException.Reason.HASH_MISMATCH, refused.reason());
        assertNothingLeft("tokens.txt");
    }

    @Test
    @DisplayName("a body longer than the catalog size is cut off as soon as it runs past it")
    void overlongBodyStopsEarly() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        CountingStream endless = new CountingStream(10L << 20);
        http.route(tokens.url(), () -> new FakeResponse(200, Map.of(), endless));
        DownloadPlan plan = plan(tokens);
        Downloader.DownloadException refused = assertThrows(Downloader.DownloadException.class,
                () -> downloader.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        assertEquals(Downloader.DownloadException.Reason.SIZE_MISMATCH, refused.reason());
        assertTrue(endless.served <= TOKENS.length + (1L << 20), "it read at most one chunk too far");
        assertNothingLeft("tokens.txt");
    }

    @Test
    @DisplayName("a declared length that differs from the catalog is refused before any byte is read")
    void declaredLengthChecked() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        CountingStream body = new CountingStream(TOKENS.length + 5);
        http.route(tokens.url(), () -> new FakeResponse(200, Map.of("content-length", "17"), body));
        DownloadPlan plan = plan(tokens);
        Downloader.DownloadException refused = assertThrows(Downloader.DownloadException.class,
                () -> downloader.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        assertEquals(Downloader.DownloadException.Reason.SIZE_MISMATCH, refused.reason());
        assertEquals(0, body.served);
    }

    @Test
    @DisplayName("a truncated body and an error status are failures that leave nothing behind")
    void truncatedAndErrors() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        http.body(tokens.url(), new byte[] {'a', ' '});
        DownloadPlan plan = plan(tokens);
        assertEquals(Downloader.DownloadException.Reason.SIZE_MISMATCH, assertThrows(
                Downloader.DownloadException.class, () -> downloader.download(plan, plan.approve(),
                        Downloader.Listener.NONE, CancelToken.NONE)).reason());
        assertNothingLeft("tokens.txt");
        http.route(tokens.url(), () -> new FakeResponse(404, Map.of(), new ByteArrayInputStream(new byte[0])));
        assertEquals(Downloader.DownloadException.Reason.HTTP_STATUS, assertThrows(
                Downloader.DownloadException.class, () -> downloader.download(plan, plan.approve(),
                        Downloader.Listener.NONE, CancelToken.NONE)).reason());
        assertNothingLeft("tokens.txt");
    }

    @Test
    @DisplayName("a disk without room for the plan is refused before the first request")
    void diskCheckedFirst() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        http.body(tokens.url(), TOKENS);
        Downloader cramped = new Downloader(http, dir -> OptionalLong.of(Downloader.DISK_MARGIN_BYTES));
        DownloadPlan plan = cramped.plan(Downloader.Wanted.all(List.of(tokens), temp.resolve("models")),
                CancelToken.NONE);
        Downloader.DownloadException refused = assertThrows(Downloader.DownloadException.class,
                () -> cramped.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE));
        assertEquals(Downloader.DownloadException.Reason.INSUFFICIENT_DISK, refused.reason());
        assertTrue(http.requested.isEmpty());
    }

    @Test
    @DisplayName("a file already in place and matching is not fetched again; one that does not match is")
    void presentFilesAreSkipped() throws IOException {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        ModelCatalog.CatalogFile licence = file("LICENSE", LICENCE);
        Path models = Files.createDirectories(temp.resolve("models"));
        Files.write(models.resolve("tokens.txt"), TOKENS);
        byte[] wrong = LICENCE.clone();
        wrong[0] = 'X';
        Files.write(models.resolve("LICENSE"), wrong);
        DownloadPlan plan = plan(tokens, licence);
        assertEquals(List.of(DownloadPlan.Status.PRESENT, DownloadPlan.Status.FETCH),
                plan.items().stream().map(DownloadPlan.Item::status).toList());
        assertTrue(plan.describe().get(0).endsWith("(already downloaded)"));
        assertEquals(LICENCE.length, plan.downloadBytes());
        http.body(licence.url(), LICENCE);
        downloader.download(plan, plan.approve(), Downloader.Listener.NONE, CancelToken.NONE);
        assertEquals(List.of(licence.url()), http.requested);
        assertArrayEquals(LICENCE, Files.readAllBytes(models.resolve("LICENSE")));
        assertTrue(plan(tokens, licence).toFetch().isEmpty(), "both are recorded as verified now");
    }

    @Test
    @DisplayName("cancelling mid-transfer wakes the read, deletes the .part file and leaves no interrupt behind")
    void cancelDeletesPart() throws Exception {
        ModelCatalog.CatalogFile tokens = file("tokens.txt", TOKENS);
        CountDownLatch reading = new CountDownLatch(1);
        InputStream stalls = new InputStream() {
            private boolean first = true;

            @Override
            public int read() {
                throw new UnsupportedOperationException();
            }

            @Override
            public int read(byte[] buffer, int offset, int length) throws IOException {
                if (first) {
                    first = false;
                    buffer[offset] = TOKENS[0];
                    return 1;
                }
                reading.countDown();
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException interrupted) {
                    throw new InterruptedIOException("woken");
                }
                return -1;
            }
        };
        http.route(tokens.url(), () -> new FakeResponse(200, Map.of(), stalls));
        DownloadPlan plan = plan(tokens);
        CancelToken cancel = new CancelToken();
        Thread canceller = new Thread(() -> {
            try {
                if (reading.await(10, TimeUnit.SECONDS)) {
                    cancel.cancel();
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        canceller.start();
        long started = System.nanoTime();
        assertThrows(CancelToken.CancelledException.class,
                () -> downloader.download(plan, plan.approve(), Downloader.Listener.NONE, cancel));
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(10), "the blocked read was woken");
        assertFalse(Thread.currentThread().isInterrupted(), "the wake-up interrupt does not leak");
        canceller.join();
        assertNothingLeft("tokens.txt");
    }

    @Test
    @DisplayName("the allowlist is exact hosts plus subdomains of the two Hugging Face domains and ModelScope's")
    void allowlist() {
        for (String host : List.of("github.com", "objects.githubusercontent.com",
                "release-assets.githubusercontent.com", "huggingface.co", "files.pythonhosted.org",
                "cdn-lfs.huggingface.co", "us.aws.cdn.hf.co", "cas-bridge.xethub.hf.co", "GitHub.com",
                "www.modelscope.cn", "cdn-lfs-cn-1.modelscope.cn")) {
            assertTrue(Downloader.allowedHost(host), host);
        }
        for (String host : List.of("evilgithub.com", "github.com.evil.example", "huggingface.co.", "evilhf.co",
                "hf.co", "pythonhosted.org", "raw.githubusercontent.com", "", "xhuggingface.co", "modelscope.cn",
                "evilmodelscope.cn", "modelscope.cn.evil.example")) {
            assertFalse(Downloader.allowedHost(host), host);
        }
    }

    private void assertNothingLeft(String name) throws IOException {
        Path models = temp.resolve("models");
        assertFalse(Files.exists(models.resolve(name)), "nothing unverified is in place");
        assertFalse(Files.exists(models.resolve(name + ".part")), "the part file is deleted");
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** A body of zero bytes that counts how many it served. */
    private static final class CountingStream extends InputStream {

        private final long size;
        private long served;

        CountingStream(long size) {
            this.size = size;
        }

        @Override
        public int read() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            if (served >= size) {
                return -1;
            }
            int n = (int) Math.min(length, size - served);
            served += n;
            return n;
        }
    }

    private record FakeResponse(int status, Map<String, String> headers, InputStream stream)
            implements HttpTransport.Response {

        @Override
        public Optional<String> header(String name) {
            Map<String, String> folded = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            folded.putAll(headers);
            return Optional.ofNullable(folded.get(name));
        }

        @Override
        public InputStream body() {
            return stream;
        }

        @Override
        public void close() throws IOException {
            stream.close();
        }
    }

    /** Answers each URI from a script and records what was asked. */
    private static final class FakeTransport implements HttpTransport {

        final List<URI> requested = new CopyOnWriteArrayList<>();
        final List<Map<String, String>> headers = new CopyOnWriteArrayList<>();
        private final Map<URI, Supplier<FakeResponse>> routes = new ConcurrentHashMap<>();

        void route(URI uri, Supplier<FakeResponse> response) {
            routes.put(uri, response);
        }

        void redirect(URI from, int status, String location) {
            route(from, () -> new FakeResponse(status, Map.of("Location", location),
                    new ByteArrayInputStream(new byte[0])));
        }

        void body(URI uri, byte[] content) {
            route(uri, () -> new FakeResponse(200, Map.of("Content-Length", Integer.toString(content.length)),
                    new ByteArrayInputStream(content)));
        }

        @Override
        public Response send(Request request) throws IOException {
            requested.add(request.uri());
            headers.add(request.headers());
            Supplier<FakeResponse> route = routes.get(request.uri());
            if (route == null) {
                throw new IOException("no route to " + request.uri());
            }
            return route.get();
        }
    }
}
