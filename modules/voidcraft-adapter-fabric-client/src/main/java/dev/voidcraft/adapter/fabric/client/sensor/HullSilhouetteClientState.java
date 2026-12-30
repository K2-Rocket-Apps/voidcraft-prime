package dev.voidcraft.adapter.fabric.client.sensor;

import dev.voidcraft.client.hud.SilhouetteOutline;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.KnowledgeField;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * The contact shells this player was sent (ADR-0134), by their own contact token, each with its outline built once.
 *
 * <p>Kept by token and not pruned by the report: a shell can arrive a tick or two before the report that next names
 * its contact, and a token is never reused for another contact (ADR-0031 D9), so a shell for a contact that has gone is
 * only a little memory. The most recent {@link #CAPACITY} are kept.
 */
public final class HullSilhouetteClientState {

    /** The most shells held. */
    public static final int CAPACITY = 16;

    /** One shell and its outline. */
    public record Shell(HullSilhouetteProjection silhouette, SilhouetteOutline outline) {
    }

    private static final Map<Long, Shell> SHELLS = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Shell> eldest) {
            return size() > CAPACITY;
        }
    };

    private HullSilhouetteClientState() {
    }

    /** @param silhouette a shell the server sent */
    public static void accept(HullSilhouetteProjection silhouette) {
        SHELLS.put(silhouette.contact().value(), new Shell(silhouette, SilhouetteOutline.of(silhouette)));
    }

    /**
     * @param contact one of this player's contact tokens
     * @return its shell, if one was sent
     */
    public static Optional<Shell> of(ContactToken contact) {
        return Optional.ofNullable(SHELLS.get(contact.value()));
    }

    /**
     * The shell to draw for a contact: only while this player's current report still carries the contact with
     * {@link KnowledgeField#HULL_SILHOUETTE}. A contact that has decayed to a bare detection keeps its shell in this
     * store, but is drawn as the class glyph again, as the report now entitles (ADR-0031 D4).
     *
     * @param contact one of this player's contact tokens
     * @return its shell, if one was sent and the report still discloses it
     */
    public static Optional<Shell> shown(ContactToken contact) {
        return shown(contact, ScienceClientState.current());
    }

    /**
     * The shell to draw for a contact, judged against the report the caller is drawing from.
     *
     * @param contact one of this player's contact tokens
     * @param current the report the caller draws from: this player's own, as {@link #shown(ContactToken)} reads
     * @return its shell, if one was sent and that report still discloses it
     */
    public static Optional<Shell> shown(ContactToken contact,
            Optional<dev.voidcraft.contract.sensor.ScienceProjection> current) {
        boolean entitled = current.map(report -> report.knowledge().contacts().stream()
                .filter(projection -> projection.token().equals(contact))
                .anyMatch(projection -> projection.fields().stream()
                        .anyMatch(field -> field.field() == KnowledgeField.HULL_SILHOUETTE)))
                .orElse(false);
        if (!entitled) {
            return Optional.empty();
        }
        return of(contact).filter(shell -> shell.silhouette().resolution() <= 32 || current
                .filter(report -> report.knowledge().contacts().stream().anyMatch(c -> c.token().equals(contact)
                        && c.tier() == dev.voidcraft.model.sensor.ScanTier.DEEP))
                .flatMap(report -> report.solution()).filter(s -> s.contact().equals(contact)
                        && s.tier() == dev.voidcraft.model.sensor.ScanTier.DEEP).isPresent());
    }

    /** Forgets every shell: a new connection starts with none. */
    public static void reset() {
        SHELLS.clear();
    }
}
