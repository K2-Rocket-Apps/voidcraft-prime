package dev.voidcraft.client.hud;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.KnowledgeProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.sensor.TargetSolutionProjection;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedField;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/** Issue #216: per-observer Science reports for the conformal overlay's tests, built as a projector would. */
public final class OverlayFixtures {

    /** A 16:9 view, 640×360 scaled pixels, 70° vertical field of view. */
    public static final int WIDTH = 640;
    public static final int HEIGHT = 360;
    public static final double FOV = 70.0;

    private OverlayFixtures() {
    }

    /** A view from the origin looking north (−Z), level, with the observer standing still. */
    public static ViewPose north() {
        return ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, FOV, WIDTH, HEIGHT).withObserverVelocity(0, 0, 0);
    }

    /** One contact, field by field. */
    public static final class Contact {

        private final long token;
        private ContactState state = ContactState.TRACKED;
        private ScanTier tier = ScanTier.DEEP;
        private int confidence = 1000;
        private int age = 0;
        private Provenance provenance = Provenance.OWN_SENSORS;
        private final List<DisclosedField> fields = new ArrayList<>();
        private Set<CommandDomain> grants = Set.of();

        public Contact(long token) {
            this.token = token;
            fields.add(new DisclosedField(KnowledgeField.PRESENCE, DisclosedValue.Existence.PRESENT));
        }

        public Contact tier(ScanTier value) {
            tier = value;
            return this;
        }

        public Contact state(ContactState value) {
            state = value;
            return this;
        }

        public Contact confidence(int permille) {
            confidence = permille;
            return this;
        }

        public Contact age(int ticks) {
            age = ticks;
            return this;
        }

        public Contact provenance(Provenance value) {
            provenance = value;
            return this;
        }

        public Contact bearing(int bucket, int count) {
            fields.add(new DisclosedField(KnowledgeField.BEARING, new DisclosedValue.Bucket(bucket, count)));
            return this;
        }

        public Contact range(int bucket, int count) {
            fields.add(new DisclosedField(KnowledgeField.RANGE_BAND, new DisclosedValue.Bucket(bucket, count)));
            return this;
        }

        /** A position in metres, disclosed at the tier's precision: exact at DEEP, the 16 m grid at BETTER. */
        public Contact position(double x, double y, double z) {
            fields.add(new DisclosedField(KnowledgeField.ESTIMATED_POSITION, vector(x, y, z)));
            return this;
        }

        /** A velocity in metres per second, disclosed at the tier's precision. */
        public Contact velocity(double x, double y, double z) {
            fields.add(new DisclosedField(KnowledgeField.ESTIMATED_VELOCITY, vector(x, y, z)));
            return this;
        }

        public Contact relation(IffRelation relation) {
            fields.add(new DisclosedField(KnowledgeField.IFF_RELATION, relation.bucket()));
            return this;
        }

        /** The command domains the observer's role holds, for the role-gated analysis fields. */
        public Contact grants(CommandDomain... domains) {
            grants = Set.of(domains);
            return this;
        }

        public Contact field(KnowledgeField field, DisclosedValue value) {
            fields.add(new DisclosedField(field, value));
            return this;
        }

        private DisclosedValue.Vector vector(double x, double y, double z) {
            int quantum = tier == ScanTier.DEEP ? 1 : 1600;
            return new DisclosedValue.Vector(snap(x, quantum), snap(y, quantum), snap(z, quantum), quantum);
        }

        private static long snap(double metres, int quantum) {
            return Math.round(metres * 100.0 / quantum) * quantum;
        }

        public ContactProjection build() {
            // A contact whose depth has decayed to nothing discloses no field at all, not even presence.
            List<DisclosedField> disclosed = tier == ScanTier.NONE ? List.of() : fields;
            return new ContactProjection(new ContactToken(token), state, tier, new Confidence(confidence), age,
                    provenance, grants, disclosed);
        }
    }

    public static Contact contact(long token) {
        return new Contact(token);
    }

    /** A fully classified hostile at a believed position, with a velocity. */
    public static ContactProjection hostileAt(long token, double x, double y, double z) {
        return contact(token).bearing(0, 16).range(4, 16).position(x, y, z).velocity(0, 0, 0)
                .relation(IffRelation.HOSTILE).build();
    }

    /** A basic detection: a coarse bearing and range, nothing else. */
    public static ContactProjection bearingOnly(long token, int bearingBucket) {
        return contact(token).tier(ScanTier.BASIC).bearing(bearingBucket, 4).range(1, 4).build();
    }

    /** A report builder. */
    public static final class Report {

        private final List<ContactProjection> contacts = new ArrayList<>();
        private final List<LockProjection> locks = new ArrayList<>();
        private final List<ScanProgressProjection> progress = new ArrayList<>();
        private Optional<TargetSolutionProjection> solution = Optional.empty();
        private InterferenceBand band = InterferenceBand.NONE;

        public Report with(ContactProjection... added) {
            contacts.addAll(List.of(added));
            return this;
        }

        public Report band(int token, int uncertaintyBand) {
            ContactProjection contact = contacts.stream().filter(c -> c.token().value() == token).findFirst()
                    .orElseThrow();
            progress.add(new ScanProgressProjection(contact.token(), contact.tier(), ScanTier.DEEP, 0, uncertaintyBand,
                    ScanProgressProjection.DEFAULT_UNCERTAINTY_BANDS));
            return this;
        }

        public Report lock(long token, LockState state, int progressPermille) {
            int quality = state.guiding() ? 800 : 0;
            locks.add(new LockProjection(new ContactToken(token), state, LockCause.ACQUIRED, quality, progressPermille,
                    InterferenceBand.NONE));
            return this;
        }

        public Report select(long token) {
            solution = Optional.of(new TargetSolutionProjection(new ContactToken(token), ScanTier.DEEP, 900, 0,
                    OptionalInt.empty(), Optional.empty(), false));
            return this;
        }

        public Report jammed(InterferenceBand value) {
            band = value;
            return this;
        }

        public ScienceProjection build() {
            return new ScienceProjection(new KnowledgeProjection(1L, contacts), progress, solution, locks, band,
                    Optional.empty());
        }
    }

    public static Report report() {
        return new Report();
    }

    /** The mark for one token, or a failure naming what was drawn. */
    public static OverlayMark markOf(List<OverlayMark> marks, long token) {
        return marks.stream().filter(mark -> mark.token().value() == token).findFirst()
                .orElseThrow(() -> new AssertionError("no mark for " + token + " in " + marks));
    }
}
