package dev.voidcraft.client.tactical.holo;

import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Where each contact has been believed to be (ADR-0135 Amendment 3): the trail the holotank draws behind it.
 *
 * <p>A trail is this seat's own memory of the positions its own Science reports disclosed, in the order they arrived.
 * Nothing is added to it but a disclosed {@code ESTIMATED_POSITION}, nothing is interpolated, and a contact the report
 * no longer carries is forgotten with its trail. A contact with no position has no trail.
 */
public final class ContactTrails {

    /** The most points one trail keeps. */
    public static final int MAX_POINTS = 24;

    /** The most contacts trails are kept for. */
    public static final int MAX_CONTACTS = 64;

    /** A point is added once the contact has moved this far from the trail's newest, metres. */
    public static final double STEP_METRES = 12.0;

    private final Map<Long, ArrayDeque<double[]>> trails = new LinkedHashMap<>();

    /**
     * Records one report's positions.
     *
     * @param contacts the contacts the report disclosed
     */
    public void observe(OverlayContacts contacts) {
        Set<Long> held = new HashSet<>();
        for (OverlayContact contact : contacts.contacts()) {
            if (!contact.positioned() || !contact.drawable()) {
                continue;
            }
            long token = contact.token().value();
            held.add(token);
            ArrayDeque<double[]> trail = trails.get(token);
            if (trail == null) {
                if (trails.size() >= MAX_CONTACTS) {
                    continue;
                }
                trail = new ArrayDeque<>();
                trails.put(token, trail);
            }
            double[] newest = trail.peekLast();
            if (newest == null || distance(newest, contact) >= STEP_METRES) {
                trail.addLast(new double[] {contact.positionX(), contact.positionY(), contact.positionZ()});
                if (trail.size() > MAX_POINTS) {
                    trail.removeFirst();
                }
            }
        }
        trails.keySet().retainAll(held);
    }

    /**
     * @param token a contact
     * @return its trail, oldest first; empty when none is kept. The points are the trail's own: do not change them
     */
    public Iterable<double[]> of(long token) {
        ArrayDeque<double[]> trail = trails.get(token);
        return trail == null ? java.util.List.of() : trail;
    }

    /** @return how many contacts have a trail */
    public int size() {
        return trails.size();
    }

    /** Forgets every trail. */
    public void clear() {
        trails.clear();
    }

    private static double distance(double[] point, OverlayContact contact) {
        double dx = point[0] - contact.positionX();
        double dy = point[1] - contact.positionY();
        double dz = point[2] - contact.positionZ();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
