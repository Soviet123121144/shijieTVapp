package com.shijie.tv;

final class VideoLayoutCalculator {
    private VideoLayoutCalculator() {}

    static float displayAspectRatio(int width, int height, float pixelRatio) {
        if (width <= 0 || height <= 0 || pixelRatio <= 0f) return 0f;
        return (width * pixelRatio) / height;
    }

    static int[] fit(int containerWidth, int containerHeight, float aspectRatio) {
        if (containerWidth <= 0 || containerHeight <= 0) return new int[]{0, 0};
        if (aspectRatio <= 0f || Float.isInfinite(aspectRatio) || Float.isNaN(aspectRatio)) {
            return new int[]{containerWidth, containerHeight};
        }

        float containerAspectRatio = (float) containerWidth / containerHeight;
        int width;
        int height;
        if (containerAspectRatio > aspectRatio) {
            height = containerHeight;
            width = Math.round(height * aspectRatio);
        } else {
            width = containerWidth;
            height = Math.round(width / aspectRatio);
        }
        return new int[]{Math.max(1, width), Math.max(1, height)};
    }
}
