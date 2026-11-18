package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0083: a panel's picture is about 64 pixels a tile, 16:9, from Issue #215's 512×288 up to a
 * 1280×720 cap, and its overlay is drawn at a whole number of pixels per overlay pixel in a layout sized
 * for the panel, so the text on a huge screen is large rather than a sixtieth of its height.
 */
class ViewscreenImageTest {

    @Test
    @DisplayName("the resolution scales with the panel up to the cap; the sizes are pinned")
    void resolutionScalesWithThePanel() {
        assertSize(512, 288, 1, 1);
        assertSize(512, 288, 7, 3);
        assertSize(512, 288, 8, 4);
        assertSize(768, 432, 8, 5);
        assertSize(768, 432, 9, 4);
        assertSize(1024, 576, 16, 9);
        assertSize(1280, 720, 20, 11);
        assertSize(1280, 720, 24, 13);
        assertSize(1280, 720, 30, 17);
        assertSize(1152, 648, 48, 27);
        assertSize(1280, 720, 48, 9);
        assertEquals(ViewscreenImage.SMALLEST, ViewscreenImage.forPanel(7, 3), "Issue #215's look, unchanged");
    }

    @Test
    @DisplayName("every legal panel's picture is 16:9, within the cap, at least 512×288, and grows with the panel")
    void everyPanelIsWithinBounds() {
        for (int width = 1; width <= ViewscreenPanel.MAX_WIDTH; width++) {
            for (int height = 1; height <= ViewscreenPanel.MAX_HEIGHT; height++) {
                ViewscreenImage image = ViewscreenImage.forPanel(width, height);
                String what = width + "×" + height + " → " + image.width() + "×" + image.height();
                assertEquals(image.width() * 9, image.height() * 16, "16:9: " + what);
                assertTrue(image.width() <= ViewscreenImage.MAX_WIDTH && image.height() <= ViewscreenImage.MAX_HEIGHT,
                        "within 1280×720: " + what);
                assertTrue(image.width() >= 512 && image.height() >= 288, "at least 512×288: " + what);
                assertTrue(image.scale() >= ViewscreenImage.MIN_SCALE, "whole scale of at least 2: " + what);
                boolean capped = image.scale() == image.layout().maxScale();
                assertTrue(capped || image.width() >= 64 * width && image.height() >= 64 * height,
                        "at least 64 px a tile each way unless capped: " + what);
                if (width > 1) {
                    ViewscreenImage narrower = ViewscreenImage.forPanel(width - 1, height);
                    assertTrue(narrower.width() <= image.width(), "never smaller when wider: " + what);
                }
            }
        }
    }

    @Test
    void targetSizeGrowsAsNeededAndShrinksWhenTheQualityCapFalls() {
        assertEquals(new ViewscreenTargetSize(1280, 720),
                ViewscreenTargetSize.choose(0, 0, 1280, 720, 3840, 2160));
        assertEquals(new ViewscreenTargetSize(1280, 720),
                ViewscreenTargetSize.choose(1280, 720, 512, 288, 3840, 2160));
        assertEquals(new ViewscreenTargetSize(512, 288),
                ViewscreenTargetSize.choose(1280, 720, 512, 288, 512, 288));
    }

    @Test
    void configuredCapsBoundEveryPanelAndPermitLargerPictures() {
        int[][] caps = {{512, 288}, {768, 432}, {1280, 720}, {1920, 1080}, {2560, 1440}, {3840, 2160}};
        for (int[] cap : caps) {
            for (int width = 1; width <= ViewscreenPanel.MAX_WIDTH; width++) {
                for (int height = 1; height <= ViewscreenPanel.MAX_HEIGHT; height++) {
                    ViewscreenImage image = ViewscreenImage.forPanel(width, height, cap[0], cap[1], 80);
                    assertTrue(image.width() <= cap[0] && image.height() <= cap[1]);
                    assertEquals(image.width() * 9, image.height() * 16);
                }
            }
        }
        ViewscreenImage cinematic = ViewscreenImage.forPanel(48, 27, 3840, 2160, 80);
        assertTrue(cinematic.width() > 1280);
        assertEquals(3840, cinematic.width());
    }

    @Test
    @DisplayName("the overlay's layout grows with the panel's height, so a header line stays a readable size")
    void theOverlayScalesWithThePanel() {
        assertEquals(ViewscreenImage.Layout.SMALL, ViewscreenImage.forPanel(8, 5).layout());
        assertEquals(ViewscreenImage.Layout.SMALL, ViewscreenImage.forPanel(16, 9).layout());
        assertEquals(ViewscreenImage.Layout.MEDIUM, ViewscreenImage.forPanel(18, 10).layout());
        assertEquals(ViewscreenImage.Layout.MEDIUM, ViewscreenImage.forPanel(32, 18).layout());
        assertEquals(ViewscreenImage.Layout.LARGE, ViewscreenImage.forPanel(34, 19).layout());
        assertEquals(ViewscreenImage.Layout.LARGE, ViewscreenImage.forPanel(48, 27).layout());
        // A nine-pixel line of text, as metres of panel and as a share of the picture.
        double previous = 0.0;
        for (int height = 1; height <= ViewscreenPanel.MAX_HEIGHT; height++) {
            ViewscreenImage image = ViewscreenImage.forPanel(Math.min(ViewscreenPanel.MAX_WIDTH, height * 16 / 9 + 1),
                    height);
            double share = 9.0 / image.overlayHeight();
            double metres = share * height;
            assertTrue(share >= 1.0 / 24.0 && share <= 1.0 / 16.0, "a line is 1/24 to 1/16 of the picture: " + height);
            assertTrue(metres >= previous * 0.85, "a taller panel's text is not much smaller: " + height);
            previous = metres;
        }
        assertEquals(0.1875, 9.0 / ViewscreenImage.forPanel(7, 3).overlayHeight() * 3, 1e-9, "0.19 m, as before");
        assertEquals(1.125, 9.0 / ViewscreenImage.forPanel(48, 27).overlayHeight() * 27, 1e-9, "1.1 m on a wall");
        assertEquals(1.0 / 40.0, 9.0 / (ViewscreenImage.MAX_HEIGHT / 2.0), 1e-9,
                "what a fixed 2× overlay on a 1280×720 picture would have been: a fortieth, the tiny text");
    }

    @Test
    @DisplayName("a panel far off or small in the window renders fewer pixels, never more than its own picture")
    void coverageLowersTheResolution() {
        ViewscreenImage wall = ViewscreenImage.forPanel(48, 27);
        double near = ViewscreenImage.coverage(48, 27, 4.0, 1920, 1080, 70.0);
        assertEquals(wall, wall.atCoverage(near), "filling the window: the wall's whole 1152×648");
        double across = ViewscreenImage.coverage(48, 27, 40.0, 854, 480, 70.0);
        ViewscreenImage seen = wall.atCoverage(across);
        assertTrue(seen.width() < wall.width(), "40 m off in a small window: " + seen.width());
        assertEquals(wall.layout(), seen.layout(), "the layout never changes with distance");
        ViewscreenImage far = wall.atCoverage(ViewscreenImage.coverage(48, 27, 400.0, 854, 480, 70.0));
        assertEquals((double) ViewscreenImage.MIN_SCALE, far.scale(), "never below a whole 2×");
        ViewscreenImage small = ViewscreenImage.forPanel(7, 3);
        assertEquals(small, small.atCoverage(near), "never above the panel's own picture");
        assertEquals(wall, wall.atCoverage(Double.POSITIVE_INFINITY));
        double closer = Double.MAX_VALUE;
        for (double distance = 1.0; distance <= 48.0; distance += 1.0) {
            double pixels = ViewscreenImage.coverage(24, 6, distance, 1920, 1080, 70.0);
            assertTrue(pixels <= closer, "coverage falls with distance");
            closer = pixels;
        }
    }

    @Test
    @DisplayName("the worst case is two 1280×720 targets: about 14.7 MB of colour and depth")
    void worstCaseMemory() {
        long largest = 0L;
        for (int width = 1; width <= ViewscreenPanel.MAX_WIDTH; width++) {
            for (int height = 1; height <= ViewscreenPanel.MAX_HEIGHT; height++) {
                ViewscreenImage image = ViewscreenImage.forPanel(width, height);
                largest = Math.max(largest, (long) image.width() * image.height());
            }
        }
        assertEquals(1280L * 720L, largest, "no legal panel needs more than 1280×720");
        long bytes = ViewscreenRenderPlan.MAX_TARGETS * largest * (4 + 4);
        assertEquals(14_745_600L, bytes);
        assertThrows(IllegalArgumentException.class, () -> new ViewscreenImage(ViewscreenImage.Layout.LARGE, 11));
        assertThrows(IllegalArgumentException.class, () -> new ViewscreenImage(ViewscreenImage.Layout.SMALL, 1));
    }

    @Test
    void coverageCanReachEveryExactCapRegardlessOfPanelDensityOrOverlayLayout() {
        int[][] panels = {{9, 4}, {16, 8}, {12, 4}, {32, 18}, {48, 27}};
        int[][] caps = {{512, 288}, {768, 432}, {1280, 720}, {1920, 1080}, {2560, 1440}, {3840, 2160}};
        for (int[] panel : panels) {
            for (int[] cap : caps) {
                ViewscreenImage image = ViewscreenImage.forCoverage(panel[0], panel[1], cap[0], cap[1], 5000);
                assertEquals(cap[0], image.width());
                assertEquals(cap[1], image.height());
                assertEquals(ViewscreenImage.Layout.forPanelHeight(panel[1]), image.layout());
                assertEquals(16.0 / 9.0, (double) image.overlayWidth() / image.overlayHeight(), 1e-9);
            }
        }
    }

    @Test
    void coverageUsesBoundedRungsAndCustomCapWithoutAllocatingForIntrinsicPanelSize() {
        assertEquals(512, ViewscreenImage.forCoverage(48, 27, 3840, 2160, 200).width());
        assertEquals(1280, ViewscreenImage.forCoverage(9, 4, 3840, 2160, 1000).width());
        assertEquals(1920, ViewscreenImage.forCoverage(9, 4, 3840, 2160, 1900).width());
        assertEquals(2048, ViewscreenImage.forCoverage(9, 4, 2048, 1152, 2100).width());
        assertEquals(512, ViewscreenImage.forCoverage(9, 4, 3840, 2160, Double.NaN).width());
    }

    @Test
    void guiCoverageUsesFramebufferPixelsAndHonorsCoverageSettingExactlyOnce() {
        assertEquals(900.0, ViewscreenImage.guiCoverage(900, 450, 2.0, 50));
        assertEquals(1350.0, ViewscreenImage.guiCoverage(450, 225, 4.0, 75));
        assertEquals(1800.0, ViewscreenImage.guiCoverage(900, 450, 2.0, 100));
        assertEquals(1280, ViewscreenImage.forCoverage(9, 4, 1920, 1080,
                ViewscreenImage.guiCoverage(900, 450, 2.0, 50)).width());
        assertEquals(1920, ViewscreenImage.forCoverage(9, 4, 1920, 1080,
                ViewscreenImage.guiCoverage(900, 450, 2.0, 100)).width());
    }

    private static void assertSize(int width, int height, int panelWidth, int panelHeight) {
        ViewscreenImage image = ViewscreenImage.forPanel(panelWidth, panelHeight);
        assertEquals(width + "×" + height, image.width() + "×" + image.height(),
                "a " + panelWidth + "×" + panelHeight + " panel");
    }
}
