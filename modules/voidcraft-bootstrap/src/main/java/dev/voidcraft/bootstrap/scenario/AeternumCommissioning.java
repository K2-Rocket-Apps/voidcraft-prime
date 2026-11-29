package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Commission the physical infrastructure before releasing the streamed ship. */
final class AeternumCommissioning {

    private AeternumCommissioning() {
    }

    static ScenarioStep openTies(String name) {
        List<ComponentKey> ties = new ArrayList<>();
        Map<ComponentKey, Long> last = new HashMap<>();
        CrewSeat[] engineer = new CrewSeat[1];
        return ScenarioStep.of(ScenarioLifecycle.SETUP, "aeternum-open-ties",
                "open all normally open physical cross-ties and verify four generated buses", 2400, run -> {
                    var ctx = run.context();
                    ScenarioShip ship = ctx.ship(name);
                    for (ComponentRecord record : new ScenarioReadouts(ctx.systems()).components(
                            ship.key(), PowerTypes.BREAKER)) {
                        ties.add(record.key());
                    }
                    ties.sort(Comparator.comparingLong(ComponentKey::value));
                    if (ties.size() < 200 || ties.size() > 300) {
                        throw new ScenarioException(name + " discovered " + ties.size() + " cross-ties");
                    }
                    engineer[0] = ctx.crew().seat(name + " commissioning engineer", ship,
                            StationRoles.ENGINEERING, true);
                    ctx.resources().hold(name + " commissioning engineer",
                            () -> ctx.crew().release(engineer[0], ctx.now()));
                }, run -> {
                    var ctx = run.context();
                    var ship = ctx.ship(name);
                    int closed = 0;
                    int submissions = 0;
                    for (ComponentKey tie : ties) {
                        var record = ctx.systems().registry().get(tie, ship.key());
                        if (!record.isAvailable()) {
                            return StepOutcome.fail("cross-tie vanished during commissioning: " + tie);
                        }
                        var extension = (PowerLinkExtension) record.orElseThrow().extension().orElseThrow();
                        if (!extension.closed()) {
                            continue;
                        }
                        closed++;
                        if (submissions < 4 && run.elapsedTicks() - last.getOrDefault(tie, -1000L) >= 40) {
                            ctx.crew().breaker(engineer[0], tie, false);
                            last.put(tie, run.elapsedTicks());
                            submissions++;
                        }
                    }
                    if (closed != 0) {
                        return StepOutcome.CONTINUE;
                    }
                    var view = ctx.systems().power().published(ship.key());
                    if (view.isEmpty() || view.orElseThrow().dirty() || !view.orElseThrow().ownershipValid()) {
                        return StepOutcome.CONTINUE;
                    }
                    long generated = view.orElseThrow().aggregates().values().stream()
                            .filter(network -> network.generationCapacity() > 0).count();
                    if (generated != 4) {
                        return StepOutcome.fail("expected four separate generated buses, got " + generated);
                    }
                    var handle = ship.handle(ctx.systems().directory());
                    if (handle.isEmpty() || !ctx.systems().power().configureEmergency(handle.orElseThrow(),
                            dev.voidcraft.model.power.EmergencyPowerMode.AUTO)) {
                        return StepOutcome.fail("could not commission emergency power controller");
                    }
                    ctx.crew().release(engineer[0], ctx.now());
                    run.beat(name + ": " + ties.size() + " physical ties open; four generated power networks");
                    return StepOutcome.DONE;
                }, run -> "waiting for committed breaker positions and clean topology").asStaging();
    }

    static ScenarioStep hangars(String name, HangarService hangars) {
        return ScenarioStep.act(ScenarioLifecycle.SETUP, "aeternum-hangars",
                "register the two physical shuttle bays", run -> {
                    var ctx = run.context();
                    var ship = ctx.ship(name);
                    ctx.resources().hold(name + " shuttle bays", () -> {
                        List<String> failures = hangars.unregisterScope(ctx.scope());
                        if (!failures.isEmpty()) {
                            throw new dev.voidcraft.application.scenario.ScenarioStageException(
                                    String.join("; ", failures));
                        }
                    });
                    for (HangarSite site : AeternumHull.hangars()) {
                        int id = hangars.register(ctx.scope(), ship.key(), site.at(ship.hullOrigin()));
                        run.note("registered " + site.name() + " as bay " + id);
                    }
                }).asStaging();
    }
}
