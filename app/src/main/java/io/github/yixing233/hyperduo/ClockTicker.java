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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;

import java.util.Date;

/** One wall clock for all status bar hosts in this SystemUI process. */
final class ClockTicker {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable TICK = ClockTicker::refreshNow;
    private static final long MINUTE = 60_000L;
    private static Context sApplicationContext;

    private ClockTicker() {}

    /** Called from status bar inflation, or the first battery draw on a late hook. */
    static void start(Context context) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(() -> start(context));
            return;
        }
        if (sApplicationContext != null || context == null) return;
        final Context app = context.getApplicationContext();
        if (app == null) return;
        sApplicationContext = app;
        // Handler delays measure uptime, which stops in deep sleep. Resample
        // wall time at wake and unlock even if Android skipped every minute tick.
        final IntentFilter filter = new IntentFilter(Intent.ACTION_TIME_TICK);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_TIME_CHANGED);
        filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        filter.addAction(Intent.ACTION_LOCALE_CHANGED);
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                refreshNow();
            }
        };
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                sApplicationContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                sApplicationContext.registerReceiver(receiver, filter);
            }
        } catch (RuntimeException e) {
            TrioHooks.log(TrioHooks.LOG_WARN, "clock broadcasts unavailable: " + e);
        }
        refreshNow();
    }

    /** Main thread only. Re-align the one fallback timer after every wall clock change. */
    static void refreshNow() {
        if (sApplicationContext == null) return;
        MAIN.removeCallbacks(TICK);
        // A clock behind Wi-Fi in a priority list must be ready before Wi-Fi drops.
        if (!TrioConfig.appearance().usesClock()) {
            publish("");
            return;
        }
        final long now = System.currentTimeMillis();
        String text;
        try {
            text = DateFormat.getTimeFormat(sApplicationContext).format(new Date(now));
        } catch (RuntimeException e) {
            // Give the system clock back instead of claiming it with stale text.
            text = "";
            TrioHooks.log(TrioHooks.LOG_WARN, "clock format unavailable: " + e);
        }
        final long nextMinute = now - now % MINUTE + MINUTE;
        MAIN.postDelayed(TICK, Math.max(1L, nextMinute - System.currentTimeMillis()));
        publish(text);
    }

    private static void publish(String text) {
        if (text.equals(TrioState.sClockText)) return;
        final boolean availabilityChanged = text.isEmpty() != TrioState.sClockText.isEmpty();
        TrioState.sClockText = text;
        if (availabilityChanged) TrioHooks.refreshOwnership();
        // The glyph has fixed bounds. A new minute only needs a repaint.
        TrioHooks.nudgeHosts();
    }
}
