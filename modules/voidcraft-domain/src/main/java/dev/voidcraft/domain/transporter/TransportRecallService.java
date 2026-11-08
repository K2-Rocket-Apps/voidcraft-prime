package dev.voidcraft.domain.transporter;

import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.transporter.TransportFaultCode;
import dev.voidcraft.model.transporter.TransportOperationKind;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Who may beam a paired crew member home, and with what consent (ADR-0152 Amendment 8, plan section 9.2). The holder's
 * own recall is its own consent. An operator's beam-up asks the holder, who has ten seconds to agree, unless they gave
 * standing consent. An emergency extraction needs the holder's emergency consent and an emergency: vacuum with the
 * suit below a quarter of its oxygen, health below 30%, a breached or burning room, or a distress call in the last
 * minute; without the consent it is a beam-up and asks. Nothing here moves anyone: every request that passes becomes
 * {@link TransportOperations#recall}, with all its checks. Server thread only.
 */
public final class TransportRecallService {

    /** How long a holder has to answer a beam-up prompt, ticks. */
    public static final long CONSENT_TICKS = 200;
    /** How long a distress call counts as an emergency, ticks. */
    public static final long DISTRESS_TICKS = 1_200;
    /** Health below which a holder is in an emergency. */
    public static final double EMERGENCY_HEALTH = 0.30;
    /** Suit oxygen below which a holder in vacuum is in an emergency. */
    public static final double EMERGENCY_OXYGEN = 0.25;
    /** The most prompts outstanding at once. */
    public static final int MAX_PROMPTS = 64;
    /** The most prompts one ship may have outstanding. */
    public static final int MAX_PROMPTS_PER_SHIP = 8;

    /**
     * A beam-up waiting for its holder's answer.
     *
     * @param request its id
     * @param communicator the communicator
     * @param holder who is asked
     * @param home the ship that would beam them
     * @param epoch the pairing's epoch when asked
     * @param expires the tick it lapses
     */
    public record Prompt(long request, long communicator, UUID holder, ShipKey home, long epoch, long expires) {

        public Prompt {
            Objects.requireNonNull(holder, "holder");
            Objects.requireNonNull(home, "home");
        }
    }

    private final CommunicatorRegistry registry;
    private final CommunicatorSeal seal;
    private final TransportOperations operations;
    private final ShipDirectory directory;
    private final TransportPassengerPort passengers;
    private final Consumer<Prompt> prompts;
    private TransportCrew crew = TransportCrew.EVERYONE;
    private TransportCrew pairingCrew;
    private TransportCrew recallCrew;
    private CommunicatorCells cells = CommunicatorCells.ALWAYS;
    /** How often pairings whose holder is no longer crew are revoked, ticks (plan section 9.1). */
    public static final long CREW_CHECK_TICKS = 20;
    private final Map<Long, Prompt> pending = new LinkedHashMap<>();
    private final Map<UUID, Long> distressUntil = new HashMap<>();
    private long nextRequest = 1;

    /**
     * @param registry the pairings
     * @param seal the world's seal
     * @param operations the transport operations
     * @param directory the live ships
     * @param passengers where each player is
     * @param prompts tells a holder they are asked
     */
    public TransportRecallService(CommunicatorRegistry registry, CommunicatorSeal seal, TransportOperations operations,
            ShipDirectory directory, TransportPassengerPort passengers, Consumer<Prompt> prompts) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.seal = Objects.requireNonNull(seal, "seal");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.directory = Objects.requireNonNull(directory, "directory");
        this.passengers = Objects.requireNonNull(passengers, "passengers");
        this.prompts = Objects.requireNonNull(prompts, "prompts");
    }

    /**
     * Who is a ship's crew: only crew may pair, and only crew are beamed home (plan section 9.1).
     *
     * @param rule the crew rule
     * @return this service
     */
    public TransportRecallService useCrew(TransportCrew rule) {
        this.crew = Objects.requireNonNull(rule, "rule");
        return this;
    }

    /**
     * Who may pair a communicator. Owned ships use this instead of {@link #useCrew}. Unset, pairing uses the crew rule.
     *
     * @param rule the pairing rule
     * @return this service
     */
    public TransportRecallService usePairing(TransportCrew rule) {
        this.pairingCrew = Objects.requireNonNull(rule, "rule");
        return this;
    }

    /**
     * Who may still recall. Owned ships use this instead of {@link #useCrew}. Unset, recall uses the crew rule.
     *
     * @param rule the recall rule
     * @return this service
     */
    public TransportRecallService useRecall(TransportCrew rule) {
        this.recallCrew = Objects.requireNonNull(rule, "rule");
        return this;
    }

    /**
     * Whether each paired crew member carries their communicator with charge (plan section 5.10).
     *
     * @param read the cells
     * @return this service
     */
    public TransportRecallService useCells(CommunicatorCells read) {
        this.cells = Objects.requireNonNull(read, "read");
        return this;
    }

    /**
     * @param player a player
     * @param ship a ship
     * @return whether they may pair a communicator to her
     */
    public boolean mayPair(UUID player, ShipKey ship) {
        return (pairingCrew == null ? crew : pairingCrew).crew(player, ship);
    }

    /**
     * What a communicator in a holder's hand names, when it is genuine and paired to them.
     *
     * @param holder who holds it
     * @param item the item's copy of its pairing
     * @return the pairing
     */
    public Optional<CommunicatorRegistry.Pairing> verify(UUID holder, ItemCopy item) {
        if (item == null || !seal.verify(item.id(), item.epoch(), holder, item.home(), item.seal())) {
            return Optional.empty();
        }
        // An orphaned pairing is still the holder's: it answers TARGET_DESTROYED, not UNPAIRED (plan section 9.5).
        return registry.find(item.id()).filter(pairing -> pairing.active() && pairing.epoch() == item.epoch()
                && pairing.holder().equals(holder) && pairing.home().value() == item.home());
    }

    /**
     * What a communicator item carries: a sealed copy of its pairing.
     *
     * @param id its id
     * @param epoch its epoch
     * @param home its home ship's key
     * @param seal its seal
     */
    public record ItemCopy(long id, long epoch, long home, String seal) {
    }

    /**
     * @param pairing a pairing
     * @return the copy an item of it carries
     */
    public ItemCopy copyOf(CommunicatorRegistry.Pairing pairing) {
        return new ItemCopy(pairing.id(), pairing.epoch(), pairing.home().value(),
                seal.seal(pairing.id(), pairing.epoch(), pairing.holder(), pairing.home().value()));
    }

    /**
     * The holder asks to be beamed home.
     *
     * @param holder who
     * @param item their communicator
     * @param tick the server tick now
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> recall(UUID holder, ItemCopy item, long tick) {
        Optional<CommunicatorRegistry.Pairing> pairing = verify(holder, item);
        if (pairing.isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        return start(pairing.orElseThrow(), TransportOperationKind.RECALL, tick);
    }

    /**
     * The holder calls distress: for a minute, an emergency extraction may take them.
     *
     * @param holder who
     * @param item their communicator
     * @param tick the server tick now
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> distress(UUID holder, ItemCopy item, long tick) {
        if (verify(holder, item).isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        distressUntil.put(holder, tick + DISTRESS_TICKS);
        return Optional.empty();
    }

    /**
     * An operator at the home ship asks to beam a crew member up, or to extract them.
     *
     * @param home the operator's ship
     * @param communicator the crew member's communicator
     * @param emergency whether it is an emergency extraction
     * @param tick the server tick now
     * @return why not, if refused; {@code CONSENT_REQUIRED} when the holder was asked
     */
    public Optional<TransportFaultCode> beamUp(ShipKey home, long communicator, boolean emergency, long tick) {
        Optional<CommunicatorRegistry.Pairing> found = registry.find(communicator)
                .filter(pairing -> pairing.active() && !pairing.orphaned() && pairing.home().equals(home));
        if (found.isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        CommunicatorRegistry.Pairing pairing = found.orElseThrow();
        // The lock is on the communicator's own signal (plan section 9.3): left behind, or with an empty cell, there is
        // nothing to lock on.
        switch (cells.cellOf(pairing.holder(), pairing.id())) {
            case NOT_CARRIED -> {
                return Optional.of(TransportFaultCode.COMMUNICATOR_NOT_CARRIED);
            }
            case EMPTY -> {
                return Optional.of(TransportFaultCode.COMMUNICATOR_DEPLETED);
            }
            case CHARGED -> {
            }
        }
        if (emergency && pairing.emergencyConsent()) {
            if (!inEmergency(pairing.holder(), tick)) {
                return Optional.of(TransportFaultCode.NO_EMERGENCY);
            }
            return start(pairing, TransportOperationKind.EMERGENCY_RECALL, tick);
        }
        if (pairing.standingConsent()) {
            return start(pairing, TransportOperationKind.REMOTE_BEAM_UP, tick);
        }
        if (pending.size() >= MAX_PROMPTS
                || pending.values().stream().filter(open -> open.home().equals(home)).count()
                        >= MAX_PROMPTS_PER_SHIP) {
            return Optional.of(TransportFaultCode.RATE_LIMITED);
        }
        for (Prompt open : pending.values()) {
            if (open.communicator() == communicator) {
                return Optional.of(TransportFaultCode.CONSENT_REQUIRED);
            }
        }
        Prompt prompt = new Prompt(nextRequest++, communicator, pairing.holder(), home, pairing.epoch(),
                tick + CONSENT_TICKS);
        pending.put(prompt.request(), prompt);
        prompts.accept(prompt);
        return Optional.of(TransportFaultCode.CONSENT_REQUIRED);
    }

    /**
     * A holder answers a beam-up prompt.
     *
     * @param holder who answers
     * @param request the prompt's id
     * @param accept whether they agree
     * @param tick the server tick now
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> answer(UUID holder, long request, boolean accept, long tick) {
        Prompt prompt = pending.get(request);
        if (prompt == null || !prompt.holder().equals(holder)) {
            return Optional.of(TransportFaultCode.STALE_OPERATION);
        }
        pending.remove(request);
        if (!accept || tick > prompt.expires()) {
            return Optional.of(TransportFaultCode.CONSENT_DENIED);
        }
        // The pairing must still be the one the prompt named: a re-pairing since asked is another ship's request.
        Optional<CommunicatorRegistry.Pairing> pairing = registry.find(prompt.communicator())
                .filter(found -> found.active() && !found.orphaned() && found.holder().equals(holder)
                        && found.home().equals(prompt.home()) && found.epoch() == prompt.epoch());
        if (pairing.isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        return start(pairing.orElseThrow(), TransportOperationKind.REMOTE_BEAM_UP, tick);
    }

    /**
     * Lets lapsed prompts and distress calls go, once a tick; and every {@value #CREW_CHECK_TICKS} ticks revokes each
     * pairing whose holder is no longer the home ship's crew (plan section 9.1: leaving a match side, or being taken
     * off her claim).
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        Iterator<Prompt> each = pending.values().iterator();
        while (each.hasNext()) {
            if (tick > each.next().expires()) {
                each.remove();
            }
        }
        distressUntil.values().removeIf(until -> until < tick);
        if (tick % CREW_CHECK_TICKS == 0) {
            for (CommunicatorRegistry.Pairing pairing : java.util.List.copyOf(registry.entries())) {
                if (pairing.active() && !pairing.orphaned()
                        && !(pairingCrew == null ? crew : pairingCrew).crew(pairing.holder(), pairing.home())) {
                    registry.revoke(pairing.id());
                    pending.values().removeIf(prompt -> prompt.communicator() == pairing.id());
                }
            }
        }
    }

    /**
     * The home ship's console revokes a crew member's communicator (plan section 9.1): its epoch moves on, so the item
     * answers {@code COMMUNICATOR_UNPAIRED} until it is paired again.
     *
     * @param home the console's ship
     * @param communicator the communicator
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> revoke(ShipKey home, long communicator) {
        Optional<CommunicatorRegistry.Pairing> found = registry.find(communicator)
                .filter(pairing -> pairing.active() && pairing.home().equals(home));
        if (found.isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        registry.revoke(communicator);
        pending.values().removeIf(prompt -> prompt.communicator() == communicator);
        return Optional.empty();
    }

    /**
     * The holder unpairs their own communicator (plan section 9.1).
     *
     * @param holder who
     * @param item their communicator
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> unpair(UUID holder, ItemCopy item) {
        Optional<CommunicatorRegistry.Pairing> pairing = verify(holder, item);
        if (pairing.isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        registry.revoke(pairing.get().id());
        pending.values().removeIf(prompt -> prompt.communicator() == pairing.get().id());
        return Optional.empty();
    }

    /**
     * The holder sets their communicator's consent: standing consent to a beam-up, and emergency consent (D-09).
     *
     * @param holder who
     * @param item their communicator
     * @param standing standing consent
     * @param emergency emergency consent
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> consent(UUID holder, ItemCopy item, boolean standing, boolean emergency) {
        Optional<CommunicatorRegistry.Pairing> pairing = verify(holder, item);
        if (pairing.isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        registry.setConsent(pairing.get().id(), standing, emergency);
        return Optional.empty();
    }

    /**
     * The holder cancels their own recall, if one is waiting to lock or charge (plan section 9.4's CANCEL).
     *
     * @param holder who
     * @param item their communicator
     * @param tick the server tick now
     * @return why not, if refused
     */
    public Optional<TransportFaultCode> cancel(UUID holder, ItemCopy item, long tick) {
        Optional<CommunicatorRegistry.Pairing> pairing = verify(holder, item);
        if (pairing.isEmpty()) {
            return Optional.of(TransportFaultCode.COMMUNICATOR_UNPAIRED);
        }
        return operations.cancelRecall(pairing.get().home(), holder, tick) ? Optional.empty()
                : Optional.of(TransportFaultCode.NO_TARGET);
    }

    /**
     * @param holder a crew member
     * @param tick the server tick now
     * @return whether an emergency condition holds for them (plan section 9.2)
     */
    public boolean inEmergency(UUID holder, long tick) {
        Long until = distressUntil.get(holder);
        if (until != null && until >= tick) {
            return true;
        }
        Optional<TransportPassengerPort.Presence> presence = passengers.locate(holder);
        if (presence.isEmpty()) {
            return false;
        }
        TransportPassengerPort.Presence at = presence.orElseThrow();
        return at.health() < EMERGENCY_HEALTH || at.breached()
                || at.oxygen() >= 0 && at.oxygen() < EMERGENCY_OXYGEN;
    }

    /**
     * A ship was destroyed: her communicators are orphaned, kept for the audit trail.
     *
     * @param ship the ship
     */
    public void shipRetired(ShipKey ship) {
        registry.orphan(ship);
        pending.values().removeIf(prompt -> prompt.home().equals(ship));
    }

    /** @return the prompts waiting, oldest first */
    public java.util.List<Prompt> pending() {
        return java.util.List.copyOf(pending.values());
    }

    private Optional<TransportFaultCode> start(CommunicatorRegistry.Pairing pairing, TransportOperationKind kind,
            long tick) {
        if (pairing.orphaned()) {
            return Optional.of(TransportFaultCode.TARGET_DESTROYED);
        }
        if (!(recallCrew == null ? crew : recallCrew).crew(pairing.holder(), pairing.home())) {
            // No longer her crew: a pairing is not a standing way aboard (plan section 9.1).
            return Optional.of(TransportFaultCode.NOT_CREW);
        }
        ShipResult<ShipHandle> home = directory.resolve(pairing.home());
        if (!home.isAvailable()) {
            ShipResult<ShipLifecycleState> state = directory.stateOf(pairing.home());
            if (state.isAvailable() && state.orElseThrow() == ShipLifecycleState.RETIRED) {
                // Destroyed: her communicators are orphaned, kept for the audit trail (plan section 9.5).
                registry.orphan(pairing.home());
                return Optional.of(TransportFaultCode.TARGET_DESTROYED);
            }
            return Optional.of(TransportFaultCode.TARGET_NOT_READY);
        }
        return operations.recall(home.orElseThrow(), pairing.holder(), kind, tick);
    }
}
