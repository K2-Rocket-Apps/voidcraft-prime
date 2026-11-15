package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SystemDescriptor;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Everything a content pack or operator file declares, parsed but not yet admitted (ADR-0109 D3).
 *
 * <p>This is what a parser produces and what {@code ContentCatalog} admits element by element. The
 * lists are copied, so nothing a caller does afterwards can change what was admitted.
 *
 * @param systems celestial systems to register
 * @param bodies celestial bodies to register: stars, planets and moons, never content objects
 * @param appearances the look of a celestial body that is not the default for its kind
 * @param types content types
 * @param regions disc regions
 * @param distributions where each type is placed
 * @param curated hand-placed objects
 * @param tuning the operator's density multiplier and disabled types
 * @param limits the operator's caps
 * @param vessels vessels to declare: keys a ship can be bound to (ADR-0109 D11)
 * @param templates the templates the vessels that spawn are built from, read once per declaration that names one
 * @param looks how a celestial body is drawn and turned, when content says (ADR-0126 D1)
 *     (ADR-0111 D2)
 */
public record ContentContents(
        List<SystemDescriptor> systems,
        List<CelestialBody> bodies,
        Map<CelestialKey, SkyAppearance> appearances,
        List<ContentType> types,
        List<DiscRegion> regions,
        List<Distribution> distributions,
        List<CuratedObject> curated,
        ContentTuning tuning,
        ContentLimits limits,
        List<VesselDeclaration> vessels,
        List<VesselTemplate> templates,
        Map<CelestialKey, BodyLook> looks) {

    public ContentContents(
            List<SystemDescriptor> systems,
            List<CelestialBody> bodies,
            Map<CelestialKey, SkyAppearance> appearances,
            List<ContentType> types,
            List<DiscRegion> regions,
            List<Distribution> distributions,
            List<CuratedObject> curated,
            ContentTuning tuning,
            ContentLimits limits,
            List<VesselDeclaration> vessels,
            List<VesselTemplate> templates) {
        this(systems, bodies, appearances, types, regions, distributions, curated, tuning, limits, vessels,
                templates, Map.of());
    }

    /**
     * Content with no vessel template, which is what every pack had before Issue #414.
     *
     * @param systems celestial systems to register
     * @param bodies celestial bodies to register
     * @param appearances the look of a celestial body that is not the default for its kind
     * @param types content types
     * @param regions disc regions
     * @param distributions where each type is placed
     * @param curated hand-placed objects
     * @param tuning the operator's density multiplier and disabled types
     * @param limits the operator's caps
     * @param vessels vessels to declare
     */
    public ContentContents(
            List<SystemDescriptor> systems,
            List<CelestialBody> bodies,
            Map<CelestialKey, SkyAppearance> appearances,
            List<ContentType> types,
            List<DiscRegion> regions,
            List<Distribution> distributions,
            List<CuratedObject> curated,
            ContentTuning tuning,
            ContentLimits limits,
            List<VesselDeclaration> vessels) {
        this(systems, bodies, appearances, types, regions, distributions, curated, tuning, limits, vessels,
                List.of());
    }

    /**
     * Content with no vessel, which is what every pack had before slice 3.
     *
     * @param systems celestial systems to register
     * @param bodies celestial bodies to register
     * @param appearances the look of a celestial body that is not the default for its kind
     * @param types content types
     * @param regions disc regions
     * @param distributions where each type is placed
     * @param curated hand-placed objects
     * @param tuning the operator's density multiplier and disabled types
     * @param limits the operator's caps
     */
    public ContentContents(
            List<SystemDescriptor> systems,
            List<CelestialBody> bodies,
            Map<CelestialKey, SkyAppearance> appearances,
            List<ContentType> types,
            List<DiscRegion> regions,
            List<Distribution> distributions,
            List<CuratedObject> curated,
            ContentTuning tuning,
            ContentLimits limits) {
        this(systems, bodies, appearances, types, regions, distributions, curated, tuning, limits, List.of(),
                List.of());
    }

    public ContentContents {
        systems = List.copyOf(Objects.requireNonNull(systems, "systems"));
        bodies = List.copyOf(Objects.requireNonNull(bodies, "bodies"));
        appearances = Map.copyOf(Objects.requireNonNull(appearances, "appearances"));
        types = List.copyOf(Objects.requireNonNull(types, "types"));
        regions = List.copyOf(Objects.requireNonNull(regions, "regions"));
        distributions = List.copyOf(Objects.requireNonNull(distributions, "distributions"));
        curated = List.copyOf(Objects.requireNonNull(curated, "curated"));
        Objects.requireNonNull(tuning, "tuning");
        Objects.requireNonNull(limits, "limits");
        vessels = List.copyOf(Objects.requireNonNull(vessels, "vessels"));
        templates = List.copyOf(Objects.requireNonNull(templates, "templates"));
        looks = Map.copyOf(Objects.requireNonNull(looks, "looks"));
    }

    /** @return no content, the authored density and the standard limits */
    public static ContentContents empty() {
        return new ContentContents(List.of(), List.of(), Map.of(), List.of(), List.of(), List.of(), List.of(),
                ContentTuning.none(), ContentLimits.standard());
    }
}
