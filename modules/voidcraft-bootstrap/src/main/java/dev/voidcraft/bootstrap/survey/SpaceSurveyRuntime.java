package dev.voidcraft.bootstrap.survey;

import dev.voidcraft.domain.survey.SpaceSurveyLog;
import dev.voidcraft.domain.survey.SpaceSurveyService;
import dev.voidcraft.domain.survey.SurveyInstrumentTypes;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.survey.FileSpaceSurveyStore;
import dev.voidcraft.persistence.survey.SpaceSurveySaveCodec;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Scanning in space on a running server (plan 8.2, ADR-0184 D1): every ship's survey log, kept in
 * {@code <world>/voidcraft/navigation/space-survey.dat} beside her charts, and the pass that fills it once a second.
 *
 * <p>The log is restored at {@link #start} and works from the first tick; the pass runs once the composition root
 * {@link #useService gives it} the service. Nothing here may take the server down: a pass that throws is logged and
 * runs again next second, and a file that will not read is set aside or kept as the store says.
 */
public final class SpaceSurveyRuntime {

    /** How often the pass runs. */
    public static final int PASS_TICKS = SurveyInstrumentTypes.PASS_TICKS;
    /** How often a changed log is saved. */
    public static final int SAVE_TICKS = 200;
    /** The most ships one pass surveys; the rest are reached on the passes after. */
    public static final int SHIPS_PER_PASS = 64;
    /** The most space objects one ship is offered a pass. */
    public static final int OBJECTS_PER_SHIP = 64;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/survey");

    private final SpaceSurveyLog log = new SpaceSurveyLog();
    private final FileSpaceSurveyStore store;
    private volatile SpaceSurveyService service;
    private volatile SensorsConfig config = new SensorsConfig(true, true, true, true, "defaults");
    private long savedVersion = -1L;
    private boolean started;

    /** @param voidcraftDirectory {@code <world>/voidcraft} */
    public SpaceSurveyRuntime(Path voidcraftDirectory) {
        this.store = new FileSpaceSurveyStore(Objects.requireNonNull(voidcraftDirectory, "voidcraftDirectory")
                .resolve("navigation"));
    }

    /** @return every ship's survey log */
    public SpaceSurveyLog log() {
        return log;
    }

    /** @return the pass, once composed */
    public Optional<SpaceSurveyService> service() {
        return Optional.ofNullable(service);
    }

    /** @return the operator's switches this run */
    public SensorsConfig config() {
        return config;
    }

    /** @param loaded the operator's switches this run */
    public void useConfig(SensorsConfig loaded) {
        this.config = Objects.requireNonNull(loaded, "loaded");
    }

    /** @param composed the pass, over this runtime's {@link #log} */
    public void useService(SpaceSurveyService composed) {
        if (Objects.requireNonNull(composed, "composed").log() != log) {
            throw new IllegalArgumentException("the survey service must record into this runtime's log");
        }
        this.service = composed;
    }

    /**
     * Restores the save.
     *
     * @return what the store found
     */
    public FileSpaceSurveyStore.Outcome start() {
        FileSpaceSurveyStore.Load load = store.load();
        if (load.outcome() == FileSpaceSurveyStore.Outcome.LOADED) {
            log.restore(load.rows(), load.saved().finds(), load.saved().surveys());
            LOGGER.info("Voidcraft survey restored {} rows for {} ships, {} chart finds and {} surveys ahead",
                    log.size(), log.ships(), log.findCount(), log.surveySnapshot().size());
        } else if (load.outcome() == FileSpaceSurveyStore.Outcome.ABSENT) {
            LOGGER.info("Voidcraft survey: {}", load.detail());
        } else {
            LOGGER.error("Voidcraft survey: {}", load.detail());
        }
        savedVersion = log.version();
        started = true;
        return load.outcome();
    }

    /**
     * A ship retired: her log goes with her.
     *
     * @param ship the ship
     */
    public void retired(ShipKey ship) {
        log.forget(ship);
    }

    /**
     * One server tick.
     *
     * @param serverTick the server's tick count
     * @param activeShips the ships the Ship API holds active now
     */
    public void tick(long serverTick, Collection<ShipKey> activeShips) {
        if (serverTick % PASS_TICKS != 0) {
            return;
        }
        SpaceSurveyService running = service;
        if (running != null) {
            try {
                running.pass(activeShips, serverTick);
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft survey pass failed; it runs again next second", failure);
            }
        }
        if (serverTick % SAVE_TICKS == 0) {
            save(false);
        }
    }

    /** Saves what is left, on the calling thread, and stops the writer. */
    public void stop() {
        save(true);
        store.close();
    }

    private void save(boolean now) {
        if (!started || log.version() == savedVersion) {
            return;
        }
        byte[] bytes = SpaceSurveySaveCodec.encode(SpaceSurveySaveCodec.Saved.of(log));
        if (now) {
            store.saveNow(bytes);
        } else {
            store.save(bytes);
        }
        savedVersion = log.version();
        store.lastFailure().ifPresent(failure -> LOGGER.warn("Voidcraft survey not saved; the previous file stands: {}",
                failure.toString()));
    }
}
