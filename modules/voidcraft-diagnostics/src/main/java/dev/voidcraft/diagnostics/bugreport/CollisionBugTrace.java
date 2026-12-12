package dev.voidcraft.diagnostics.bugreport;

import dev.voidcraft.contract.bugreport.BugTraceEvent;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Event;
import dev.voidcraft.domain.damage.ContactDamageRequest;
import dev.voidcraft.model.damage.DamagePlan;
import java.util.Optional;

/** Translates authoritative episode events into the Bug Recorder's bounded server trace. */
public final class CollisionBugTrace {
    private CollisionBugTrace() { }

    /** The event is absent for ordinary physics steps and unrelated book events. */
    public static Optional<BugTraceEvent> event(Event event, long serverTick) {
        String stage = switch (event.kind()) {
            case OPENED -> "open";
            case COMMITTED -> "commit";
            case RETIRED -> "close";
            default -> null;
        };
        if (stage == null || event.episode().isEmpty()) {
            return Optional.empty();
        }
        var id = event.episode().get();
        return Optional.of(BugTraceEvent.builder("server.collision_" + stage, serverTick)
                .put("episode", id.text())
                .put("ship_a", id.a().value())
                .put("ship_b", id.b().isPresent() ? Long.toString(id.b().get().value()) : "terrain")
                .put("dimension", id.dimension())
                .put("simulation_tick", event.tick())
                .put("outcome", event.kind())
                .put("joules", event.joules())
                .put("detail", event.detail()).build());
    }

    /** Physical damage only, after the whole patch has committed. */
    public static BugTraceEvent damage(DamagePlan plan, ContactDamageRequest request, long serverTick) {
        var source = request.plan().patch().source();
        return BugTraceEvent.builder(BugTraceEvent.CONTACT_DAMAGE, serverTick)
                .put("damage_kind", plan.kind())
                .put("cause", plan.causeRef())
                .put("target", plan.ship().ship().value())
                .put("other_ship", source.otherShip().map(other -> Long.toString(other.ship().value())).orElse(""))
                .put("other_epoch", source.otherShip().map(other -> Long.toString(other.epoch().value())).orElse(""))
                .put("terrain", source.terrainCell().map(Object::toString).orElse(""))
                .put("dimension", source.dimension())
                .put("cells", plan.integrityChanges().size())
                .put("eu", plan.energy().incoming())
                .put("shield", request.shield())
                .put("hull_field", request.hullField())
                .build();
    }
}
