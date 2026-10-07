package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Renders the USS Cosco headless from the blocks the generator emits — her six orthographic views, an
 * isometric, a centreline cutaway and three deck plans — into {@code build/reports/cosco/}, where a
 * reviewer judges her looks. The test proves each picture shows a ship (her silhouette fills a sensible
 * share of the frame, with open space round it); the judging is done by eye, and a few of these are
 * committed under {@code verification/uss-cosco/silhouettes/}.
 */
class CoscoSilhouetteTest {

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void herViewsRenderToTheBuildReports(HullProfile profile) throws IOException {
        CoscoRaster raster = CoscoRaster.of(profile);
        CoscoRender render = new CoscoRender(raster);
        CoscoLayout layout = raster.hull.layout();
        Map<String, BufferedImage> views = new LinkedHashMap<>();
        views.put("side-starboard", render.view('x', false, 2));
        views.put("side-port", render.view('x', true, 2));
        views.put("top", render.view('y', true, 2));
        views.put("bottom", render.view('y', false, 2));
        views.put("front", render.view('z', true, 2));
        views.put("stern", render.view('z', false, 2));
        views.put("isometric", render.isometric(1));
        views.put("cutaway", render.cutaway(0, 2));
        for (int deck : new int[] {1, 5, Math.min(20, layout.decks().size() - 2)}) {
            views.put("plan-deck-" + deck, render.plan(layout.floorOfDeck(deck) + 1, 2));
        }
        Path out = profile == HullProfile.COSCO ? reports() : reports().resolve(profile.id());
        Files.createDirectories(out);
        for (Map.Entry<String, BufferedImage> view : views.entrySet()) {
            CoscoRender.write(view.getValue(), out.resolve(view.getKey() + ".png"));
            if (!view.getKey().startsWith("plan") && !view.getKey().equals("cutaway")) {
                double share = inkedShare(view.getValue());
                assertTrue(share > 0.08 && share < 0.9, view.getKey() + " shows a ship with space round her: "
                        + share);
            }
        }
        assertTrue(Files.size(out.resolve("top.png")) > 1_000, "the top view was written");
    }

    /** The build's own report directory: {@code build/reports/cosco} under the repository root. */
    private static Path reports() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path at = dir; at != null; at = at.getParent()) {
            if (Files.exists(at.resolve("settings.gradle"))) {
                return at.resolve("build").resolve("reports").resolve("cosco");
            }
        }
        return dir.resolve("build").resolve("reports").resolve("cosco");
    }

    private static double inkedShare(BufferedImage image) {
        int background = image.getRGB(0, 0);
        long inked = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) != background) {
                    inked++;
                }
            }
        }
        return inked / (double) (image.getWidth() * (long) image.getHeight());
    }
}
