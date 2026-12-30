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

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

/** Last-resort correction for native rows that ignore end padding. UI thread only. */
final class NativeRowGuard implements ViewTreeObserver.OnPreDrawListener {
    private static final Map<ViewGroup, NativeRowGuard> ROWS = new WeakHashMap<>();
    private final Map<View, Float> hidden = new WeakHashMap<>();
    private final WeakReference<ViewGroup> target;
    private final WeakReference<ViewTreeObserver> observer;
    private int start, paddingEnd;
    private float originalX, appliedX;

    private NativeRowGuard(ViewGroup row) {
        originalX = appliedX = row.getTranslationX();
        target = new WeakReference<>(row);
        final ViewTreeObserver tree = row.getViewTreeObserver();
        observer = new WeakReference<>(tree);
        tree.addOnPreDrawListener(this);
    }

    // MIUI animates its child translations after onLayout. Re-check only while
    // correcting an actual conflict. No redraw is requested by the listener.
    @Override public boolean onPreDraw() {
        final ViewGroup row = target.get();
        if (row == null || ROWS.get(row) != this) {
            stop();
        } else if (!row.isAttachedToWindow()) {
            release(row);
        } else {
            fit(row, start, paddingEnd);
        }
        return true;
    }

    private void stop() {
        final ViewTreeObserver tree = observer.get();
        if (tree != null && tree.isAlive()) tree.removeOnPreDrawListener(this);
    }

    static void fit(ViewGroup row, int start, int paddingEnd) {
        final int width = row.getWidth();
        final int count = row.getChildCount();
        if (width <= 0 || count == 0 || paddingEnd <= 0) {
            release(row);
            return;
        }
        final boolean rtl = row.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        NativeRowGuard guard = ROWS.get(row);
        // Always measure in row coordinates. Our own shift never participates
        // in the next measurement, and a firmware translation stays intact.
        float end = 0;
        float first = width;
        for (int i = 0; i < count; i++) {
            final View child = row.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child.getWidth() <= 0) continue;
            if (child.getAlpha() == 0f && (guard == null || !guard.hidden.containsKey(child))) continue;
            final float x = child.getLeft() + child.getTranslationX();
            end = Math.max(end, rtl ? width - x : x + child.getWidth());
            first = Math.min(first, rtl ? width - x - child.getWidth() : x);
        }
        if (guard != null && row.getTranslationX() != guard.appliedX) {
            guard.originalX = row.getTranslationX();
        }
        final float base = guard == null ? row.getTranslationX() : guard.originalX;
        final float offset = rtl ? -base : base;
        final float overflow = Math.max(0f, end + offset - (width - paddingEnd));
        if (end <= 0f || (overflow == 0f && first + offset >= start)) {
            release(row);
            return;
        }
        if (guard == null) {
            guard = new NativeRowGuard(row);
            ROWS.put(row, guard);
        }
        guard.start = start;
        guard.paddingEnd = paddingEnd;
        guard.appliedX = base + (rtl ? overflow : -overflow);
        if (row.getTranslationX() != guard.appliedX) row.setTranslationX(guard.appliedX);
        for (int i = 0; i < count; i++) {
            final View child = row.getChildAt(i);
            final float x = child.getLeft() + child.getTranslationX() + guard.appliedX;
            final float near = rtl ? width - x - child.getWidth() : x;
            // GONE would cause the next icon to take the same space on relayout.
            if (child.getVisibility() == View.VISIBLE && child.getWidth() > 0 && near < start) {
                if (child.getAlpha() > 0f) {
                    guard.hidden.put(child, child.getAlpha());
                    child.setAlpha(0f);
                }
            } else {
                final Float alpha = guard.hidden.remove(child);
                if (alpha != null && child.getAlpha() == 0f) child.setAlpha(alpha);
            }
        }
    }

    static void release(ViewGroup row) {
        final NativeRowGuard guard = ROWS.remove(row);
        if (guard == null) return;
        guard.stop();
        if (row.getTranslationX() == guard.appliedX) row.setTranslationX(guard.originalX);
        for (Map.Entry<View, Float> e : guard.hidden.entrySet()) {
            final View child = e.getKey();
            if (child != null && child.getAlpha() == 0f) child.setAlpha(e.getValue());
        }
    }
}
