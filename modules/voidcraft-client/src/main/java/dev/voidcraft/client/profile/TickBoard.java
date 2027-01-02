package dev.voidcraft.client.profile;

import dev.voidcraft.contract.profile.ProfileFrame;
import dev.voidcraft.contract.profile.TickOverview;
import dev.voidcraft.contract.profile.TickSummary;
import dev.voidcraft.model.profile.TickWork;
import java.util.List;
import java.util.Optional;

/** Everything the overlay and dashboard draw, read from the frames the server sent. Client thread only. */
public final class TickBoard {
    public enum State { OFF, UNSUPPORTED, WARMING, LIVE, PAUSED, FROZEN, STALE, DENIED }

    /** One system, or (with {@code work == null}) one family. */
    public record Line(TickWork work, SystemFamily family, double ms, double peakMs, double share, boolean pinned) { }

    public record ShipLine(int id, String name, double ms, double peakMs, double share, List<Line> top) { }

    public record Budget(double minecraftMs, double voidcraftMs, double otherMs, double totalMs, double freeMs) { }

    public void expect(int requestId) { }

    public void follow(int requestId) { }

    public void accept(ProfileFrame frame, long now) { }

    public void clear() { }

    public State state(long now) {
        return State.WARMING;
    }

    public void limited(boolean summaryOnly) { }

    public List<Line> systems(OverlaySettings settings) {
        return List.of();
    }

    public double systemsRestMs(OverlaySettings settings) {
        return 0;
    }

    public List<Line> allSystems() {
        return List.of();
    }

    public List<Line> allFamilies() {
        return List.of();
    }

    public List<ShipLine> ships(int limit) {
        return List.of();
    }

    public int shipCount() {
        return 0;
    }

    public double shipsRestMs(int limit) {
        return 0;
    }

    public Optional<Budget> budget() {
        return Optional.empty();
    }

    public Optional<TickSummary> summary() {
        return Optional.empty();
    }

    public List<TickOverview.Tick> ticks(int seconds) {
        return List.of();
    }

    public Optional<TickOverview> overview() {
        return Optional.empty();
    }

    public boolean limited() {
        return false;
    }

    public void freeze(boolean on) { }

    public boolean frozen() {
        return false;
    }
}
