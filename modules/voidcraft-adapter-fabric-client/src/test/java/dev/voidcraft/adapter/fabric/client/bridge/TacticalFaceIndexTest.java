package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

class TacticalFaceIndexTest {
    @Test
    void colourAllFacesOfOnlyTheDisclosedBlockEvenIfNotContiguous() {
        var index = new TacticalFaceIndex(4, 1, new double[] {1, .5, 1});
        index.add(0, .5, 0, .5);
        index.add(1, -.5, 0, .5);
        index.add(2, .5, 0, .5);
        index.add(3, .5, 0, -.5);
        index.finish();
        int[] colours = new int[4];
        index.paint(colours, .5, 0, .5, 7);
        assertArrayEquals(new int[] {7, 0, 7, 0}, colours);
        index.paint(colours, 0, 0, .5, 3);
        assertArrayEquals(new int[] {3, 3, 3, 0}, colours);
        index.paint(colours, .5, 0, .5, 0);
        assertArrayEquals(new int[] {0, 3, 0, 0}, colours);
    }

    @Test
    void extremeCellsRemainDistinctAndAnUndisclosedCentreHasNoFaces() {
        var index = new TacticalFaceIndex(2, .0125, new double[] {1, 1, 1});
        index.add(0, -.99375, -.99375, -.99375);
        index.add(1, .99375, .99375, .99375);
        index.finish();
        int[] colours = new int[2];
        index.paint(colours, .99375, .99375, .99375, 6);
        index.paint(colours, 0, 0, 0, 9);
        assertArrayEquals(new int[] {0, 6}, colours);
    }
}
