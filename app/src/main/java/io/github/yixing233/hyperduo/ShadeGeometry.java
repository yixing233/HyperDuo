/*
 * Copyright (C) 2026 yixing233 and HyperDuo contributors
 *
 * This file is part of HyperDuo, released under the GNU General Public
 * License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.yixing233.hyperduo;

/** Gesture time and geometry shared by the replica and the actual header. */
final class ShadeGeometry {
    private ShadeGeometry() {}

    static float advance(float position, float target, long elapsedMs, long runningMs) {
        // Ignore time spent holding a stationary finger. Bound each jump even
        // on a cold first draw, but don't leave a stalled fling half painted.
        if (runningMs >= 450L) return target;
        long dt = Math.min(40L, elapsedMs);
        float limit = Math.max(0L, dt) / (target > position ? 215f : 150f);
        float delta = target - position;
        return Math.abs(delta) <= limit ? target : position + Math.copySign(limit, delta);
    }

    static boolean atNative(float position, float target) {
        // The first closing callback often arrives in the same millisecond as bind().
        return position == 1f && target == 1f;
    }

    static float mix(float from, float to, float t) {
        return from + (to - from) * t;
    }

    static float outlineProgress(float position) {
        return ramp(position, .035f, .56f);
    }

    // The source bitmap and the native icon share their right edge. Only
    // displace the adjacent strip by the part of the outline outside the icon.
    static float stripOffset(float iconWidth, float bitmapWidth, float inkWidth, float dx, boolean rtl) {
        if (rtl) return Math.max(0f, dx + (inkWidth - bitmapWidth) * .5f);
        return Math.min(0f, dx + iconWidth - (bitmapWidth + inkWidth) * .5f);
    }

    static float ramp(float x, float begin, float end) {
        float t = Math.max(0f, Math.min(1f, (x - begin) / (end - begin)));
        return t * t * (3f - 2f * t);
    }
}
