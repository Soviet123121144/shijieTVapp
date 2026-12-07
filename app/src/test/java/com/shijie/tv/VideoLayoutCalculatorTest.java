package com.shijie.tv;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

public class VideoLayoutCalculatorTest {
    @Test
    public void portraitVideoFitsInsideLandscapeScreen() {
        float aspectRatio = VideoLayoutCalculator.displayAspectRatio(1080, 1920, 1f);

        assertEquals(9f / 16f, aspectRatio, 0.0001f);
        assertArrayEquals(new int[]{608, 1080}, VideoLayoutCalculator.fit(1920, 1080, aspectRatio));
    }

    @Test
    public void pixelRatioIsIncludedInTheDisplaySize() {
        float aspectRatio = VideoLayoutCalculator.displayAspectRatio(720, 576, 1.5f);

        assertEquals(1.875f, aspectRatio, 0.0001f);
        assertArrayEquals(new int[]{1920, 1024}, VideoLayoutCalculator.fit(1920, 1080, aspectRatio));
    }

    @Test
    public void landscapeVideoUsesAvailableWidthWithoutStretching() {
        float aspectRatio = VideoLayoutCalculator.displayAspectRatio(1920, 1080, 1f);

        assertArrayEquals(new int[]{1920, 1080}, VideoLayoutCalculator.fit(1920, 1080, aspectRatio));
    }

    @Test
    public void unknownVideoSizeUsesFullContainerUntilMetadataArrives() {
        assertArrayEquals(new int[]{1280, 720}, VideoLayoutCalculator.fit(1280, 720, 0f));
    }
}
