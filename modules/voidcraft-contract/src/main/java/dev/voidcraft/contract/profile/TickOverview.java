package dev.voidcraft.contract.profile;

import dev.voidcraft.model.profile.TickWork;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

/**
 * Everything the overlay shows for one interval, in microseconds per tick. Ship ids are profiler aliases and never
 * simulation identifiers; a system id is a {@link TickWork} ordinal and a phase id is 0 to 10.
 *
 * <p>{@code minecraftUs + skiesUs + voidcraftUs + otherUs == wallUs} and {@code shipsUs + sharedUs == voidcraftUs}
 * exactly: the server derives the last term of each as the remainder. {@code skiesUs} is Valkyrien Skies 2's own work
 * on the server thread, and {@code minecraftUs} no longer holds it. Listed rows are rounded down, so a list never sums
 * to more than its total.
 */
public record TickOverview(int ticks, int solves, int wallUs, int cpuUs, int gcUs,
        int minecraftUs, int skiesUs, int voidcraftUs, int otherUs,
        int shipsUs, int sharedUs,
        List<Work> systems,
        List<Ship> ships, int moreShips, int moreShipsUs,
        List<Work> phases,
        List<Tick> recent,
        Optional<Focus> focus) {
    /** The costliest ships a frame lists by name. */
    public static final int SHIPS = 32;
    /** The newest ticks a frame carries. */
    public static final int RECENT = 64;
    /** The systems listed under each ship. */
    public static final int TOP = 3;
    /** P0 to P10. */
    public static final int PHASES = 11;
    /** The longest ship name, in UTF-8 bytes. */
    public static final int NAME_BYTES = 32;
    /** A bound on {@code moreShips}, far above anything the ledger tracks. */
    public static final int MAX_MORE_SHIPS = 65_535;

    public TickOverview {
        systems = List.copyOf(systems);
        ships = List.copyOf(ships);
        phases = List.copyOf(phases);
        recent = List.copyOf(recent);
        if (focus == null || ticks < 0 || solves < 0 || solves > ticks || wallUs < 0 || cpuUs < -1 || gcUs < 0
                || minecraftUs < 0 || skiesUs < 0 || voidcraftUs < 0 || otherUs < 0 || shipsUs < 0 || sharedUs < 0
                || (long) minecraftUs + skiesUs + voidcraftUs + otherUs != wallUs
                || (long) shipsUs + sharedUs != voidcraftUs
                || moreShips < 0 || moreShips > MAX_MORE_SHIPS || moreShipsUs < 0
                || moreShips == 0 && moreShipsUs != 0
                || ships.size() > SHIPS || ships.size() < SHIPS && moreShips != 0
                || recent.size() > Math.min(RECENT, ticks)) {
            throw new IllegalArgumentException("invalid tick overview");
        }
        works(systems, TickWork.values().length, ticks, voidcraftUs);
        works(phases, PHASES, ticks, voidcraftUs);
        long listed = shipRows(ships, true) + (long) moreShipsUs;
        if (listed > shipsUs) {
            throw new IllegalArgumentException("ships exceed their total");
        }
        focus.ifPresent(f -> {
            for (var w : f.systems()) {
                if (w.active() > ticks) {
                    throw new IllegalArgumentException("focused system active too often");
                }
            }
        });
    }

    private static void works(List<Work> rows, int ids, int ticks, long total) {
        var seen = new HashSet<Integer>();
        long sum = 0;
        int previous = Integer.MAX_VALUE;
        for (var row : rows) {
            if (row.id() >= ids || !seen.add(row.id()) || row.active() > ticks || row.meanUs() > previous) {
                throw new IllegalArgumentException("invalid timing rows");
            }
            previous = row.meanUs();
            sum += row.meanUs();
        }
        if (sum > total) {
            throw new IllegalArgumentException("rows exceed their total");
        }
    }

    private static long shipRows(List<Ship> rows, boolean tops) {
        var seen = new HashSet<Integer>();
        long sum = 0;
        int previous = Integer.MAX_VALUE;
        for (var row : rows) {
            if (!seen.add(row.id()) || row.meanUs() > previous || !tops && !row.top().isEmpty()) {
                throw new IllegalArgumentException("invalid ship rows");
            }
            previous = row.meanUs();
            sum += row.meanUs();
        }
        return sum;
    }

    /** One system or phase over the interval. */
    public record Work(int id, int meanUs, int peakUs, int calls, int active) {
        public Work {
            if (id < 0 || meanUs < 0 || peakUs < meanUs || calls < 0 || active < 0) {
                throw new IllegalArgumentException("invalid timing row");
            }
        }
    }

    /** One system's share of a ship. */
    public record Share(int work, int meanUs) {
        public Share {
            if (work < 0 || work >= TickWork.values().length || meanUs < 0) {
                throw new IllegalArgumentException("invalid ship share");
            }
        }
    }

    /** One ship. {@code name} is empty when the engine gave her none. */
    public record Ship(int id, String name, int meanUs, int peakUs, List<Share> top) {
        public Ship {
            top = List.copyOf(top);
            if (id <= 0 || name == null || !name.equals(cleanName(name)) || meanUs < 0 || peakUs < meanUs
                    || top.size() > TOP) {
                throw new IllegalArgumentException("invalid ship row");
            }
            var seen = new HashSet<Integer>();
            long sum = 0;
            int previous = Integer.MAX_VALUE;
            for (var share : top) {
                if (!seen.add(share.work()) || share.meanUs() > previous) {
                    throw new IllegalArgumentException("invalid ship shares");
                }
                previous = share.meanUs();
                sum += share.meanUs();
            }
            if (sum > meanUs) {
                throw new IllegalArgumentException("shares exceed the ship");
            }
        }
    }

    /**
     * One completed tick, raw: wall, Minecraft's time (outside Voidcraft and Valkyrien Skies 2), Valkyrien Skies 2's
     * own work, and Voidcraft's measured work. What the three leave of the wall was measured as nobody's.
     */
    public record Tick(int wallUs, int minecraftUs, int skiesUs, int voidcraftUs) {
        public Tick {
            if (minecraftUs < 0 || skiesUs < 0 || voidcraftUs < 0
                    || (long) minecraftUs + skiesUs + voidcraftUs > wallUs) {
                throw new IllegalArgumentException("invalid tick");
            }
        }
    }

    /** The selected ship (her systems) or system (its ships). */
    public record Focus(FocusKind kind, int id, String name, int meanUs, int peakUs, int sharedUs,
            List<Work> systems, List<Ship> ships) {
        public Focus {
            systems = List.copyOf(systems);
            ships = List.copyOf(ships);
            if (kind == null || kind == FocusKind.NONE || name == null || !name.equals(cleanName(name))
                    || meanUs < 0 || peakUs < meanUs || sharedUs < 0 || sharedUs > meanUs
                    || kind == FocusKind.SHIP && (id <= 0 || sharedUs != 0 || !ships.isEmpty())
                    || kind == FocusKind.SYSTEM && (id < 0 || id >= TickWork.values().length || !name.isEmpty()
                    || !systems.isEmpty() || ships.size() > SHIPS)) {
                throw new IllegalArgumentException("invalid focus");
            }
            works(systems, TickWork.values().length, Integer.MAX_VALUE, meanUs);
            if (shipRows(ships, false) + sharedUs > meanUs) {
                throw new IllegalArgumentException("focused ships exceed the system");
            }
        }
    }

    /**
     * The name as this channel carries it: no control or format characters, no formatting code (a section sign and
     * the character after it), no private-use character or broken surrogate,
     * trimmed, and at most {@link #NAME_BYTES} UTF-8 bytes, cut at a character boundary.
     *
     * @param raw any text, or null
     * @return the name, possibly empty
     */
    public static String cleanName(String raw) {
        if (raw == null) {
            return "";
        }
        var out = new StringBuilder(Math.min(raw.length(), NAME_BYTES));
        int bytes = 0;
        String text = raw.strip();
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            if (c == 0xa7) {
                // A formatting code: the sign and the code after it.
                if (i < text.length()) {
                    i += Character.charCount(text.codePointAt(i));
                }
                continue;
            }
            if (dropped(c)) {
                continue;
            }
            int size = new String(Character.toChars(c)).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > NAME_BYTES) {
                break;
            }
            bytes += size;
            out.appendCodePoint(c);
        }
        return out.toString().strip();
    }

    /** A fixed set, so that a client on another JDK's Unicode tables judges a name exactly as the server did. */
    private static boolean dropped(int c) {
        return c < 0x20 || c >= 0x7f && c <= 0x9f || c == 0xa7 || c == 0xad
                || c >= 0xd800 && c <= 0xdfff || c >= 0xe000 && c <= 0xf8ff || c >= 0xf0000
                || c == 0x061c || c == 0x180e || c >= 0x200b && c <= 0x200f || c >= 0x2028 && c <= 0x202e
                || c >= 0x2060 && c <= 0x206f || c == 0xfeff || c >= 0xfff9 && c <= 0xfffb
                || c >= 0xe0000 && c <= 0xe007f;
    }
}
