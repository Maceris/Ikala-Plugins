package com.ikalagaming.graphics.vulkan;

import org.joml.Vector3f;

/**
 * A translucent layer to composite.
 *
 * @param color Its color.
 * @param alpha How much it covers.
 * @param depth How far from the camera it is.
 */
record OitLayer(Vector3f color, float alpha, float depth) {

    /**
     * Ordinary back to front alpha blending, the reference.
     *
     * @param background What is behind the layers.
     * @param farToNear The layers, the farthest first.
     * @return The color seen.
     */
    static Vector3f sorted(Vector3f background, OitLayer... farToNear) {
        final Vector3f result = new Vector3f(background);
        for (OitLayer layer : farToNear) {
            result.lerp(layer.color(), layer.alpha());
        }
        return result;
    }
}
