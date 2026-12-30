package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Operator-only reports of live seat beliefs. No lookup of the target hull or its undisclosed components. */
public final class DevTargeting {
    private static final int LIMIT = 64;
    private final KnowledgeLedger knowledge;
    private final TargetDesignationRegistry designations;

    public DevTargeting(KnowledgeLedger knowledge, TargetDesignationRegistry designations) {
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
        this.designations = Objects.requireNonNull(designations, "designations");
    }

    /** @return the selected ship's contacts by seat, with the scan depth and hold time each seat earned */
    public List<String> scan(ShipKey ship) {
        List<String> lines = new ArrayList<>();
        for (var observer : knowledge.all()) {
            var seat = observer.context();
            if (!seat.ship().equals(ship)) {
                continue;
            }
            for (var contact : observer.contacts()) {
                if (lines.size() == LIMIT) {
                    lines.add("scan truncated at " + LIMIT + " contacts");
                    return List.copyOf(lines);
                }
                lines.add(seat.role().path() + " " + seat.id() + " contact=" + contact.token().value()
                        + " tier=" + contact.tier() + " observed=" + contact.observedTier()
                        + " held=" + contact.heldTicks() + " ticks state=" + contact.state());
            }
        }
        return lines.isEmpty() ? List.of(ship + " has no observed contacts") : List.copyOf(lines);
    }

    /** @return the observer-local designation, selected parts and tracking list currently held at each seat */
    public List<String> targetSet(ShipKey ship) {
        List<String> lines = new ArrayList<>();
        for (var observer : knowledge.all()) {
            var seat = observer.context();
            if (!seat.ship().equals(ship)) {
                continue;
            }
            if (lines.size() == LIMIT) {
                lines.add("targetset truncated at " + LIMIT + " seats");
                break;
            }
            String aim = designations.of(seat.id()).map(order -> "contact=" + order.contact().value()
                    + " aim=" + describe(order.aim())).orElse("no designation");
            lines.add(seat.role().path() + " " + seat.id() + " " + aim
                    + " tracks=" + designations.tracks(seat.id()));
        }
        return lines.isEmpty() ? List.of(ship + " has no observing seats") : List.copyOf(lines);
    }

    private static String describe(AimSpec aim) {
        if (!(aim instanceof AimSpec.Salvo salvo)) {
            return aim.toString();
        }
        String mode = (salvo.destroy() ? "DESTROY " : "DISABLE ") + (salvo.spread() ? "SPREAD " : "FOCUS ");
        if (salvo.whole()) {
            return mode + "whole ship";
        }
        if (salvo.networkIndex() != 0) {
            return mode + "network=" + salvo.networkIndex() + " version=" + salvo.networkVersion();
        }
        List<String> members = new ArrayList<>();
        for (TargetGroup group : TargetGroup.values()) {
            if (salvo.includes(group)) {
                members.add(group.name());
            }
        }
        for (int index = 0; index < 16; index++) {
            if ((salvo.parts() & (1 << index)) != 0) {
                members.add("part " + (index + 1));
            }
        }
        return mode + String.join(", ", members);
    }
}
