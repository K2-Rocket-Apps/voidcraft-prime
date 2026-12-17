package dev.voidcraft.client.collision;

import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.audio.CombatCueProfile;
import dev.voidcraft.client.audio.CuePlay;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.collision.CollisionCue;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #684 (E2): what one committed collision event sounds like to one listener (master plan section 12.4).
 *
 * <p>The table is deliberately small. The event's kind and band choose the cues; what the hull met adds a landing's
 * thud; the struck material only bends the metal cues' pitch (capital armour rings low, canopy glass high); and where
 * the listener is decides where it is heard, by the mod's one convention for hull sounds ({@code
 * CombatAudio.HullVantage}): outside the struck ship it sounds at the anchor through the air, as every combat cue does;
 * aboard and close it sounds at the anchor through the structure, lower; aboard and further off it arrives at the
 * listener, lower and quieter still. Energy cues (the shield crackle and the field's thrum) keep their own pitch.
 *
 * <p>Nothing here is gameplay and nothing here can reveal a ship: the plan is made only for an event the server sent
 * this client about a ship its client already holds.
 */
public final class CollisionSoundPlan {

    /** The pitch a structure-borne sound is lowered to near its source. */
    static final double ABOARD_NEAR_PITCH = 0.8;
    /** The pitch a structure-borne sound arrives at from further off aboard. */
    static final double ABOARD_FAR_PITCH = 0.75;
    /** The share of its weight a structure-borne sound keeps from further off aboard. */
    static final double ABOARD_FAR_WEIGHT = 0.7;
    /** The lowest pitch any plan plays; every collision cue's duration was sized for it. */
    static final double MIN_PITCH = 0.6;

    /** What the struck cell was made of, as far as its sound is concerned. */
    public enum Material {
        /** Canopy glass and other glass: rings high. */
        GLASS(1.3),
        /** Ordinary plating and anything not named here. */
        PLATING(1.0),
        /** Armour plate: rings low. */
        ARMOR(0.8),
        MACHINERY(1.1),
        STONE(0.9);

        public static Material of(CollisionCue.Fracture fracture) {
            return switch (fracture) {
                case GLASS -> GLASS;
                case ARMOR -> ARMOR;
                case MACHINERY -> MACHINERY;
                case STONE -> STONE;
                default -> PLATING;
            };
        }

        private final double pitch;

        Material(double pitch) {
            this.pitch = pitch;
        }

        /** @return the pitch it bends a metal cue to */
        public double pitch() {
            return pitch;
        }
    }

    /**
     * What one event sounds like.
     *
     * @param atAnchor cues heard at the event's anchor on the ship
     * @param toViewer cues heard where the listener stands
     * @param scrape whether a scrape's grinding loop should start or be kept alive for this event
     * @param scrapePitch the loop's pitch
     * @param scrapeVolume the loop's volume, zero when the listener has silenced it
     */
    public record Planned(List<CuePlay> atAnchor, List<CuePlay> toViewer, boolean scrape, float scrapePitch,
            float scrapeVolume) {

        public Planned {
            atAnchor = List.copyOf(atAnchor);
            toViewer = List.copyOf(toViewer);
        }

        /** @return every cue in the plan, at the anchor first */
        public List<CuePlay> all() {
            List<CuePlay> out = new ArrayList<>(atAnchor);
            out.addAll(toViewer);
            return out;
        }
    }

    /** Aboard, hull conduction survives a vacuum. A blocked exterior path attenuates airborne sound. */
    public static double transmission(CombatAudio.HullVantage vantage, boolean vacuum, boolean blocked) {
        if (vantage != CombatAudio.HullVantage.OUTSIDE) {
            return blocked ? 0.75 : 1;
        }
        return vacuum ? 0 : blocked ? 0.35 : 1;
    }

    private CollisionSoundPlan() {
    }

    /**
     * Plans one event.
     *
     * @param kind what happened
     * @param band how hard
     * @param against what the hull met
     * @param material what the struck cell was made of
     * @param vantage where the listener is
     * @param config the listener's accessibility settings (its volume is the one accessibility path)
     * @param collisionVolume the listener's collision volume, 0 to 1
     * @return the cues; silent when the listener's volume is zero
     */
    public static Planned plan(CollisionCue.Kind kind, CollisionCue.Band band, CollisionCue.Against against,
            Material material, CombatAudio.HullVantage vantage, AccessibilityConfig config, double collisionVolume) {
        return plan(kind, band, against, material, vantage, config, collisionVolume, -1);
    }

    /** A wall or ceiling impact does not have a landing transient. The normal points out of the hull. */
    public static Planned plan(CollisionCue.Kind kind, CollisionCue.Band band, CollisionCue.Against against,
            Material material, CombatAudio.HullVantage vantage, AccessibilityConfig config, double collisionVolume,
            double outwardY) {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(band, "band");
        Objects.requireNonNull(against, "against");
        Objects.requireNonNull(material, "material");
        Objects.requireNonNull(vantage, "vantage");
        Objects.requireNonNull(config, "config");
        double volume = Double.isFinite(collisionVolume) ? Math.max(0.0, Math.min(1.0, collisionVolume)) : 0.0;
        Builder plan = new Builder(vantage, config, volume);
        double metal = material.pitch();
        switch (kind) {
            case STRUCTURAL_LOAD -> plan.add(CombatCue.STRUCTURAL_GROAN, weight(band), 1.0);
            case GEAR_FAILURE -> plan.add(CombatCue.COLLISION_GEAR_FAILURE, weight(band), metal);
            case CONTACT_CUE -> plan.add(CombatCue.COLLISION_BUMP, 0.5, metal);
            case CRUSH -> {
                boolean ground = against == CollisionCue.Against.GROUND && outwardY < -0.7;
                switch (band) {
                    case LIGHT -> {
                        if (ground) {
                            plan.add(CombatCue.COLLISION_LANDING_THUD, 0.6, 1.0);
                        } else {
                            plan.add(CombatCue.COLLISION_BUMP, 0.9, metal);
                        }
                    }
                    case MODERATE -> plan.add(CombatCue.COLLISION_IMPACT_MODERATE, 1.0, metal);
                    case HEAVY -> {
                        plan.add(CombatCue.COLLISION_IMPACT_HEAVY, 1.0, metal);
                        plan.add(CombatCue.COLLISION_CRUSH, 0.7, metal);
                    }
                    case SEVERE -> {
                        plan.add(CombatCue.COLLISION_IMPACT_SEVERE, 1.0, metal);
                        plan.add(CombatCue.COLLISION_CRUSH, 1.0, metal);
                        if (vantage != CombatAudio.HullVantage.OUTSIDE) {
                            plan.viewer(CombatCue.STRUCTURAL_GROAN, 1.0, 1.0);
                        }
                    }
                }
                if (ground && band != CollisionCue.Band.LIGHT) {
                    plan.add(CombatCue.COLLISION_LANDING_THUD, band == CollisionCue.Band.MODERATE ? 0.8 : 1.0, 1.0);
                }
            }
            case SCRAPE -> {
                plan.add(CombatCue.COLLISION_SCRAPE_START, weight(band), metal);
                plan.scrape(metal, weight(band));
            }
            // The hull opened: the existing atmosphere cue carries the rush, not a second one.
            case BREACH -> plan.add(CombatCue.DECOMPRESSION, weight(band), 1.0);
            case SHIELD_CONTACT -> plan.add(CombatCue.COLLISION_SHIELD_CRACKLE, weight(band), 1.0);
            case FIELD_ABSORB -> plan.add(CombatCue.COLLISION_FIELD_THRUM, weight(band), 1.0);
        }
        if (kind == CollisionCue.Kind.CRUSH || kind == CollisionCue.Kind.SCRAPE) {
            if (material == Material.STONE) {
                plan.add(CombatCue.COLLISION_ROCK_BREAK, weight(band), metal);
            } else if (material == Material.MACHINERY) {
                plan.add(CombatCue.COLLISION_MACHINE_BREAK, weight(band), metal);
            }
        }
        return plan.build();
    }

    /**
     * @param band an event's band
     * @return its weight: 0.55 light up to 1.0 severe
     */
    static double weight(CollisionCue.Band band) {
        return 0.55 + 0.15 * band.ordinal();
    }

    /** Collects one plan's cues with the listener's vantage and volume applied once. */
    private static final class Builder {
        private final CombatAudio.HullVantage vantage;
        private final AccessibilityConfig config;
        private final double volume;
        private final List<CuePlay> atAnchor = new ArrayList<>(3);
        private final List<CuePlay> toViewer = new ArrayList<>(2);
        private boolean scrape;
        private float scrapePitch = 1.0f;
        private float scrapeVolume;

        Builder(CombatAudio.HullVantage vantage, AccessibilityConfig config, double volume) {
            this.vantage = vantage;
            this.config = config;
            this.volume = volume;
        }

        void add(CombatCue cue, double weight, double pitch) {
            double base = CombatCueProfile.oneShot(cue).volume();
            switch (vantage) {
                case OUTSIDE -> make(cue, base * weight, pitch).ifPresent(atAnchor::add);
                case ABOARD_NEAR -> make(cue, base * weight, pitch * ABOARD_NEAR_PITCH).ifPresent(atAnchor::add);
                case ABOARD_FAR -> make(cue, base * weight * ABOARD_FAR_WEIGHT, pitch * ABOARD_FAR_PITCH)
                        .ifPresent(toViewer::add);
            }
        }

        void viewer(CombatCue cue, double weight, double pitch) {
            make(cue, CombatCueProfile.oneShot(cue).volume() * weight, pitch).ifPresent(toViewer::add);
        }

        void scrape(double pitch, double weight) {
            double bent = switch (vantage) {
                case OUTSIDE -> pitch;
                case ABOARD_NEAR -> pitch * ABOARD_NEAR_PITCH;
                case ABOARD_FAR -> pitch * ABOARD_FAR_PITCH;
            };
            double share = vantage == CombatAudio.HullVantage.ABOARD_FAR ? ABOARD_FAR_WEIGHT : 1.0;
            scrape = true;
            scrapePitch = (float) clampPitch(bent);
            scrapeVolume = (float) Math.min(1.0, config.scaleVolume(0.7 * weight * share) * volume);
        }

        private Optional<CuePlay> make(CombatCue cue, double weight, double pitch) {
            double level = Math.min(1.0, config.scaleVolume(weight) * volume);
            if (!(level > 0.0)) {
                return Optional.empty();
            }
            // Never below the pitch the cue's voice budget was sized for (a handed-off atmosphere cue keeps 1.0).
            double floor = CombatCueProfile.oneShot(cue).minPitch();
            return Optional.of(new CuePlay(cue, (float) level, (float) Math.max(floor, clampPitch(pitch))));
        }

        Planned build() {
            return new Planned(atAnchor, toViewer, scrape, scrapePitch, scrapeVolume);
        }
    }

    private static double clampPitch(double pitch) {
        return Math.max(MIN_PITCH, Math.min(2.0, pitch));
    }
}
