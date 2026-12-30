package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.application.automation.WarpPursuit;
import dev.voidcraft.contract.warp.WarpScanProjection;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0187 D18: what a follow through warp ({@link WarpPursuit}) is given to decide by: the rows her own scanner's
 * latest picture showed her crew of the ship followed ({@link WarpScanService#seenOf}), and her own drive as her crew
 * are told it. Nothing of the followed ship's route, orders or destination is carried: a field's lane only as whether
 * her class reads one, her factor and drive only where her class reads them. Pure.
 */
final class WarpFollowSights {

    private WarpFollowSights() {
    }

    /**
     * @param seen what her picture shows of the ship followed; empty when she made no pass
     * @param progress her own drive, as her crew are told it
     * @param chase how her own pursuit stands
     * @param chaseWhy why her pursuit failed, when it did
     * @param lastAnswer her drive's answer to the last order given her since the follow's press
     * @return the sight
     */
    static WarpPursuit.Sight of(Optional<WarpScanService.Seen> seen, Warp.Progress progress, Warp.ChaseJoin chase,
            Warp.Refusal chaseWhy, Warp.Refusal lastAnswer) {
        Objects.requireNonNull(seen, "seen");
        Objects.requireNonNull(progress, "progress");
        WarpPursuit.Drive drive = new WarpPursuit.Drive(progress.state(), progress.confirmed(), progress.factor(),
                progress.topFactor(), progress.kind(), chase, chaseWhy, lastAnswer, progress.refusal());
        if (seen.isEmpty()) {
            return new WarpPursuit.Sight(WarpPursuit.Scanner.NONE, Optional.empty(), Optional.empty(), drive);
        }
        WarpScanService.Seen picture = seen.get();
        Optional<WarpPursuit.Field> field = picture.field().map(read -> {
            WarpFieldReading reading = read.reading();
            return new WarpPursuit.Field(read.handle(), reading.lane().isPresent(), reading.setFactor(),
                    reading.kind());
        });
        Optional<WarpPursuit.Wake> wake = picture.wake().map(each -> new WarpPursuit.Wake(each.handle(),
                each.wake().factor(), each.wake().kind()));
        return new WarpPursuit.Sight(scanner(picture.status()), field, wake, drive);
    }

    private static WarpPursuit.Scanner scanner(WarpScanProjection.Status status) {
        return switch (status) {
            case NO_SCANNER -> WarpPursuit.Scanner.NONE;
            case READING -> WarpPursuit.Scanner.READING;
            case DESTROYED -> WarpPursuit.Scanner.DESTROYED;
            case DAMAGED -> WarpPursuit.Scanner.DAMAGED;
            case UNPOWERED -> WarpPursuit.Scanner.UNPOWERED;
            case HOT -> WarpPursuit.Scanner.HOT;
        };
    }
}
