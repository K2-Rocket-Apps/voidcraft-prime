package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.collision.ContactCrushPlanner.Cursor;
import dev.voidcraft.domain.collision.ContactCrushPlanner.Limits;
import dev.voidcraft.model.collision.CollisionCaps;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** Orders the eligible previews for a tick and meters their aggregate work without reserving the episode ledger. */
@CalledOn(ThreadRole.GAME)
public final class ContactCrushTick {
    public record Request(EpisodeRecord episode, Cursor cursor) { }

    private static final Comparator<Request> ORDER =
            Comparator.comparingLong((Request r) -> r.episode().id().generation())
                    .thenComparingLong(r -> r.cursor().patch().witnessCallback())
                    .thenComparingDouble(r -> r.cursor().patch().firstFraction())
                    .thenComparingLong(r -> r.episode().id().ordinal())
                    .thenComparingInt(r -> r.cursor().patch().ordinal())
                    .thenComparingLong(r -> r.cursor().patch().target().ship().value());

    private ContactCrushTick() { }

    /**
     * Preview a tick's eligible requests together. The caller supplies room left after other damage work and
     * runs ordinary damage admission before commit. Each episode can preview one cause sequence per tick.
     */
    public static List<ContactDamagePlan> plan(ContactCrushPlanner planner, DamageConfig config, TickStamp tick,
            int serverScans, int serverMutationUnits, List<Request> requests) {
        if (serverScans < 0 || serverMutationUnits < 0
                || requests.size() > CollisionCaps.SERVER_CEILING * EpisodeRecord.MAX_PATCHES) {
            throw new IllegalArgumentException("invalid tick budget or too many contact requests");
        }
        List<Request> ordered = new ArrayList<>(requests);
        ordered.sort(ORDER);
        var processed = new HashSet<EpisodeId>();
        var resolves = new HashMap<ShipKey, Integer>();
        var mutations = new HashMap<ShipKey, Integer>();
        var budget = config.budget();
        List<ContactDamagePlan> plans = new ArrayList<>();
        int scanRoom = serverScans;
        int mutationRoom = Math.min(serverMutationUnits, config.serverUnitsPerTick());
        for (Request request : ordered) {
            ShipKey ship = request.cursor().patch().target().ship();
            int attempts = resolves.getOrDefault(ship, 0);
            int used = mutations.getOrDefault(ship, 0);
            int scans = Math.min(config.maxScanCellsPerHit(), scanRoom);
            int units = Math.min(Math.min(budget.commitUnitsPerTick() - used, budget.maxSinglePlan()), mutationRoom);
            if (attempts >= config.maxResolvesPerShipPerTick() || processed.contains(request.episode().id())) {
                scans = 0;
            }
            ContactDamagePlan plan = planner.plan(request.episode(), request.cursor(), new Limits(scans, units), tick);
            plans.add(plan);
            if (scans > 0 && units > 0) {
                resolves.put(ship, attempts + 1);
                processed.add(request.episode().id());
                int proposed = plan.mutationUnits();
                mutations.put(ship, used + proposed);
                scanRoom -= plan.scannedCells();
                mutationRoom -= proposed;
            }
        }
        return List.copyOf(plans);
    }
}
