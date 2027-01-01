package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.domain.planet.TransferCompatibility;
import dev.voidcraft.domain.planet.TransferCompatibility.Participant;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Issue #41, ADR-0170 D6: what each system that keeps ship state says about a planet crossing. Systems whose state is
 * keyed by the stable {@link ShipKey} cross untouched (the move changes neither key nor record, and ADR-0163's digests
 * prove components, power and cargo unchanged); systems that rebuild from blocks rebuild; systems holding something
 * that belongs to one dimension block the crossing by name while they hold it. The runtime adds the block-appearance
 * participant itself, because only it reads chunks.
 */
public final class PlanetCompatibility {

    /** The live answers the composition root supplies. */
    public record Sources(Function<ShipKey, Optional<String>> autopilot, Predicate<ShipKey> towing,
            Predicate<ShipKey> towed, Predicate<ShipKey> transporting, Predicate<ShipKey> warping) {
        public Sources {
            Objects.requireNonNull(autopilot, "autopilot");
            Objects.requireNonNull(towing, "towing");
            Objects.requireNonNull(towed, "towed");
            Objects.requireNonNull(transporting, "transporting");
            Objects.requireNonNull(warping, "warping");
        }
    }

    /** The participant a crossing is ended for, whatever else has been agreed with her crew. */
    static final String WARP = "warp";

    private PlanetCompatibility() { }

    public static void register(TransferCompatibility into, Sources sources) {
        into.register(Participant.keyed("components", "component records keyed by ship; digest-verified"));
        into.register(Participant.keyed("power", "power graph keyed by ship; digest-verified"));
        into.register(Participant.keyed("shields", "shield faces and charge keyed by ship"));
        into.register(Participant.keyed("damage", "condition, breaches and repair tasks keyed by ship"));
        into.register(Participant.keyed("combat-status", "ADR-0121 status keyed by ship"));
        into.register(Participant.derived("atmosphere",
                "compartment topology re-derived from the moved blocks on reactivation"));
        into.register(Participant.keyed("crew-tasks", "the crew board keyed by ship"));
        into.register(Participant.keyed("automation", "rules and switches keyed by ship"));
        into.register(Participant.keyed("ownership", "survival ownership keyed by ship"));
        into.register(Participant.keyed("cargo", "containers move with their blocks; digest-verified"));
        into.register(Participant.keyed("hangar", "docked craft are blocks of the carrier"));
        into.register(Participant.blocksWhile("autopilot",
                "a course is flown in one world's coordinates", ship -> sources.autopilot().apply(ship)
                        .map(mode -> "autopilot " + mode + " is engaged; switch it off before the crossing")));
        into.register(Participant.blocksWhile("tractor",
                "a tractor link joins two hulls in one world", ship -> sources.towing().test(ship)
                        ? Optional.of("she is towing; release the beam first")
                        : sources.towed().test(ship) ? Optional.of("she is held by a tractor beam")
                        : Optional.empty()));
        into.register(Participant.blocksWhile("transporter",
                "a transport in flight holds patterns in one world", ship -> sources.transporting().test(ship)
                        ? Optional.of("a transport is in progress") : Optional.empty()));
        into.register(Participant.blocksWhile(WARP, "the warp drive moves a whole ship too, one mover at a time",
                ship -> sources.warping().test(ship) ? Optional.of("her warp drive is engaged") : Optional.empty()));
    }
}
