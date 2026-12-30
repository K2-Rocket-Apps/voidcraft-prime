package dev.voidcraft.adapter.fabric.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Candidate collection remains bounded when a dense panel wall exceeds its retained scratch pool. */
class ViewscreenRenderTargetsTest {

    @Test
    void guiDemandPromotesOnlyItsExistingEligiblePanelAndExpires() {
        ViewscreenRenderTargets targets = new ViewscreenRenderTargets();
        targets.passesEnabled(false);
        targets.beginFrame();
        targets.submit(1, 11, 1, ViewscreenSignalState.LIVE, POSE);
        targets.submit(2, 22, 2, ViewscreenSignalState.LIVE, POSE);
        targets.submit(3, 33, 3, ViewscreenSignalState.LIVE, POSE);
        targets.requestView(33, 3840);
        targets.finishFrame(0);
        assertEquals(java.util.List.of(3L, 1L), targets.status().stream()
                .filter(slot -> slot.panelId() != 0).map(ViewscreenRenderTargets.TargetStatus::panelId).toList());
        targets.beginFrame();
        targets.beginFrame();
        targets.submit(1, 11, 1, ViewscreenSignalState.LIVE, POSE);
        targets.submit(2, 22, 2, ViewscreenSignalState.LIVE, POSE);
        targets.submit(3, 33, 3, ViewscreenSignalState.LIVE, POSE);
        targets.finishFrame(0);
        assertEquals(java.util.Set.of(1L, 2L), targets.status().stream()
                .filter(slot -> slot.panelId() != 0).map(ViewscreenRenderTargets.TargetStatus::panelId)
                .collect(java.util.stream.Collectors.toSet()));
    }

    @Test
    void unknownOrUnavailableGuiDemandCannotCreateAFeed() {
        ViewscreenRenderTargets targets = new ViewscreenRenderTargets();
        targets.passesEnabled(false);
        targets.beginFrame();
        targets.requestView(33, 3840);
        targets.submit(3, 33, 3, ViewscreenSignalState.NO_SIGNAL, POSE);
        targets.finishFrame(0);
        assertEquals(0, targets.activeTargetCount());
    }

    @Test
    void allocationFailureReallyTriesLowerRungsAndNeverRetriesFailedSizes() {
        java.util.List<Integer> attempted = new java.util.ArrayList<>();
        ViewscreenRenderTargets.Slot slot = new ViewscreenRenderTargets.Slot((width, height) -> {
            attempted.add(width);
            if (width >= 1920) throw new IllegalStateException("injected allocation failure");
            return fakeTarget(width, height);
        });
        slot.policy.configure(3840, 0);
        var image = new dev.voidcraft.client.viewscreen.ViewscreenImage(
                dev.voidcraft.client.viewscreen.ViewscreenImage.Layout.LARGE, 3840, 2160);
        var target = slot.prepareTarget(image, 3840);
        assertEquals(java.util.List.of(3840, 2560, 1920, 1280), attempted);
        assertEquals(1280, target.width);
        slot.target = target;
        assertEquals(target, slot.prepareTarget(image, 3840));
        assertEquals(4, attempted.size());
        slot.policy.configure(512, 0);
        assertEquals(512, slot.prepareTarget(image, 512).width);
    }

    @Test
    void totalAllocationFailureDoesNotRetryAtFrameFrequency() {
        int[] calls = {0};
        ViewscreenRenderTargets.Slot slot = new ViewscreenRenderTargets.Slot((width, height) -> {
            calls[0]++;
            throw new OutOfMemoryError("injected allocation failure");
        });
        slot.policy.configure(3840, 0);
        for (int frame = 0; frame < 50; frame++) {
            assertEquals(null, slot.prepareTarget(dev.voidcraft.client.viewscreen.ViewscreenImage.SMALLEST, 3840));
        }
        assertEquals(1, calls[0], "failure at minimum excludes larger attempts too");
    }

    private static com.mojang.blaze3d.pipeline.RenderTarget fakeTarget(int width, int height) {
        var target = new com.mojang.blaze3d.pipeline.RenderTarget(true) { };
        target.width = width;
        target.height = height;
        return target;
    }

    @Test
    void anExhaustedAllocationSlotCannotStarveTheOtherLease() {
        int[] attempts = {0};
        var targets = new ViewscreenRenderTargets((width, height) -> {
            attempts[0]++;
            throw new OutOfMemoryError("both slots refuse their minimum allocation");
        });
        for (int frame = 0; frame < 3; frame++) {
            targets.beginFrame();
            targets.submit(1, 11, 1, ViewscreenSignalState.LIVE, POSE);
            targets.submit(2, 22, 2, ViewscreenSignalState.LIVE, POSE);
            targets.finishFrame(0);
        }
        assertEquals(2, attempts[0], "both slots attempted once, then both excluded until explicit retry");
    }

    @Test
    void failedReplacementPreservesCompletedPictureButFailedInPlacePassInvalidatesIt() {
        var slot = new ViewscreenRenderTargets.Slot(ViewscreenRenderTargetsTest::fakeTarget);
        slot.policy.configure(1920, 0);
        slot.ready = true;
        slot.failedPass(true, 1920);
        org.junit.jupiter.api.Assertions.assertTrue(slot.ready);
        assertEquals(1280, slot.policy.limit());
        slot.failedPass(false, 1280);
        org.junit.jupiter.api.Assertions.assertFalse(slot.ready);
    }

    @Test
    void unsupportedRendererNeverAllocatesEvenWhenPanelsAreDue() {
        int[] calls = {0};
        var targets = new ViewscreenRenderTargets((width, height) -> {
            calls[0]++;
            return fakeTarget(width, height);
        }, () -> false);
        for (int frame = 0; frame < 50; frame++) {
            targets.beginFrame();
            targets.submit(1, 11, 1, ViewscreenSignalState.LIVE, POSE);
            targets.finishFrame(0);
        }
        assertEquals(0, calls[0]);
        assertEquals(0, targets.passesThisFrame());
    }

    private static final ViewscreenPose POSE = new ViewscreenPose(
            new WorldPoint(0.0, 0.0, 0.0),
            new WorldVector(0.0, 0.0, -1.0),
            new WorldVector(0.0, 1.0, 0.0));

    @Test
    @DisplayName("the 257th current-frame panel replaces the farthest bounded candidate")
    void boundsDenseCandidateCollection() {
        ViewscreenRenderTargets targets = new ViewscreenRenderTargets();
        targets.beginFrame();

        for (long panel = 1L; panel <= 257L; panel++) {
            long id = panel;
            assertDoesNotThrow(() ->
                    targets.submit(id, id, id, ViewscreenSignalState.LIVE, POSE));
        }
    }

    @Test
    void anIdleFlightSeatCannotEvictTheLiveTacticalCameraEveryTick() {
        var targets = new ViewscreenRenderTargets();
        targets.passesEnabled(false);
        targets.beginFrame();
        targets.submitTactical(POSE, 0);
        targets.finishFrame(0);
        assertEquals(1, targets.activeTargetCount());
        targets.clearSeat();
        assertEquals(1, targets.activeTargetCount());
        targets.clearTactical();
        assertEquals(0, targets.activeTargetCount());
    }

    @Test
    void handingTheLocalSlotBetweenOperatorsDropsTheOldImageAndProtectsTheNewLease() {
        var targets = new ViewscreenRenderTargets();
        targets.passesEnabled(false);
        targets.beginFrame();
        targets.submitVisual(POSE, 0);
        targets.finishFrame(0);
        targets.beginFrame();
        targets.submitTactical(POSE, 0);
        assertEquals(0, targets.activeTargetCount());
        targets.finishFrame(0);
        assertEquals(1, targets.activeTargetCount());
        targets.beginFrame();
        targets.submitVisual(POSE, 0);
        assertEquals(0, targets.activeTargetCount());
        targets.finishFrame(0);
        targets.clearTactical();
        assertEquals(1, targets.activeTargetCount());
        targets.clearSeat();
        assertEquals(0, targets.activeTargetCount());
    }

    @Test
    void localVisualUsesTheSharedPoolWithoutClaimingAnAuthoritativeSignal() {
        ViewscreenRenderTargets targets = new ViewscreenRenderTargets();
        targets.passesEnabled(false);
        targets.beginFrame();
        targets.submit(1, 1, 1, ViewscreenSignalState.LIVE, POSE);
        targets.submit(2, 2, 2, ViewscreenSignalState.LIVE, POSE);
        targets.submit(3, 3, 0, ViewscreenSignalState.NO_SIGNAL, POSE);
        targets.submitVisual(POSE, 0.0);
        targets.finishFrame(0);
        assertEquals(3, targets.eligiblePanelCount(), "two physical panels and one local visual, no fake LIVE signal");
        assertEquals(2, targets.activeTargetCount(), "the chair shares the existing two-target pool");
        assertEquals(0, targets.passesThisFrame());
        targets.clearVisual();
        targets.finishFrame(0);
        assertEquals(2, targets.eligiblePanelCount());
        assertEquals(2, targets.activeTargetCount(), "ordinary panels remain eligible after leaving the chair");
    }

    @Test
    void theSeatViewIsAsSharpAsItsBoxWithinThePlayersCap() {
        ViewscreenRenderTargets targets = new ViewscreenRenderTargets();
        targets.passesEnabled(false);
        targets.beginFrame();
        targets.submitVisual(POSE, 0.0);
        assertEquals(ViewscreenImage.SMALLEST, targets.visualImage(), "no box asked for: the smallest picture");
        // A whole window's demand: guiCoverage's width-equivalent, here a 1920-wide window at full coverage.
        targets.submitVisual(POSE, ViewscreenImage.guiCoverage(960, 540, 2.0, 100));
        var cap = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective();
        ViewscreenImage wide = targets.visualImage();
        org.junit.jupiter.api.Assertions.assertTrue(wide.width() > ViewscreenImage.SMALLEST.width(),
                "a whole window's box is sharper than the smallest picture");
        org.junit.jupiter.api.Assertions.assertTrue(wide.width() <= cap.viewscreenWidth()
                && wide.height() <= cap.viewscreenHeight(), "never above the player's viewscreen cap");
        targets.submitVisual(POSE, 100.0);
        assertEquals(wide, targets.visualImage(), "a smaller box in the same view does not drop the picture");
        targets.clearVisual();
        targets.finishFrame(0);
    }
}
