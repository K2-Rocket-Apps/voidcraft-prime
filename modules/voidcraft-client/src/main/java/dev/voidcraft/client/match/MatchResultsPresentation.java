package dev.voidcraft.client.match;

import dev.voidcraft.contract.match.MatchResultsProjection;
import dev.voidcraft.model.match.MatchResults.Family;
import dev.voidcraft.model.match.MatchResults.Role;
import dev.voidcraft.model.match.MatchResults.Totals;
import dev.voidcraft.model.match.MatchResults.WeaponCount;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The same public statistical tables for either side, with full exact values and no client-derived score. */
public final class MatchResultsPresentation {
    private static final String PREFIX = "voidcraft.match.results.";

    public enum Page { SUMMARY, SHIPS, CREW }

    /** Labels are lang keys unless literalLabel; headings span the full row. */
    public record Row(String label, String value, boolean literalLabel, boolean heading) {
    }

    public record Team(int side, int ships, Totals totals) { }
    public record Mvp(String label, String name, int actorIndex) { }
    public record Summary(String headline, String reason, int winner, List<Team> teams, List<Mvp> awards) { }
    public record TableRow(int index, String name, String secondary, int side, Totals totals) { }

    private MatchResultsPresentation() {
    }

    /** Compact overview counters; the exact value remains in the detail row and hover text. */
    public static String compact(long value) {
        if (value < 0) { throw new IllegalArgumentException("a result counter cannot be negative"); }
        String[] suffix = {"", "k", "M", "B", "T", "P", "E"};
        BigDecimal number = BigDecimal.valueOf(value);
        int unit = 0;
        while (number.compareTo(BigDecimal.valueOf(1000)) >= 0 && unit < suffix.length - 1) {
            number = number.movePointLeft(3);
            unit++;
        }
        return number.setScale(2, RoundingMode.DOWN).stripTrailingZeros().toPlainString() + suffix[unit];
    }

    /** Resolve only an unambiguous public human name; no UUID or hidden crew identity is needed. */
    public static int viewerSide(MatchResultsProjection result, String profileName) {
        var matches = result.actors().stream().filter(actor -> !actor.ai() && actor.side() >= 0
                && actor.name().equals(profileName)).toList();
        return matches.size() == 1 ? matches.get(0).side() : -1;
    }

    /** A viewer-relative label for the server's winner, never a client decision about victory. */
    public static String verdict(MatchResultsProjection result, int viewerSide) {
        if (viewerSide < -1 || viewerSide > 1) { throw new IllegalArgumentException("invalid viewing team"); }
        if (!result.outcome().equals("VICTORY")) { return result.outcome(); }
        // Spectators and unresolved viewers get a neutral label; the headline still names the winning team.
        if (viewerSide < 0) { return "COMPLETE"; }
        return result.winner() == viewerSide ? "VICTORY" : "DEFEAT";
    }

    public static String mode(MatchResultsProjection result) {
        String name = result.definition().split(";", 2)[0];
        return name.equals("alpha-fleet-battle") ? "FLEET BATTLE" : name;
    }

    public static long shots(Totals totals) {
        return totals.weapons().stream().mapToLong(WeaponCount::shots).sum();
    }

    public static long hits(Totals totals) {
        return totals.weapons().stream().mapToLong(WeaponCount::hits).sum();
    }

    public static Summary summary(MatchResultsProjection result) {
        List<Team> teams = new ArrayList<>();
        for (int side = 0; side < 2; side++) {
            int team = side;
            Totals totals = result.sides().stream().filter(row -> row.side() == team).findFirst()
                    .map(row -> row.totals()).orElse(Totals.zero());
            teams.add(new Team(side, (int) result.ships().stream().filter(row -> row.side() == team).count(), totals));
        }
        List<Mvp> awards = new ArrayList<>();
        for (boolean engineering : List.of(false, true)) {
            for (boolean ai : List.of(false, true)) {
                var award = result.awards().stream().filter(row -> result.actors().get(row.actorIndex()).ai() == ai
                        && row.title().toLowerCase(Locale.ROOT).contains("engineering") == engineering).findFirst();
                String key = PREFIX + (ai ? "ai_" : "human_") + (engineering ? "engineering" : "combat");
                awards.add(new Mvp(key, award.map(row -> result.actors().get(row.actorIndex()).name()).orElse(""),
                        award.map(row -> row.actorIndex()).orElse(-1)));
            }
        }
        String headline = result.outcome().equals("VICTORY") ? "TEAM " + side(result.winner()) + " WINS"
                : result.outcome().equals("DRAW") ? "DRAW" : "MATCH " + result.outcome();
        return new Summary(headline, result.cause(), result.winner(), List.copyOf(teams), List.copyOf(awards));
    }

    public static List<TableRow> table(MatchResultsProjection result, Page page) {
        var rows = new ArrayList<TableRow>();
        if (page == Page.SHIPS) {
            for (var ship : result.ships()) {
                rows.add(new TableRow(ship.index(), ship.name(), ship.status(), ship.side(), ship.totals()));
            }
        } else if (page == Page.CREW) {
            for (int index = 0; index < result.actors().size(); index++) {
                var actor = result.actors().get(index);
                String kind = actor.ai() ? "AI" : "Human";
                String ship = actor.ship() < 0 ? "Spectator" : result.ships().get(actor.ship()).name();
                rows.add(new TableRow(index, actor.name(), kind + " · " + ship, actor.side(), actor.totals()));
            }
        }
        return List.copyOf(rows);
    }

    public static List<Row> details(MatchResultsProjection result, Page page, int index) {
        var rows = new ArrayList<Row>();
        switch (page) {
            case SUMMARY -> throw new IllegalArgumentException("the summary has cards, not a selected row");
            case SHIPS -> {
                var ship = result.ships().get(index);
                heading(rows, ship.name(), true);
                row(rows, "side", side(ship.side()));
                row(rows, "status", ship.status());
                totals(rows, ship.totals(), false);
            }
            case CREW -> {
                var actor = result.actors().get(index);
                heading(rows, actor.name(), true);
                row(rows, "operator", actor.ai() ? "AI" : "Human");
                row(rows, "side", actor.side() < 0 ? "Spectator" : side(actor.side()));
                row(rows, "ship", actor.ship() < 0 ? "—" : result.ships().get(actor.ship()).name());
                totals(rows, actor.totals(), true);
                for (Role role : Role.values()) {
                    row(rows, "role_" + role.name().toLowerCase(Locale.ROOT),
                            time(actor.roleTicks().getOrDefault(role, 0L)));
                }
            }
        }
        return List.copyOf(rows);
    }

    private static void totals(List<Row> rows, Totals totals, boolean crew) {
        row(rows, "shield_dealt", Long.toString(totals.shieldDealt()));
        row(rows, "hull_dealt", Long.toString(totals.hullDealt()));
        row(rows, crew ? "shield_share" : "shield_taken", Long.toString(totals.shieldTaken()));
        row(rows, crew ? "hull_share" : "hull_taken", Long.toString(totals.hullTaken()));
        row(rows, "kills", Integer.toString(totals.kills()));
        row(rows, "assists", Integer.toString(totals.assists()));
        row(rows, "disables", Integer.toString(totals.disables()));
        row(rows, "destructions", Integer.toString(totals.destructions()));
        row(rows, "repairs", Integer.toString(totals.repairs()));
        row(rows, "alive", time(totals.aliveTicks()));
        for (Family family : Family.values()) {
            WeaponCount weapon = totals.weapons().stream().filter(count -> count.family() == family).findFirst()
                    .orElse(new WeaponCount(family, 0, 0));
            row(rows, family.name().toLowerCase(Locale.ROOT), weapon.shots() + " / " + weapon.hits());
        }
    }

    private static String side(int side) {
        return side == 0 ? "A" : "B";
    }

    private static String time(long ticks) {
        return BigDecimal.valueOf(ticks).divide(BigDecimal.valueOf(20)).stripTrailingZeros().toPlainString() + " s";
    }

    private static void heading(List<Row> rows, String label, boolean literal) {
        rows.add(new Row(literal ? label : PREFIX + label, "", literal, true));
    }

    private static void row(List<Row> rows, String key, String value) {
        rows.add(new Row(PREFIX + key, value, false, false));
    }
}
