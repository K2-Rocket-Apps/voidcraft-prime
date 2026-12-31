package dev.voidcraft.bootstrap.survey;

import dev.voidcraft.contract.warp.WarpSurveyCodec;
import dev.voidcraft.contract.warp.WarpSurveyProjection;
import dev.voidcraft.domain.navigation.NavigationCatalog;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.survey.SurveyReport;
import dev.voidcraft.domain.survey.WarpDestinationSurvey;
import dev.voidcraft.domain.survey.WarpSurveyPass;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.survey.ChartFind;
import dev.voidcraft.model.survey.SurveyAheadStatus;
import dev.voidcraft.model.survey.WarpSurvey;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0193 on a running server (master plan R10): once a second, the survey ahead of every ship in warp, and each crew
 * told what theirs has read on {@code voidcraft:warp_survey}. A crew member is sent a picture only when what it shows
 * changed, made as of that tick, so a find's age is right on the client however long ago it was sent; one who is no
 * longer aboard such a ship is sent the empty picture once. It reads the warp and writes only the survey log and her
 * charts, never warp state, so warp recovery is untouched. A pass that throws is logged and runs again next second.
 * Thread ownership: the server game thread.
 */
public final class WarpSurveyRuntime {

    /** How often the pass runs. */
    public static final int PASS_TICKS = SpaceSurveyRuntime.PASS_TICKS;

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/survey");

    private final WarpSurveyPass pass;
    private final WarpSurveyCodec codec = new WarpSurveyCodec();
    /** What each player was last sent, made as of one fixed tick, so a picture that only aged is not sent again. */
    private final Map<UUID, byte[]> sent = new HashMap<>();
    /** What each crewed ship's crew were last told of why her instruments read or do not, for the log. */
    private final Map<ShipKey, SurveyAheadStatus> logged = new HashMap<>();
    private final byte[] none;

    /** @param pass the pass, over the survey runtime's log */
    public WarpSurveyRuntime(WarpSurveyPass pass) {
        this.pass = Objects.requireNonNull(pass, "pass");
        this.none = codec.encode(WarpSurveyProjection.NONE);
    }

    /**
     * One pass, then each crew told.
     *
     * @param navigation the charts
     * @param serverTick the server tick
     * @param enabled whether scanning in space and the survey from afar are on
     * @param crews the players aboard each ship
     * @param send sends one player bytes, answering whether they could be sent
     */
    public void tick(NavigationService navigation, long serverTick, boolean enabled, Map<ShipKey, List<UUID>> crews,
            BiPredicate<UUID, byte[]> send) {
        Objects.requireNonNull(navigation, "navigation");
        Objects.requireNonNull(crews, "crews");
        Objects.requireNonNull(send, "send");
        Map<UUID, WarpSurveyPass.Sight> pictured = new HashMap<>();
        if (enabled) {
            try {
                for (ChartFind find : pass.tick(navigation, serverTick)) {
                    LOGGER.info("WARP-SURVEY found {} {} toward {} by the {} ({}) at tick {}", find.destination(),
                            find.level(), find.toward(), SurveyReport.instrumentText(find.instrument()),
                            find.instrumentClass(), find.tick());
                }
            } catch (RuntimeException failure) {
                LOGGER.error("Voidcraft warp survey pass failed; it runs again next second", failure);
            }
            for (Map.Entry<ShipKey, List<UUID>> crew : crews.entrySet()) {
                WarpSurveyPass.Sight sight = pass.sightOf(crew.getKey(), WarpSurveyProjection.MAX_FINDS);
                if (!sight.isEmpty()) {
                    crew.getValue().forEach(player -> pictured.put(player, sight));
                }
                SurveyAheadStatus was = logged.put(crew.getKey(), sight.status());
                if (was != sight.status() && !(was == null && sight.status() == SurveyAheadStatus.IDLE)) {
                    LOGGER.info("WARP-SURVEY status ship={} {} (was {}) at tick {}", crew.getKey(), sight.status(),
                            was == null ? "untold" : was, serverTick);
                }
            }
        }
        logged.keySet().retainAll(crews.keySet());
        NavigationCatalog catalog = navigation.catalog();
        Map<WarpSurveyPass.Sight, byte[]> contents = new HashMap<>();
        for (Map.Entry<UUID, WarpSurveyPass.Sight> player : pictured.entrySet()) {
            WarpSurveyPass.Sight sight = player.getValue();
            byte[] content = contents.computeIfAbsent(sight,
                    each -> codec.encode(projectionOf(each, catalog, Long.MAX_VALUE)));
            if (Arrays.equals(content, sent.get(player.getKey()))) {
                continue;
            }
            if (send.test(player.getKey(), codec.encode(projectionOf(sight, catalog, serverTick)))) {
                sent.put(player.getKey(), content);
            }
        }
        for (Iterator<Map.Entry<UUID, byte[]>> it = sent.entrySet().iterator(); it.hasNext();) {
            Map.Entry<UUID, byte[]> each = it.next();
            if (!pictured.containsKey(each.getKey())) {
                send.test(each.getKey(), none);
                it.remove();
            }
        }
    }

    /**
     * @param sight what her crew may be shown
     * @param catalog the charts, for names
     * @param asOfTick the server tick the picture is made at
     * @return the picture
     */
    public static WarpSurveyProjection projectionOf(WarpSurveyPass.Sight sight, NavigationCatalog catalog,
            long asOfTick) {
        Objects.requireNonNull(sight, "sight");
        Objects.requireNonNull(catalog, "catalog");
        Optional<WarpSurveyProjection.Toward> toward = sight.survey().map(survey -> towardOf(survey, sight, catalog));
        List<WarpSurveyProjection.Find> finds = new ArrayList<>(sight.finds().size());
        for (ChartFind find : sight.finds()) {
            boolean current = sight.survey().map(survey -> survey.lane().equals(find.lane())
                    && survey.toward().equals(find.toward())).orElse(false);
            finds.add(new WarpSurveyProjection.Find(place(find.destination(), catalog), find.level(),
                    find.instrument(), find.instrumentClass(), Math.min(find.tick(), asOfTick), current));
        }
        return new WarpSurveyProjection(toward, finds,
                Math.min(sight.omittedFinds(), WarpSurveyProjection.MAX_OMITTED), asOfTick, sight.status());
    }

    private static WarpSurveyProjection.Toward towardOf(WarpSurvey survey, WarpSurveyPass.Sight sight,
            NavigationCatalog catalog) {
        // The system at the lane's other end; an in-system jump names no catalog lane, and leaves from where it goes.
        CelestialKey from = catalog.lane(survey.lane())
                .map((Lane lane) -> lane.to().equals(survey.toward()) ? lane.from() : lane.to())
                .orElse(survey.toward());
        List<WarpSurveyProjection.Progress> instruments = new ArrayList<>(survey.tracks().size());
        for (WarpSurvey.Track track : survey.tracks()) {
            instruments.add(new WarpSurveyProjection.Progress(track.instrument(), track.grade(),
                    WarpDestinationSurvey.donePermille(track), sight.reading().contains(track.instrument())));
        }
        return new WarpSurveyProjection.Toward(survey.lane(), place(from, catalog), place(survey.toward(), catalog),
                sight.underway(), instruments);
    }

    private static WarpSurveyProjection.Place place(CelestialKey key, NavigationCatalog catalog) {
        String name = catalog.destination(key).map(Destination::name).orElseGet(() -> {
            String path = key.path();
            String tail = path.substring(path.lastIndexOf('/') + 1);
            String chosen = tail.isEmpty() ? path : tail;
            return chosen.substring(0, Math.min(chosen.length(), Destination.MAX_NAME_CHARS));
        });
        return new WarpSurveyProjection.Place(key, name);
    }
}
