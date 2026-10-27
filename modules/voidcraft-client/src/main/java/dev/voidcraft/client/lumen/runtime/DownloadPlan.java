package dev.voidcraft.client.lumen.runtime;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Exactly what a download would fetch, shown to the player before anything is fetched (ADR-0136 D10): every file, the
 * host it starts at, its size and its licence, and the total. Files already present whose bytes hash to the catalog's
 * value are listed as present and are not fetched again.
 *
 * <p>A plan is immutable, and the only way to download it is with an {@link Approval} made from it by
 * {@link #approve()}, the call the settings screen makes when the player presses "Download". The approval carries the
 * plan's fingerprint, a SHA-256 over every file's URL, target, size, hash and licence, so approving one plan never
 * authorises another, and a plan cannot be changed after it was approved.
 */
public final class DownloadPlan {

    /** What will happen to one file. */
    public enum Status {
        /** It will be downloaded. */
        FETCH,
        /** It is already present and verified, and will be left alone. */
        PRESENT
    }

    /**
     * One file in the plan.
     *
     * @param file the catalog file
     * @param target where it is saved
     * @param status whether it is fetched
     */
    public record Item(ModelCatalog.CatalogFile file, Path target, Status status) {

        public Item {
            Objects.requireNonNull(file, "file");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(status, "status");
            target = target.toAbsolutePath().normalize();
            if (!target.getFileName().toString().equals(file.fileName())) {
                throw new IllegalArgumentException("a file is saved under its catalog name: " + target);
            }
        }

        /** @return the host its download starts at */
        public String host() {
            return file.host();
        }
    }

    /** The player's consent to one plan, and to nothing else. */
    public static final class Approval {

        private final String fingerprint;

        private Approval(String fingerprint) {
            this.fingerprint = fingerprint;
        }

        /** @return the fingerprint of the plan it approves */
        public String fingerprint() {
            return fingerprint;
        }

        /**
         * @param plan a plan
         * @return whether this approval was made from exactly that plan
         */
        public boolean covers(DownloadPlan plan) {
            return MessageDigest.isEqual(fingerprint.getBytes(StandardCharsets.US_ASCII),
                    plan.fingerprint().getBytes(StandardCharsets.US_ASCII));
        }
    }

    private final List<Item> items;
    private final String fingerprint;

    DownloadPlan(List<Item> items) {
        this.items = List.copyOf(items);
        this.fingerprint = fingerprintOf(this.items);
    }

    /** @return every file, fetched or present, in download order */
    public List<Item> items() {
        return items;
    }

    /** @return the files that will be downloaded */
    public List<Item> toFetch() {
        return items.stream().filter(i -> i.status() == Status.FETCH).toList();
    }

    /** @return the files already present and verified */
    public List<Item> present() {
        return items.stream().filter(i -> i.status() == Status.PRESENT).toList();
    }

    /** @return the bytes that will be downloaded */
    public long downloadBytes() {
        return toFetch().stream().mapToLong(i -> i.file().sizeBytes()).sum();
    }

    /** @return the plan's fingerprint */
    public String fingerprint() {
        return fingerprint;
    }

    /**
     * The player's consent to this plan. Call it only when the player has seen {@link #describe()} and agreed.
     *
     * @return the approval
     */
    public Approval approve() {
        return new Approval(fingerprint);
    }

    /** @return what the approval dialog lists: one line per file, then the total */
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        for (Item item : items) {
            ModelCatalog.CatalogFile file = item.file();
            lines.add(file.fileName() + "  " + size(file.sizeBytes()) + "  from " + item.host() + "  licence "
                    + file.licence() + (item.status() == Status.PRESENT ? "  (already downloaded)" : ""));
        }
        lines.add("Total to download: " + size(downloadBytes()) + " in " + toFetch().size()
                + (toFetch().size() == 1 ? " file" : " files"));
        return lines;
    }

    /**
     * @param bytes a size
     * @return it in the unit a player reads at a glance
     */
    static String size(long bytes) {
        if (bytes >= 1_000_000_000L) {
            return String.format(Locale.ROOT, "%.2f GB", bytes / 1e9);
        }
        if (bytes >= 1_000_000L) {
            return String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
        }
        if (bytes >= 1_000L) {
            return String.format(Locale.ROOT, "%.1f kB", bytes / 1e3);
        }
        return bytes + " bytes";
    }

    private static String fingerprintOf(List<Item> items) {
        StringBuilder canonical = new StringBuilder();
        for (Item item : items) {
            ModelCatalog.CatalogFile file = item.file();
            canonical.append(item.status()).append('\n').append(file.url()).append('\n').append(item.target())
                    .append('\n').append(file.sizeBytes()).append('\n').append(file.sha256()).append('\n')
                    .append(file.licence()).append('\n');
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every JVM provides SHA-256", impossible);
        }
    }
}
