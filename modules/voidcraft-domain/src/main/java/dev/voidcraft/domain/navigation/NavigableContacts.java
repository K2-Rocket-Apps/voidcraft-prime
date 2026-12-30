package dev.voidcraft.domain.navigation;

import dev.voidcraft.domain.helm.AutopilotTargetFixes;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.helm.AutopilotTarget;
import dev.voidcraft.model.helm.HullBox;
import dev.voidcraft.model.helm.HullOutline;
import dev.voidcraft.model.helm.NavFix;
import dev.voidcraft.model.helm.WaypointGeometry;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosureMatrix;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Which of a Helm seat's own contacts it can navigate by, and where they are believed to be
 * (Issue #283, ADR-0077).
 *
 * <p><b>Navigable means the seat has been told where it is.</b> A contact is one the Helm can
 * select, approach or follow only while it is still plotted and its scan tier discloses
 * {@link KnowledgeField#ESTIMATED_POSITION} to the seat's own role — a classification or better
 * (ADR-0031's matrix; the field is not role-gated). A detection tells a seat a bearing and a range
 * band and nothing it could fly to, and steering toward the hidden estimate anyway would turn the
 * autopilot's closing distance into a range oracle. So "Next contact" steps only through contacts
 * that pass, the station pipeline refuses a token that does not, and a selected contact that stops
 * passing reads as lost.
 *
 * <p><b>It is only ever the seat's own knowledge.</b> Every lookup is keyed by the seat's observer
 * id (its session), exactly as {@code BridgeStatusSourceImpl.nextDesignation} and the targeting
 * handlers key theirs, and a lookup for a seat at another ship or role answers nothing.
 *
 * <p>The fix is the seat's belief — the contact estimate its sensors earned, snapped to that
 * uncertainty — and never the target's transform. It is not extrapolated between observations:
 * a follow flies on the believed velocity as well as the position, so it does not fall further
 * behind a stale position, and a belief that is not refreshed decays into {@code TARGET_LOST}
 * rather than into a guess.
 */
public final class NavigableContacts implements AutopilotTargetFixes {

    private final KnowledgeLedger knowledge;
    private final NavTargetRegistry selections;
    private HullBoxes hulls = HullBoxes.NONE;
    private HullOutlines outlines = HullOutlines.NONE;

    /**
     * @param knowledge the authoritative per-seat knowledge
     * @param selections what each Helm seat has selected
     */
    public NavigableContacts(KnowledgeLedger knowledge, NavTargetRegistry selections) {
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.selections = Objects.requireNonNull(selections, "selections");
    }

    /**
     * Whether a seat holding {@code grants} can navigate by one of its contacts.
     *
     * @param contact the seat's contact
     * @param grants the domains the seat's role holds
     * @return true while it is plotted and its position is disclosed to that role
     */
    public static boolean navigable(ContactRecord contact, Set<CommandDomain> grants) {
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(grants, "grants");
        return contact.state().plotted()
                && DisclosureMatrix.INSTANCE.disclosedAt(contact.tier(), grants)
                        .contains(KnowledgeField.ESTIMATED_POSITION);
    }

    /**
     * One of a seat's navigable contacts.
     *
     * @param observer the seat
     * @param contact its own token
     * @return the contact, empty when the seat does not hold it or cannot navigate by it
     */
    public Optional<ContactRecord> resolve(ObserverId observer, ContactToken contact) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(contact, "contact");
        return knowledge.knowledgeOf(observer).flatMap(seat -> seat.byToken(contact)
                .filter(record -> navigable(record, seat.context().grants())));
    }

    /**
     * A seat's navigation target.
     *
     * @param observer the seat
     * @return its token, empty when it has selected nothing
     */
    public Optional<ContactToken> selected(ObserverId observer) {
        return selections.of(observer);
    }

    /**
     * Selects a seat's navigation target. The caller has already resolved it.
     *
     * @param observer the seat
     * @param contact its own token
     */
    public void select(ObserverId observer, ContactToken contact) {
        selections.select(observer, contact);
    }

    /**
     * Clears a seat's navigation target.
     *
     * @param observer the seat
     * @return true when there was one
     */
    public boolean clear(ObserverId observer) {
        return selections.clear(observer);
    }

    /**
     * What a Helm console's "Next contact" key selects: the seat's next navigable contact after
     * the one it has selected, in its own token order, wrapping round.
     *
     * <p>Keyed and filtered as Tactical's designate-next is ({@code BridgeStatusSourceImpl}): by the
     * session, and only for the seat at this ship in this role, so a player holding two seats steps
     * through the contacts of the seat they pressed the key at.
     *
     * @param session the seat's session
     * @param ship the ship its console belongs to
     * @param role its console's role
     * @return the next token value, empty when the seat can navigate by nothing
     */
    public Optional<Long> next(SessionKey session, ShipKey ship, StationRole role) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        ObserverId observer = new ObserverId(session.session());
        Optional<ObserverKnowledge> held = seat(observer, ship, role);
        if (held.isEmpty()) {
            return Optional.empty();
        }
        List<Long> tokens = new ArrayList<>();
        for (ContactRecord contact : held.get().contacts()) {
            if (navigable(contact, held.get().context().grants())) {
                tokens.add(contact.token().value());
            }
        }
        if (tokens.isEmpty()) {
            return Optional.empty();
        }
        Collections.sort(tokens);
        long current = selections.of(observer).map(ContactToken::value).orElse(0L);
        for (long token : tokens) {
            if (token > current) {
                return Optional.of(token);
            }
        }
        return Optional.of(tokens.get(0));
    }

    /**
     * A seat's navigation target as its Helm console reads it: the token, and how far away the seat
     * believes it is.
     *
     * @param session the seat's session
     * @param ship the ship its console belongs to
     * @param role its console's role
     * @param from where the seat's own ship is
     * @return the selection, empty when the seat has selected nothing
     */
    public Optional<Selection> selection(SessionKey session, ShipKey ship, StationRole role, WorldPoint from) {
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(from, "from");
        ObserverId observer = new ObserverId(session.session());
        if (seat(observer, ship, role).isEmpty()) {
            return Optional.empty();
        }
        return selections.of(observer).map(token -> new Selection(token, resolve(observer, token)
                .map(contact -> OptionalDouble.of(contact.estimate().position().distanceTo(from)))
                .orElse(OptionalDouble.empty())));
    }

    /**
     * The navigation target some seat at one ship's console of one role has selected and can still
     * navigate by — for the developer autopilot command, which holds the stick with a server grant
     * and so has no seat of its own. It reads the selection a seated crew member made; it does not
     * select anything, and it discloses nothing the seat does not already know.
     *
     * @param ship the ship
     * @param role the console role, Helm for the autopilot
     * @return the first such seat's target, in the order seats first selected one
     */
    public Optional<AutopilotTarget> selectedAboard(ShipKey ship, StationRole role) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        for (ObserverId observer : selections.observers()) {
            if (seat(observer, ship, role).isEmpty()) {
                continue;
            }
            Optional<ContactToken> token = selections.of(observer)
                    .filter(selected -> resolve(observer, selected).isPresent());
            if (token.isPresent()) {
                return Optional.of(new AutopilotTarget(observer, token.get()));
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<NavFix> fixOf(AutopilotTarget target, TickStamp now) {
        Objects.requireNonNull(target, "target");
        return resolve(target.observer(), target.contact()).map(contact -> {
            WorldPoint believed = contact.estimate().position();
            // Her box as it is, carried to where the seat believes she is: its shape and attitude are what a
            // seat that can navigate by her sees, and its position error is the estimate's own (ADR-0095).
            Optional<HullBox> hull = hulls.hullOf(contact.target()).map(box -> box.movedBy(
                    believed.minus(WaypointGeometry.shipPosition(box.axes()))));
            // ADR-0095 Amendment 1: and the silhouette the seat was shown of her, about that box, so a circle round
            // a big hull clears her plating rather than her box.
            boolean shown = contact.believed().stream()
                    .anyMatch(field -> field.field() == KnowledgeField.HULL_SILHOUETTE);
            Optional<HullOutline> outline = hull.isEmpty() || !shown ? Optional.empty()
                    : hulls.hullOf(contact.target()).flatMap(box -> outlines.outlineOf(target.observer(),
                            contact.target(), box,
                            contact.tier(), contact.lastObserved().tick(), now));
            return new NavFix(believed, contact.estimate().velocity(), hull, outline);
        });
    }

    @Override
    public Optional<HullBox> hullOf(ShipKey ship) {
        return hulls.hullOf(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Wires where hulls are (ADR-0095). The ledger this is built on exists before the shield system does, so
     * the composition root hands the boxes over once it has built them; until then every standoff is flown
     * from a point.
     *
     * @param hulls the hull boxes
     */
    public void useHulls(HullBoxes hulls) {
        this.hulls = Objects.requireNonNull(hulls, "hulls");
    }

    /**
     * Wires where each seat's outline of a hull comes from (ADR-0095 Amendment 1). Until this is called every circle
     * is drawn round a box.
     *
     * @param outlines the outlines
     */
    public void useOutlines(HullOutlines outlines) {
        this.outlines = Objects.requireNonNull(outlines, "outlines");
    }

    private Optional<ObserverKnowledge> seat(ObserverId observer, ShipKey ship, StationRole role) {
        return knowledge.knowledgeOf(observer)
                .filter(seat -> seat.context().ship().equals(ship) && seat.context().role().equals(role));
    }

    /**
     * A Helm seat's navigation target and its believed range.
     *
     * @param contact the seat's own token
     * @param rangeMetres the believed range, empty when the seat can no longer navigate by it
     */
    public record Selection(ContactToken contact, OptionalDouble rangeMetres) {

        public Selection {
            Objects.requireNonNull(contact, "contact");
            Objects.requireNonNull(rangeMetres, "rangeMetres");
        }
    }
}
