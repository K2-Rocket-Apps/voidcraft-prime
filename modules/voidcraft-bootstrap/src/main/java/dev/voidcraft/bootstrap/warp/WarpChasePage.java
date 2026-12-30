package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.contract.warp.WarpChaseProjection;
import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/**
 * ADR-0187 C9: the Helm chase page, built from what a crew's own warp scanner last read and from their pursuit. Pure:
 * the runtime gathers the inputs on the server thread once a second.
 *
 * <p>What it may show is what the picture shows: a forming field's drive, lane, time and (from a capital scanner up)
 * her set and top factor as her class reads them, and a departed wake's drive and factor (a wake records both). A
 * field whose factor is read carries SLIPSTREAM's sum, her chase factor against yours, before she has gone: NOT_FASTER
 * when hers is as high as yours, else NOT_GONE_YET, because when and where the catch comes is reckoned in her lane.
 * The one chased is shown from the server's own reckoning, the numbers that decide the join (ADR-0187 C4): her crew
 * read her lane to order the chase, and the reckoning is what they chase by.
 */
final class WarpChasePage {

    /** A forming field's row. */
    static final String FIELD = "Warp field";
    /** A departed wake's row. */
    static final String WAKE = "Departed wake";
    /** The one chased. */
    static final String CHASED = "In pursuit";

    private WarpChasePage() {
    }

    /**
     * The crew's pursuit, as the page shows it.
     *
     * @param handle the handle it was ordered by
     * @param side the side chosen
     * @param join how it stands
     * @param row her row, from {@link #pursuedRow}
     */
    record Pursued(int handle, WarpChaseProjection.Side side, Warp.ChaseJoin join, WarpChaseProjection.Row row) {
        Pursued {
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(join, "join");
            Objects.requireNonNull(row, "row");
            if (join == Warp.ChaseJoin.NONE || row.handle() != handle) {
                throw new IllegalArgumentException("a pursuit is a chase of the ship its row names");
            }
        }
    }

    /**
     * @param picture the crew's latest scanner picture, empty when their ship is not read
     * @param pursued their pursuit, if they have one
     * @param wakeFactor a departed wake's factor by its handle, 0 when not known
     * @param yours their own chase factor
     * @param mates how many ships share the chased ship's bubble, hers counted; 0 with no chase
     * @param cap how many one bubble may hold
     * @return the page
     */
    static WarpChaseProjection build(Optional<WarpScanProjection> picture, Optional<Pursued> pursued,
            IntUnaryOperator wakeFactor, int yours, int mates, int cap) {
        Objects.requireNonNull(picture, "picture");
        Objects.requireNonNull(pursued, "pursued");
        Objects.requireNonNull(wakeFactor, "wakeFactor");
        if (picture.isEmpty() && pursued.isEmpty()) {
            return WarpChaseProjection.NONE;
        }
        List<WarpChaseProjection.Row> rows = new ArrayList<>();
        Set<Integer> shown = new HashSet<>();
        pursued.ifPresent(p -> {
            rows.add(p.row());
            shown.add(p.handle());
        });
        WarpScanProjection seen = picture.orElse(WarpScanProjection.none());
        for (WarpScanProjection.Row field : seen.rows()) {
            if (!shown.add(field.handle())) {
                continue;
            }
            Optional<WarpChaseProjection.Catch> chance = Optional.empty();
            if (field.toName().isEmpty()) {
                chance = Optional.of(new WarpChaseProjection.Catch(Warp.Refusal.LANE_NOT_READ, 0, 0, yours, 0));
            } else if (field.setFactor() != 0 && field.kind().isPresent()) {
                int hers = SlipstreamSolve.chaseFactor(field.setFactor(), field.kind().get());
                chance = Optional.of(new WarpChaseProjection.Catch(hers >= yours ? Warp.Refusal.NOT_FASTER
                        : Warp.Refusal.NOT_GONE_YET, 0, 0, yours, hers));
            }
            rows.add(new WarpChaseProjection.Row(field.handle(), FIELD, field.kind(), field.setFactor(),
                    field.topFactor(), field.fromName(), field.toName(), 0, ticks(field.etaTicks()), 0, chance));
        }
        // The youngest wakes first: a young wake is one that can be caught, and old ones of ships long gone (a run of
        // chases in one arena left fifteen) would push it off the page's eight rows.
        List<WarpScanProjection.WakeRow> youngest = new ArrayList<>(seen.wakes());
        youngest.sort(java.util.Comparator.comparingInt(WarpScanProjection.WakeRow::ageTicks)
                .thenComparingInt(WarpScanProjection.WakeRow::handle));
        for (WarpScanProjection.WakeRow wake : youngest) {
            // SLIPSTREAM names a field before a wake, so a wake under a field's number could not be chased by it.
            if (wake.end() != WarpScanProjection.WakeEnd.DEPARTED || !shown.add(wake.handle())) {
                continue;
            }
            int factor = wakeFactor.applyAsInt(wake.handle());
            rows.add(new WarpChaseProjection.Row(wake.handle(), WAKE, Optional.of(wake.kind()), factor, "",
                    wake.otherName(), 0, -1, wake.ageTicks(), Optional.empty()));
        }
        List<WarpChaseProjection.Row> kept = rows.size() > WarpChaseProjection.MAX_ROWS
                ? rows.subList(0, WarpChaseProjection.MAX_ROWS) : rows;
        return pursued.map(p -> new WarpChaseProjection(kept, p.handle(), p.side(), p.join(), mates, cap))
                .orElseGet(() -> new WarpChaseProjection(kept, -1, WarpChaseProjection.Side.BEHIND,
                        Warp.ChaseJoin.NONE, 0, cap));
    }

    /**
     * The one chased, from the server's own record of her and the pursuit's last reckoning.
     *
     * @param handle the handle the chase was ordered by
     * @param kind her drive
     * @param factor the factor she flies at
     * @param fromName the system she leaves
     * @param toName the system she goes to
     * @param progressPermille how far along her lane she is
     * @param etaTicks how long until she arrives, or -1
     * @param solved the pursuit's last reckoning, empty until both ships are in her lane
     * @param join how the pursuit stands
     * @param ended what ended it, when it failed
     * @param yours the chaser's chase factor
     * @param hers hers
     * @param now the warp clock
     * @return her row
     */
    static WarpChaseProjection.Row pursuedRow(int handle, Warp.Kind kind, int factor, String fromName, String toName,
            int progressPermille, long etaTicks, Optional<SlipstreamSolve.Catch> solved, Warp.ChaseJoin join,
            Warp.Refusal ended, int yours, int hers, long now) {
        Optional<WarpChaseProjection.Catch> chance;
        if (join == Warp.ChaseJoin.FAILED) {
            chance = Optional.of(new WarpChaseProjection.Catch(ended, 0, 0, yours, hers));
        } else {
            chance = solved.map(s -> s.catchable()
                    ? new WarpChaseProjection.Catch(Warp.Refusal.NONE, ticks(Math.max(0, s.catchTick() - now)),
                            s.catchPermille(), yours, hers)
                    : new WarpChaseProjection.Catch(s.why(), 0, 0, yours, hers));
        }
        return new WarpChaseProjection.Row(handle, CHASED, Optional.of(kind), factor, WarpFieldReading.fit(fromName),
                WarpFieldReading.fit(toName), Math.max(0, Math.min(1000, progressPermille)), ticks(etaTicks), 0,
                chance);
    }

    private static int ticks(long ticks) {
        return ticks < 0 ? -1 : (int) Math.min(Integer.MAX_VALUE, ticks);
    }
}
