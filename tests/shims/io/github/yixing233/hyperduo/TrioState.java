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

/**
 * Desktop-only stand-in for the real {@code TrioState}, which pulls in Xposed
 * and ROM reflection. The preview harness only needs the fields the renderer
 * reads.
 */
final class TrioState {

    static final int SIM_SLOTS = 2;

    /**
     * The clock string the capsule draws. On the device {@code ClockTicker}
     * publishes this on the minute boundary; the harness sets it directly so a
     * render is reproducible without waiting for one.
     */
    static String sClockText = "19:41";

    int level = 72;
    boolean charging;
    boolean quickCharging;
    TrioRenderer.ChargeMotion motion;
    TrioRenderer.ChargeMotion chargeFrame(TrioSettings cfg) { return motion; }
    boolean powerSave;
    boolean low;
    boolean wifiPresent = true;
    int wifiLevel = 3;
    int mobileLevel = 4;
    int[] slotLevels = { -1, -1 };
    int sims;
    String mobileType = "";

    int foreground() {
        return 0xFF000000;
    }
}
