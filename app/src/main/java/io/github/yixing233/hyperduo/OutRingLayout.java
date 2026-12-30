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

/** One logical strip for signal, performance and type, ordered from the battery. */
final class OutRingLayout {
    private OutRingLayout() { }

    static final class Plan {
        /** Uniform fit for the surviving views, including the row height constraint. */
        final float scale;
        /** Start-side coordinate of each surviving view, in row pixels from the logical start. */
        final float[] near;
        /** Per-slot width to lay out, or 0 for a slot that was dropped this frame. */
        final int[] widths;
        /** Total width the surviving views want, before {@link #scale}. */
        final int total;
        /** Pixels to reserve at the row's start for the surviving views. */
        final int reserve;
        /** Which slots were dropped, so callers can tell "nothing there" from "no room". */
        final boolean[] dropped;

        Plan(float scale, float[] near, int[] widths, int total, boolean[] dropped, float inset) {
            this.scale = scale;
            this.near = near;
            this.widths = widths;
            this.total = total;
            this.dropped = dropped;
            this.reserve = Math.max(0, (int) Math.ceil(total * scale + inset));
        }
    }

    /**
     * Coordinates increase from the row's logical start, before RTL mirroring.
     *
     * <p>The island value is a start-side exclusion boundary, never a translation.
     *
     * <p>Fit the row height first. Only horizontal pressure can cost the lowest
     * priority slot. Recalculate the remaining strip before reserving its width.
     *
     * <p><b>Array order is POSITION, and the sacrifice order is passed separately.</b> Those
     * were one thing while the strip had a fixed arrangement: index 0 was both nearest the
     * battery and the most important. The arrangement is now a setting, so the two questions
     * have to be asked separately - putting a reading first says where the user wants to read
     * it, not that it should outlive the others in a narrow row. {@code dropOrder} is the
     * priority answer: the indices to give up, least important first. The four-argument-list
     * overload passes null and keeps the old behaviour exactly.
     *
     * <p>After one drop, scale the remaining items together. A single item always fits
     * by scaling as long as the row has space.
     */
    static Plan solve(int rowWidth, int paddingStart, int paddingEnd,
                      int islandBoundary, int availableHeight,
                      int[] widths, int[] heights, int[] gaps, int outwardGap) {
        return solve(rowWidth, paddingStart, paddingEnd, islandBoundary, availableHeight,
                widths, heights, gaps, outwardGap, null);
    }

    /**
     * The same, with the sacrifice order named explicitly.
     *
     * @param dropOrder indices to drop, least important first; null means "from the last
     *   index backwards", which is what every caller got before the arrangement was
     *   settable. An index it does not name is only chosen once everything it names is gone,
     *   so a partial list still terminates.
     */
    static Plan solve(int rowWidth, int paddingStart, int paddingEnd,
                      int islandBoundary, int availableHeight,
                      int[] widths, int[] heights, int[] gaps, int outwardGap,
                      int[] dropOrder) {
        return solve(rowWidth, paddingStart, paddingEnd, islandBoundary, availableHeight,
                widths, heights, gaps, outwardGap, dropOrder, widths.length - 1);
    }

    /** The outer margin travels with its slot, even between two other views (#59). */
    static Plan solve(int rowWidth, int paddingStart, int paddingEnd,
                      int islandBoundary, int availableHeight,
                      int[] widths, int[] heights, int[] gaps, int outwardGap,
                      int[] dropOrder, int outwardSlot) {
        return solve(rowWidth, paddingStart, paddingEnd, islandBoundary, availableHeight,
                widths, heights, gaps, outwardGap, dropOrder, outwardSlot, 0f);
    }

    /** The anchor's physical displacement is independent of the strip's fit. */
    static Plan solve(int rowWidth, int paddingStart, int paddingEnd,
                      int islandBoundary, int availableHeight,
                      int[] widths, int[] heights, int[] gaps, int outwardGap,
                      int[] dropOrder, int outwardSlot, float inset) {
        if (widths.length != heights.length || widths.length != gaps.length) {
            throw new IllegalArgumentException("strip metrics have different lengths");
        }
        final float end = Math.max(0, rowWidth - Math.max(0, paddingEnd) - inset);
        final float floor = Math.max(Math.max(0, paddingStart), islandBoundary);
        final float room = Math.max(0, end - floor);
        final float height = Math.max(0, availableHeight);

        final boolean[] dropped = new boolean[widths.length];
        // Only slots that have something to draw can be dropped; an empty slot is not a
        // victim, it simply contributes nothing.
        int count = 0;
        for (int i = 0; i < widths.length; i++) {
            dropped[i] = widths[i] <= 0;
            if (!dropped[i]) count++;
        }

        int total;
        float scale;
        for (int pass = 0; ; pass++) {
            total = 0;
            int tallest = 0;
            for (int i = 0; i < widths.length; i++) {
                if (!dropped[i]) {
                    total += widths[i] + Math.max(0, gaps[i]);
                    if (i == outwardSlot) total += Math.max(0, outwardGap);
                    tallest = Math.max(tallest, heights[i]);
                }
            }
            // #65: Android's measured line height can exceed the status bar at
            // 14dp. Dropping the label would leave no 5G reading at all.
            scale = tallest > 0 ? Math.min(1f, height / tallest) : 1f;
            if (pass > 0 || count <= 1 || total * scale <= room || !dropLowest(dropped, dropOrder)) {
                break;
            }
        }

        if (total > 0) {
            scale = Math.min(scale, room / total);
        }

        final int[] layoutWidths = new int[widths.length];
        final float[] near = new float[widths.length];
        float cursor = end;
        for (int i = 0; i < widths.length; i++) {
            layoutWidths[i] = dropped[i] ? 0 : widths[i];
        }
        for (int i = 0; i < layoutWidths.length; i++) {
            if (layoutWidths[i] > 0) {
                cursor -= Math.max(0, gaps[i]) * scale;
                near[i] = cursor;
                cursor -= layoutWidths[i] * scale;
                if (i == outwardSlot) cursor -= Math.max(0, outwardGap) * scale;
            }
        }
        return new Plan(scale, near, layoutWidths, total, dropped, inset);
    }

    /**
     * Drops the least important surviving slot and reports whether it dropped anything.
     *
     * <p>Walks {@code dropOrder} in the order it is given - least important first - and takes
     * the first slot still standing. With no order to go by it falls back to scanning from
     * the end, which is the fixed arrangement's rule and still the right default: the
     * static type label has always been the cheapest thing to lose.
     */
    private static boolean dropLowest(boolean[] dropped, int[] dropOrder) {
        if (dropOrder != null) {
            for (int index : dropOrder) {
                if (index >= 0 && index < dropped.length && !dropped[index]) {
                    dropped[index] = true;
                    return true;
                }
            }
            // Everything named is already gone; fall through to the positional rule so a
            // short or partial order cannot leave the loop unable to make progress.
        }
        for (int i = dropped.length - 1; i >= 0; i--) {
            if (!dropped[i]) {
                dropped[i] = true;
                return true;
            }
        }
        return false;
    }
}
