package dev.voidcraft.bootstrap.tractor;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorGroupCue;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tractor v2's wire in the server log: one line for each change of an emitter's phase and one for each group event,
 * as they are sent, so a run with no client can show an emitter's whole cycle in order. Quiet by default and raised to
 * {@code INFO} by {@code -Dvoidcraft.bridgeDiagnostics=true}, as {@code LockChangeDiagnostics} is. It names ships by
 * their engine ids; nothing here reaches a client.
 */
public final class TractorWireDiagnostics {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/tractor");
    private static final String DIAGNOSTICS_PROPERTY = "voidcraft.bridgeDiagnostics";

    private record Emitter(long ship, BlockCell cell) {
    }

    private final boolean verbose;
    private final Consumer<String> sink;
    private final Map<Emitter, TractorEmitterPhase> last = new HashMap<>();

    /** Through this class's own logger, at the level the diagnostics flag selects. */
    public TractorWireDiagnostics() {
        this(Boolean.getBoolean(DIAGNOSTICS_PROPERTY), Boolean.getBoolean(DIAGNOSTICS_PROPERTY) ? LOGGER::info
                : LOGGER::debug);
    }

    /**
     * @param verbose whether lines are written whatever the logger's level
     * @param sink where a line goes
     */
    TractorWireDiagnostics(boolean verbose, Consumer<String> sink) {
        this.verbose = verbose;
        this.sink = Objects.requireNonNull(sink, "sink");
    }

    private boolean on() {
        return verbose || LOGGER.isDebugEnabled();
    }

    /**
     * One ship's emitter states as they go out.
     *
     * @param ship her engine id
     * @param samples what was sent
     */
    public void states(long ship, List<TractorEmitterSample> samples) {
        if (!on()) {
            return;
        }
        for (TractorEmitterSample sample : samples) {
            Emitter key = new Emitter(ship, sample.cell());
            TractorEmitterPhase was = last.getOrDefault(key, TractorEmitterPhase.COLD);
            if (was == sample.phase()) {
                continue;
            }
            if (sample.phase() == TractorEmitterPhase.COLD) {
                last.remove(key);
            } else {
                last.put(key, sample.phase());
            }
            sink.accept(String.format(Locale.ROOT, "tractor emitter ship=%d cell=%s %s->%s ticks=%d elapsed=%d mode=%s"
                    + " group=%d flags=%d strain=%d/20 heat=%d", ship, cell(sample.cell()), was, sample.phase(),
                    sample.phaseTicks(), sample.elapsedTicks(), sample.mode(), sample.groupId(), sample.flags(),
                    sample.strainTwentieths(), sample.heat()));
        }
    }

    /**
     * One group event as it goes out.
     *
     * @param cue what was sent
     */
    public void cue(TractorGroupCue cue) {
        if (!on()) {
            return;
        }
        sink.accept(String.format(Locale.ROOT, "tractor cue %s ship=%d target=%d lead=%s mode=%s strain=%d/20"
                + " heat=%d ticks=%d reason=%s tick=%d", cue.kind(), cue.sourceId(), cue.targetId(),
                cue.lead().map(TractorWireDiagnostics::cell).orElse("-"), cue.mode(), cue.strainTwentieths(),
                cue.heat(), cue.durationTicks(), cue.reason().map(Enum::name).orElse("-"), cue.serverTick()));
    }

    private static String cell(BlockCell cell) {
        return cell.x() + "," + cell.y() + "," + cell.z();
    }
}
