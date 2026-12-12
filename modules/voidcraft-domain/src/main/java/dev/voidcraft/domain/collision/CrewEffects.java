package dev.voidcraft.domain.collision;

import dev.voidcraft.domain.gravity.DamperBook;
import dev.voidcraft.domain.gravity.DamperCapacity;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Issue #681 (D5, ADR-0079 Amendment 5): what one hull's crash pulse does to the crew aboard her.
 *
 * <p>Each crew member is assessed once per pulse ({@link CrewPulseLedger}). A damper is charged once per pulse: the
 * first crew member its field holds spends its headroom, and everyone else in that field feels the same share of
 * their own velocity change, because a field absorbs for the room, not for each body in it. Crew no field holds get
 * the whole change. Nothing here touches Minecraft; the server hook finds the crew and applies the tiers.
 */
public final class CrewEffects {

    /** The most crew assessed for one pulse. */
    public static final int MAX_CREW_PER_PULSE = 64;

    /**
     * One crew member aboard the hull when her pulse came.
     *
     * @param id their identity
     * @param at where they stand, ship-local
     * @param deckUp the deck's up on her axes, zero when weightless
     * @param posture their posture
     */
    public record Crew(UUID id, ModelPoint at, ModelVector deckUp, CrewJolt.Posture posture) {

        public Crew {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(deckUp, "deckUp");
            Objects.requireNonNull(posture, "posture");
        }
    }

    /**
     * What one crew member felt.
     *
     * @param crew who
     * @param generator the damper whose field held them, empty when none did
     * @param outcome the tier and what it cost
     */
    public record Felt(Crew crew, Optional<ComponentKey> generator, CrewJolt.Outcome outcome) {
    }

    private final DamperBook dampers;
    private final Supplier<CrewJolt.Ratings> ratings;
    private final CrewPulseLedger ledger = new CrewPulseLedger();
    private final long[] tiers = new long[CrewJolt.Tier.values().length];

    /**
     * @param dampers every generator's damper headroom
     * @param ratings the rules
     */
    public CrewEffects(DamperBook dampers, Supplier<CrewJolt.Ratings> ratings) {
        this.dampers = Objects.requireNonNull(dampers, "dampers");
        this.ratings = Objects.requireNonNull(ratings, "ratings");
    }

    /**
     * Assesses one pulse against the crew aboard its hull.
     *
     * @param pulse the hull's pulse
     * @param crew who was aboard, at most {@value #MAX_CREW_PER_PULSE} assessed
     * @param tick the server tick
     * @return what each crew member not already assessed for this pulse felt, tier {@code NONE} included
     */
    public List<Felt> resolve(ContactEpisodeBook.CrewPulse pulse, List<Crew> crew, long tick) {
        Objects.requireNonNull(pulse, "pulse");
        Objects.requireNonNull(crew, "crew");
        CrewJolt.Ratings rules = ratings.get();
        Map<Optional<ComponentKey>, Double> share = new HashMap<>();
        List<Felt> felt = new ArrayList<>();
        for (Crew member : crew.subList(0, Math.min(crew.size(), MAX_CREW_PER_PULSE))) {
            if (!ledger.claim(pulse.pulse().episode(), pulse.pulse().pulse(), member.id())) {
                continue;
            }
            Optional<ComponentKey> generator = dampers.servingAt(pulse.ship(), member.at());
            CrewJolt.Outcome outcome = CrewJolt.assess(pulse.pulse(), member.at(), member.deckUp(),
                    member.posture(), (size, peak) -> {
                        Double taken = share.get(generator);
                        if (taken == null) {
                            DamperCapacity.Absorption first =
                                    dampers.pulse(pulse.ship(), member.at(), size, peak, tick).absorption();
                            share.put(generator, size > 0 ? first.absorbed() / size : 0.0);
                            return first;
                        }
                        double absorbed = size * taken;
                        double left = size - absorbed;
                        return new DamperCapacity.Absorption(absorbed, left, size > 0 ? peak * left / size : 0, 0);
                    }, rules);
            tiers[outcome.tier().ordinal()]++;
            felt.add(new Felt(member, generator, outcome));
        }
        return felt;
    }

    /**
     * @param tier a tier
     * @return how many crew members have felt it since the server started
     */
    public long count(CrewJolt.Tier tier) {
        return tiers[Objects.requireNonNull(tier, "tier").ordinal()];
    }

    /** @return one line of the counts, for {@code collision stats} */
    public String describe() {
        StringBuilder line = new StringBuilder("crew effects #681:");
        for (CrewJolt.Tier tier : CrewJolt.Tier.values()) {
            line.append(' ').append(tier.name().toLowerCase(java.util.Locale.ROOT)).append('=')
                    .append(tiers[tier.ordinal()]);
        }
        return line.toString();
    }
}
