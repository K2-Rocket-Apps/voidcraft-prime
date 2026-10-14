package dev.voidcraft.client.seat.holo;

import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsPowerSummary;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * What a seat's hologram panels say (ADR-0127 D6): a pure fold of the reports the seat's own session was sent, so
 * every value a panel paints is a field of one of them, and a report that has not arrived is painted as unknown,
 * never as a default.
 *
 * <p>The own-ship panel reads the seat's {@code ship_systems} feed (shields, power, reactors, hull) and its
 * {@code tactical_readiness} feed (banks); the power pips come from the seat's own Helm status words. The target
 * panel's card is {@code TargetStatus}, the one read-out every Tactical surface shows (ADR-0066 D4), and its contact
 * stack is the seat's own report as {@code OverlayContacts} reads it, so a decoy reported as a contact is listed
 * exactly as a contact with the same fields.
 */
public final class SeatHudModel {

    /** The most rows the target panel's contact stack lists. */
    public static final int CONTACT_ROWS = 5;

    /** The most bank rows the own-ship panel lists. */
    public static final int BANK_ROWS = 5;

    private SeatHudModel() {
    }

    /**
     * One shield face.
     *
     * @param region the face
     * @param fitted whether any emitter serves it
     * @param enabled whether it is switched on
     * @param collapsed whether it has collapsed
     * @param chargePermille its charge against its capacity
     */
    public record Face(ShieldRegion region, boolean fitted, boolean enabled, boolean collapsed, int chargePermille) {
    }

    /**
     * The ship's power, as her systems feed reported it.
     *
     * @param generationWatts what her plant is generating
     * @param capacityWatts what it could
     * @param demandWatts what her loads ask for
     * @param servedWatts what they are given
     * @param storedPermille her storage's charge, 0 to 1000
     */
    public record Power(int generationWatts, int capacityWatts, int demandWatts, int servedWatts, int storedPermille) {
    }

    /**
     * Her plant at a glance.
     *
     * @param running how many cores are running
     * @param cores how many she has, as reported
     * @param hottestPermille the hottest core's heat against its limit
     */
    public record Plant(int running, int cores, int hottestPermille) {
    }

    /**
     * Her hull's damage.
     *
     * @param destroyedBlocks blocks destroyed
     * @param damagedBlocks blocks damaged
     * @param breaches breaches in her compartments
     */
    public record Hull(int destroyedBlocks, int damagedBlocks, int breaches) {
    }

    /**
     * One weapon bank.
     *
     * @param bank the bank
     * @param ready mounts ready to fire
     * @param mounts mounts in it
     * @param bearing mounts bearing on the target, or zero with no target
     * @param heatPermille its hottest mount's heat
     * @param cooldownSeconds its longest cooldown
     * @param rounds rounds in its magazines, for a launcher bank
     * @param hold what holds it, {@code NONE} when nothing does
     */
    public record Bank(WeaponBank bank, int ready, int mounts, int bearing, int heatPermille, int cooldownSeconds,
            int rounds, BankHold hold) {
    }

    /**
     * The own-ship panel.
     *
     * @param faces the six faces, in {@link ShieldRegion} order; empty before the systems feed arrives
     * @param power her power; empty before the systems feed arrives or when it is unavailable
     * @param plant her plant; empty before the systems feed arrives
     * @param hull her hull's damage; empty before the systems feed arrives
     * @param pips engines, shields and weapons pips, when the Helm page has arrived
     * @param banks her banks with at least one mount, at most {@link #BANK_ROWS}
     * @param moreBanks how many banks did not fit
     */
    public record OwnShip(List<Face> faces, Optional<Power> power, Optional<Plant> plant, Optional<Hull> hull,
            Optional<Pips> pips, List<Bank> banks, int moreBanks) {

        /**
         * Whether a feed filled the glass: the seat's own systems display, or a crewmate's crew status. Both set the
         * hull only when they have it; without either the glass reads NO FEED.
         *
         * @return true when the faces, power, plant and hull came from a feed
         */
        public boolean fed() {
            return hull.isPresent();
        }

        /** Nothing has arrived. */
        public static final OwnShip UNKNOWN = new OwnShip(List.of(), Optional.empty(), Optional.empty(),
                Optional.empty(), Optional.empty(), List.of(), 0);

        /**
         * @return the mean charge of the fitted, enabled faces, permille; empty with none
         */
        public OptionalInt shieldsPermille() {
            int sum = 0;
            int count = 0;
            for (Face face : faces) {
                if (face.fitted()) {
                    sum += face.enabled() && !face.collapsed() ? face.chargePermille() : 0;
                    count++;
                }
            }
            return count == 0 ? OptionalInt.empty() : OptionalInt.of(sum / count);
        }
    }

    /**
     * One row of the target panel's contact stack.
     *
     * @param token the contact's number, the only identity a client holds for it
     * @param relation its disclosed relation, empty when unknown
     * @param rangeMetres the range to its believed position, when one was disclosed
     * @param rangeBand its disclosed range band, when no position was
     * @param lock this seat's lock on it, empty when none
     * @param lockPermille how far this seat's acquisition has got
     * @param selected whether it is the seat's designated target
     */
    public record ContactRow(long token, Optional<IffRelation> relation, OptionalInt rangeMetres,
            Optional<Band> rangeBand, Optional<LockState> lock, int lockPermille, boolean selected) {
    }

    /**
     * The Helm's power pips. A record, not an array, so a panel's inputs compare and hash by value.
     *
     * @param engines engines pips
     * @param shields shields pips
     * @param weapons weapons pips
     */
    public record Pips(int engines, int shields, int weapons) {

        /**
         * @param family 0 engines, 1 shields, 2 weapons
         * @return that family's pips
         */
        public int of(int family) {
            return switch (family) {
                case 0 -> engines;
                case 1 -> shields;
                case 2 -> weapons;
                default -> throw new IllegalArgumentException("family " + family);
            };
        }
    }

    /**
     * A disclosed band: which of {@code count} buckets a value falls in.
     *
     * @param bucket the bucket, from 0
     * @param count how many buckets the scale has
     */
    public record Band(int bucket, int count) {
    }

    /**
     * Folds the own-ship panel.
     *
     * @param systems the seat's systems feed, empty before it arrives
     * @param readiness the seat's readiness feed, empty before it arrives
     * @param pipsWord the Helm page's power word, empty before it arrives
     * @param pips unpacks the power word into engines, shields, weapons
     * @return the panel's values
     */
    public static OwnShip ownShip(Optional<ShipSystemsProjection> systems,
            Optional<TacticalReadinessProjection> readiness, OptionalInt pipsWord,
            java.util.function.IntFunction<Pips> pips) {
        Objects.requireNonNull(systems, "systems");
        Objects.requireNonNull(readiness, "readiness");
        Objects.requireNonNull(pipsWord, "pipsWord");
        List<Face> faces = new ArrayList<>();
        Optional<Power> power = Optional.empty();
        Optional<Plant> plant = Optional.empty();
        Optional<Hull> hull = Optional.empty();
        if (systems.isPresent()) {
            ShipSystemsProjection report = systems.get();
            Map<ShieldRegion, SystemsShieldFace> byRegion = new EnumMap<>(ShieldRegion.class);
            for (SystemsShieldFace face : report.shields()) {
                byRegion.put(face.region(), face);
            }
            for (ShieldRegion region : ShieldRegion.values()) {
                SystemsShieldFace face = byRegion.get(region);
                faces.add(face == null ? new Face(region, false, false, false, 0)
                        : new Face(region, face.emitters() > 0, face.enabled(), face.collapsed(),
                                Math.max(0, Math.min(1000, face.chargePermille()))));
            }
            SystemsPowerSummary summary = report.power();
            if (summary.available()) {
                power = Optional.of(new Power(summary.generationWatts(), summary.generationCapacityWatts(),
                        summary.demandWatts(), summary.servedWatts(), summary.storedPermille()));
            }
            int running = 0;
            int hottest = 0;
            for (SystemsReactorRow reactor : report.reactors()) {
                if (reactor.mode() == ReactorMode.RUNNING) {
                    running++;
                }
                hottest = Math.max(hottest, reactor.heatPermille());
            }
            plant = Optional.of(new Plant(running, report.reactors().size() + report.omittedReactors(), hottest));
            hull = Optional.of(new Hull(report.destroyedBlocks(), report.damagedBlocks(),
                    report.breaches().size() + report.omittedBreaches()));
        }
        List<Bank> banks = new ArrayList<>();
        int more = 0;
        if (readiness.isPresent()) {
            for (BankReadiness bank : readiness.get().banks()) {
                if (bank.mounts() <= 0) {
                    continue;
                }
                if (banks.size() == BANK_ROWS) {
                    more++;
                    continue;
                }
                banks.add(new Bank(bank.bank(), bank.ready(), bank.mounts(), bank.bearing(), bank.heatPermille(),
                        bank.cooldownSeconds(), bank.rounds(), bank.hold()));
            }
        }
        Optional<Pips> unpacked = pipsWord.isPresent()
                ? Optional.of(pips.apply(pipsWord.getAsInt())) : Optional.empty();
        return new OwnShip(List.copyOf(faces), power, plant, hull, unpacked, List.copyOf(banks), more);
    }

    /**
     * The own-ship glass as a crew member beside someone else's chair sees it (ADR-0127 Amendment 3): the faces, power,
     * plant and hull from the crew status the server sent this viewer, and no pips or banks, which are the occupant's
     * own feeds.
     *
     * @param status the crew status this viewer holds for the chair's ship
     * @return the panel's values
     */
    public static OwnShip ownShip(dev.voidcraft.contract.systems.CrewStatusProjection status) {
        Objects.requireNonNull(status, "status");
        List<Face> faces = new ArrayList<>();
        for (dev.voidcraft.contract.systems.CrewStatusProjection.Face face : status.faces()) {
            faces.add(new Face(face.region(), face.fitted(), face.enabled(), face.collapsed(), face.chargePermille()));
        }
        Optional<Power> power = status.power().map(p -> new Power(p.generationWatts(), p.capacityWatts(),
                p.demandWatts(), p.servedWatts(), p.storedPermille()));
        return new OwnShip(List.copyOf(faces), power,
                Optional.of(new Plant(status.reactorsRunning(), status.reactors(), status.hottestReactorPermille())),
                Optional.of(new Hull(status.destroyedBlocks(), status.damagedBlocks(), status.breaches())),
                Optional.empty(), List.of(), 0);
    }

    /**
     * Folds the target panel's contact stack: the designated contact first, then locked ones, then the rest, at most
     * {@link #CONTACT_ROWS}.
     *
     * @param contacts the seat's own contacts
     * @param eyeX the eye's world x
     * @param eyeY the eye's world y
     * @param eyeZ the eye's world z
     * @return the rows
     */
    public static List<ContactRow> contacts(List<OverlayContact> contacts, double eyeX, double eyeY, double eyeZ) {
        List<OverlayContact> ordered = new ArrayList<>(contacts);
        ordered.sort((a, b) -> Integer.compare(order(a), order(b)));
        List<ContactRow> rows = new ArrayList<>();
        for (OverlayContact contact : ordered) {
            if (rows.size() == CONTACT_ROWS) {
                break;
            }
            OptionalInt range = OptionalInt.empty();
            if (contact.positioned()) {
                double dx = contact.positionX() - eyeX;
                double dy = contact.positionY() - eyeY;
                double dz = contact.positionZ() - eyeZ;
                range = OptionalInt.of((int) Math.round(Math.sqrt(dx * dx + dy * dy + dz * dz)));
            }
            Optional<Band> band = !contact.positioned() && contact.ranged() && contact.rangeBucketCount() > 0
                    ? Optional.of(new Band(contact.rangeBucket(), contact.rangeBucketCount())) : Optional.empty();
            rows.add(new ContactRow(contact.token().value(), contact.relation(), range, band, contact.lock(),
                    contact.lockProgressPermille(), contact.selected()));
        }
        return List.copyOf(rows);
    }

    private static int order(OverlayContact contact) {
        if (contact.selected()) {
            return 0;
        }
        return contact.lock().map(state -> state != LockState.RELEASED).orElse(false) ? 1 : 2;
    }
}
