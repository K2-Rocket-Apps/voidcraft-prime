package dev.voidcraft.domain.station;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.firecontrol.ArmamentSlots;
import dev.voidcraft.domain.firecontrol.SeatAim;
import dev.voidcraft.domain.firecontrol.WeaponBankIndex;
import dev.voidcraft.domain.firecontrol.WeaponBankPlanner;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.weapon.OwnHullInterlock;
import dev.voidcraft.domain.weapon.OwnHullLine;
import dev.voidcraft.domain.weapon.WeaponCommandOrigin;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.firecontrol.AimMode;
import dev.voidcraft.model.firecontrol.BankFamily;
import dev.voidcraft.model.firecontrol.BankSelector;
import dev.voidcraft.model.firecontrol.FireMount;
import dev.voidcraft.model.firecontrol.FireRefusal;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies {@code voidcraft:weapon.request_bank_fire}: one press, every mount a selector names, each
 * fired only if it is ready, bears on the seat's own target, and has a clear line (Issue #272,
 * ADR-0071).
 *
 * <p><b>Authority.</b> The command names only the commanding ship and two choices a button makes: which
 * mounts ({@link BankSelector}) and how they are aimed. Stage 9 refuses any other ship as unavailable.
 * The target is this seat's own designation, resolved here from the session the pipeline admitted
 * the command under ({@link SeatAim}), so a seat can neither aim at a point of its choosing nor borrow
 * another seat's designation. Every aim, every mount and every refusal is decided on the server.
 *
 * <p><b>Bounded.</b> The selector is expanded against the ship's event-maintained
 * {@link WeaponBankIndex}, never by walking its components; the pure {@link WeaponBankPlanner}
 * traces at most {@link WeaponBankPlanner#MAXIMUM_FAN_OUT} lines, so at most that many mounts fire.
 *
 * <p><b>Honest.</b> A planned shot still goes through the weapon or launcher system's own checks,
 * exactly as a single press does; each answer reaches the seat's fire results through
 * {@link BankFireObserver}, counted per bank, so a salvo says how many fired and why the rest did not.
 * The own-hull trace the planner ran is the interlock's queue-time check ({@link OwnHullInterlock#VERIFIED}),
 * and the weapon system still guards the shot when it resolves. A launched round steers to the
 * target from its tube's line; it does not path-plan around its own ship after arming, which is why a
 * tube fires only when the target bears within 45 degrees of its facing.
 */
@CalledOn(ThreadRole.GAME)
public final class WeaponBankFireHandler implements StationCommandHandler {

    private final ComponentRegistry components;
    private final WeaponBankIndex banks;
    private final WeaponSystem weapons;
    private final LauncherSystem launchers;
    private final SeatAim aim;
    private final ShipStatePort ships;
    private final ShipBlockPort blocks;
    private final BankFireObserver observer;

    /**
     * @param components the registry mounts are read from
     * @param banks the ship's weapon banks, kept by component events
     * @param weapons the authoritative weapon system
     * @param launchers the authoritative launcher system
     * @param aim where each seat's designation lies
     * @param ships each ship's current frame, for the own-hull traces
     * @param blocks each ship's cells, for the own-hull traces
     * @param observer told every mount's answer, for the seat's fire results
     */
    public WeaponBankFireHandler(
            ComponentRegistry components,
            WeaponBankIndex banks,
            WeaponSystem weapons,
            LauncherSystem launchers,
            SeatAim aim,
            ShipStatePort ships,
            ShipBlockPort blocks,
            BankFireObserver observer) {
        this.components = Objects.requireNonNull(components, "components");
        this.banks = Objects.requireNonNull(banks, "banks");
        this.weapons = Objects.requireNonNull(weapons, "weapons");
        this.launchers = Objects.requireNonNull(launchers, "launchers");
        this.aim = Objects.requireNonNull(aim, "aim");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.observer = Objects.requireNonNull(observer, "observer");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.WEAPON_REQUEST_BANK_FIRE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.BankFirePayload && target instanceof CommandTarget.OnShip;
    }

    /**
     * Stage 9: the command must name the seat's own ship, and a single-mount selector a slot that
     * ship has. Anything else is unavailable, one answer for both, as every targeted handler gives.
     */
    @Override
    public Optional<StationFault> resolveTarget(AdmittedCommand command) {
        ShipKey named = ((CommandTarget.OnShip) command.envelope().target()).ship();
        if (!named.equals(command.session().ship()) || !named.equals(command.envelope().ship().ship())) {
            return Optional.of(unavailable(command));
        }
        BankSelector selector = ((CommandPayload.BankFirePayload) command.envelope().payload()).selector();
        if (selector instanceof BankSelector.Mount mount
                && ArmamentSlots.keyOf(components, named, mount.mount(), mount.slot()).isEmpty()) {
            return Optional.of(unavailable(command));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        ShipHandle ship = command.envelope().ship();
        CommandPayload.BankFirePayload payload = (CommandPayload.BankFirePayload) command.envelope().payload();
        long sequence = command.envelope().sequence();
        List<ComponentKey> named = expand(ship.ship(), payload.selector());
        if (named.isEmpty()) {
            observer.onBankFireRefused(command.session().key(), sequence, ship.ship(),
                    Optional.of(payload.selector()), FireRefusal.NO_MOUNT, command.tick());
            return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE,
                    command.session().ship(), command.session().station()));
        }
        Optional<SeatAim.Target> target = aim.designated(command.session(), ship, command.tick());
        List<WeaponBankPlanner.Candidate> candidates = candidates(ship.ship(), named);
        ShipResult<ShipFrame> frame = ships.frameOf(ship);
        WeaponBankPlanner.LineOfFire line = (candidate, direction) -> frame.isAvailable()
                ? OwnHullLine.trace(blocks, ship, frame.orElseThrow(), candidate.muzzle(), direction,
                        candidate.rangeMetres())
                : OwnHullLine.Verdict.UNREADABLE;
        WeaponBankPlanner.Plan plan;
        // Keep the solved point paired with its own ship in planner order, designation first.
        List<SeatAim.Target> solved = new ArrayList<>();
        target.ifPresent(solved::add);
        if (target.isPresent() && payload.aim() != AimMode.BORESIGHT) {
            solved.addAll(aim.spread(command.session(), ship, command.tick()));
        }
        if (payload.aim() == AimMode.EVERY_HOSTILE || payload.aim() == AimMode.TRACKED) {
            // ADR-0106 (amending ADR-0093): the designation and every other target share the press, its guns spread
            // evenly over them. EVERY_HOSTILE's others are the hostiles this seat's sensors hold; TRACKED's are the
            // contacts the seat tracks, and a tube is offered any of those its own lock guides.
            List<WeaponBankPlanner.SpreadTarget> targets = new ArrayList<>();
            boolean tracked = payload.aim() == AimMode.TRACKED;
            if (target.isPresent()) {
                // A TRACKED press offers a tube only a target past a torpedo's arming run: one nearer is a dud.
                for (SeatAim.Target point : solved) {
                    targets.add(new WeaponBankPlanner.SpreadTarget(point.aim(),
                            !tracked || pastArmingRun(point, frame)));
                }
                List<SeatAim.Target> others = tracked
                        ? aim.tracked(command.session(), ship, command.tick())
                        : aim.hostiles(command.session(), ship, command.tick());
                for (SeatAim.Target other : others) {
                    if (solved.stream().anyMatch(held -> held.ship().equals(other.ship()))) {
                        continue;
                    }
                    solved.add(other);
                    targets.add(new WeaponBankPlanner.SpreadTarget(other.aim(),
                            tracked && aim.guiding(command.session(), other.ship()) && pastArmingRun(other, frame)));
                }
            }
            // The press's own sequence turns the ties, so lone shots go round every target (ADR-0106).
            plan = WeaponBankPlanner.planSpread(candidates, targets, line, sequence);
        } else if (solved.size() > 1) {
            plan = WeaponBankPlanner.planSpread(candidates, solved.stream()
                    .map(point -> new WeaponBankPlanner.SpreadTarget(point.aim(), true)).toList(), line, sequence);
        } else {
            // ADR-0095: a mount whose shot cannot reach the target's nearest skin is refused, not fired.
            AimMode mode = payload.aim();
            if (mode == AimMode.DESIGNATION_OR_BORESIGHT && target.isEmpty()
                    && aim.requiresSolution(command.session(), ship)) {
                mode = AimMode.DESIGNATION;
            }
            plan = WeaponBankPlanner.planAt(candidates, target.map(SeatAim.Target::aim), mode, line);
        }
        List<BankFireObserver.Planned> refusals = new ArrayList<>(plan.refusals().size());
        for (WeaponBankPlanner.Refusal refusal : plan.refusals()) {
            refusals.add(new BankFireObserver.Planned(refusal.candidate().key(), refusal.candidate().mount(),
                    refusal.candidate().bank(), refusal.reason()));
        }
        observer.onBankFirePlanned(command.session().key(), sequence, ship.ship(), payload.selector(), refusals,
                command.tick());
        StationAttackPrincipal principal = StationAttackPrincipal.from(command);
        int fired = 0;
        for (WeaponBankPlanner.Shot shot : plan.shots()) {
            WeaponBankPlanner.Candidate candidate = shot.candidate();
            if (candidate.mount() == FireMount.WEAPON) {
                WeaponResult<Void> result = weapons.requestFire(WeaponCommandOrigin.SERVER, ship, candidate.key(),
                        shot.aim(), principal, sequence, command.tick(), OwnHullInterlock.VERIFIED);
                observer.onBankWeaponShot(command.session().key(), sequence, ship.ship(), candidate.key(),
                        candidate.bank(), result.fault(), command.tick());
                fired += result.isAvailable() ? 1 : 0;
            } else {
                // The planner fires a tube only with a target in hand; its round steers to the ship it was laid on.
                Optional<SeatAim.Target> selected = shot.target() < solved.size()
                        ? Optional.of(solved.get(shot.target())) : target;
                Optional<TargetRef> round = selected.map(held -> new TargetRef(held.ship()));
                LauncherResult<Void> result = launchers.requestLaunch(LauncherCommandOrigin.SERVER, ship,
                        candidate.key(), round, shot.aim(), selected.flatMap(SeatAim.Target::guidanceAim),
                        principal, sequence, command.tick());
                observer.onBankLaunch(command.session().key(), sequence, ship.ship(), candidate.key(),
                        candidate.bank(), round, result.fault(), command.tick());
                fired += result.isAvailable() ? 1 : 0;
            }
        }
        return fired > 0
                ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.COMPONENT_UNAVAILABLE,
                        command.session().ship(), command.session().station()));
    }

    /** Whether a target lies past a torpedo's arming run from this ship, by the seat's belief (ADR-0106). */
    private static boolean pastArmingRun(SeatAim.Target target, ShipResult<ShipFrame> frame) {
        return frame.isAvailable() && target.believedModel().minus(frame.orElseThrow().modelAnchor()).length()
                >= dev.voidcraft.model.automation.EngagementDoctrine.torpedoMinimumMetres();
    }

    /** The mounts a selector names on one ship, in the order they are considered: slot order. */
    private List<ComponentKey> expand(ShipKey ship, BankSelector selector) {
        if (selector instanceof BankSelector.Family family) {
            return banks.mountsOf(ship, family.family());
        }
        if (selector instanceof BankSelector.Bank bank) {
            return banks.mountsOf(ship, bank.bank());
        }
        if (selector instanceof BankSelector.Mount mount) {
            return ArmamentSlots.keyOf(components, ship, mount.mount(), mount.slot()).map(List::of).orElse(List.of());
        }
        // FIRE ALL: every energy mount, every flak cannon (in no bank, Issue #716), then every tube, so a press
        // fires everything that bears (ADR-0090).
        List<ComponentKey> all = new ArrayList<>(banks.energyMountsOf(ship));
        all.addAll(banks.flakMountsOf(ship));
        all.addAll(banks.mountsOf(ship, BankFamily.LAUNCHER));
        return all;
    }

    private List<WeaponBankPlanner.Candidate> candidates(ShipKey ship, List<ComponentKey> named) {
        Map<ComponentKey, Integer> slots = new HashMap<>();
        Map<ComponentKey, ComponentRecord> feeding = new HashMap<>();
        boolean anyLauncher = false;
        boolean anyWeapon = false;
        List<ComponentRecord> records = new ArrayList<>(named.size());
        for (ComponentKey key : named) {
            Optional<ComponentRecord> record = components.get(key, ship).value();
            if (record.isEmpty()) {
                continue;
            }
            records.add(record.orElseThrow());
            anyLauncher |= record.orElseThrow().extension().orElse(null) instanceof LauncherExtension;
            anyWeapon |= record.orElseThrow().extension().orElse(null) instanceof WeaponExtension;
        }
        if (anyWeapon) {
            number(ArmamentSlots.weapons(components, ship), slots);
        }
        if (anyLauncher) {
            number(ArmamentSlots.launchers(components, ship), slots);
            for (ComponentRecord magazine : components.byCapability(ship, LauncherTypes.MAGAZINE_CAPABILITY)) {
                if (magazine.extension().orElse(null) instanceof MagazineExtension loaded) {
                    loaded.feedsLauncher().ifPresent(launcher -> feeding.putIfAbsent(launcher, magazine));
                }
            }
        }
        List<WeaponBankPlanner.Candidate> candidates = new ArrayList<>(records.size());
        for (ComponentRecord record : records) {
            Optional<WeaponBank> bank = WeaponBankIndex.firingBankOf(record);
            if (bank.isEmpty()) {
                continue;
            }
            int slot = slots.getOrDefault(record.key(), 0);
            if (record.extension().orElse(null) instanceof WeaponExtension) {
                candidates.add(WeaponBankPlanner.weapon(record, bank.orElseThrow(), slot));
            } else if (record.extension().orElse(null) instanceof LauncherExtension) {
                candidates.add(WeaponBankPlanner.launcher(
                        record, Optional.ofNullable(feeding.get(record.key())), bank.orElseThrow(), slot));
            }
        }
        return candidates;
    }

    private static void number(List<ComponentRecord> ordered, Map<ComponentKey, Integer> slots) {
        for (int index = 0; index < ordered.size(); index++) {
            slots.put(ordered.get(index).key(), index + 1);
        }
    }

    private static StationFault unavailable(AdmittedCommand command) {
        return StationFault.of(StationFaultCode.TARGET_UNAVAILABLE, command.session().ship(),
                command.session().station());
    }
}
