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

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.SystemClock;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.view.View;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Snapshot of everything the trio glyph needs: battery level / charge state, the
 * Wi-Fi and mobile signal levels, and the tint colours MIUI is currently using
 * for this status bar.
 *
 * <p>All battery/tint values live on {@code MiuiBatteryMeterIconView} as public
 * fields, so they are read reflectively; every read degrades to a sane default.
 *
 * <p>Signal levels are learned from the signal icons the Wi-Fi and mobile binders
 * apply (see {@link #noteSignalIcon}). Those arrive as raw resource ids, which are
 * resolved to entry names once a host view 鈥?and therefore a {@code Resources} 鈥?
 * is available.
 *
 * <p>That path carries exactly one mobile level: {@code transformResId} is static
 * and its arguments never name a SIM, so it can only ever describe whichever SIM
 * MIUI is drawing. Reading one level <em>per</em> SIM therefore has to come from
 * telephony directly 鈥?see {@link #sampleSimsIfDue()}.
 */
final class TrioState {

    /** Latest resolved signal levels; shared by every trio host. */
    static volatile int sWifiLevel = -1;
    static volatile int sMobileLevel = -1;

    /**
     * Whether the status bar is currently showing a Wi-Fi indicator at all.
     *
     * <p>The level alone is not enough: MIUI only calls
     * {@code MiuiStatusBarIconViewHelper.transformResId} while it is binding a
     * signal icon, so when Wi-Fi is switched off the last level simply stays
     * behind and the arcs would never disappear. Presence is sampled from the
     * live view tree instead (see {@code TrioHooks.settle}), which is the only
     * source that tracks the indicator going away.
     */
    static volatile boolean sWifiPresent = true;

    /**
     * Whether the charging super island currently has the battery hidden.
     *
     * <p>MIUI reports the island through
     * {@code MiuiBatteryMeterView.updateIslandChanged}, which lands in
     * {@code MiuiStatusBatteryContainer.setIsHideBattery(true)}: the battery
     * keeps its view but loses its measured space, so the native icon row slides
     * right to clear the island. Sampled by the hook on that setter (see
     * TrioHooks) and consumed as one rule everywhere - the glyph hides, the
     * Wi-Fi slot is handed back, the signal reads out of ring - so all three
     * answers come from one flag and cannot disagree mid-island.
     */
    static volatile boolean sIslandHideBattery = false;

    /**
     * Mobile network type label as MIUI itself renders it: "5G", "4G", "5GA",
     * "3G"... Empty when there is nothing to show.
     *
     * <p>Sampled from {@code MobileTypeDrawable.mMobileType} after MIUI's own
     * normalisation has run, so this is exactly the string the stock status bar
     * would have painted. {@code "5G++"} has already been rewritten to "5G" with
     * a separate double-plus flag by the time the hook reads it, which is why the
     * module never has to know about that special case.
     */
    static volatile String sMobileType = "";
    // An empty label from a working drawable is intentional. Only replace a missing hook.
    static volatile boolean hasTypeSampler;

    static boolean needsTelephonyType() {
        if (hasTypeSampler) return false;
        TrioAppearance normal = TrioConfig.appearance();
        return normal.glyph && (normal.typeAnywhere()
                || (normal.shadeNative && TrioConfig.appearance(true).typeAnywhere()));
    }

    /**
     * The clock string the capsule arrangement draws: "19:41", or "9:41" where
     * the locale's own time format says so.
     *
     * <p>Kept here rather than sampled inside the renderer because the renderer
     * also serves the settings preview, which must not tick - and because
     * something has to repaint the bar when the minute changes, which is the
     * hooked side's job. {@link ClockTicker} owns that.
     *
     * <p>Empty until the first tick, so the capsule's left slot stays blank for
     * the one frame before the clock has ever been formatted rather than drawing
     * a placeholder that would then flicker into the real time.
     */
    static volatile String sClockText = "";

    /**
     * Whether an external power source is attached to the phone at all.
     *
     * <p>Not the same question as {@code status == CHARGING}: once the battery is
     * full MIUI flips the status to {@code FULL} and stops pushing current. The
     * power readout is gated on <em>this</em> flag rather than on the current
     * being positive, so the segment does not blink out of the status bar at the
     * moment the battery tops out.
     */
    static volatile boolean sChargingAttached = false;

    /**
     * The power currently going into the battery, in watts, or {@code 0} when
     * nothing is.
     *
     * <p>The battery's own current times its own voltage, not the charger's
     * negotiated limit - see {@code BatteryPresence.wattsOf}. Never negative: a
     * phone held at 100 % draws a small backward current, and a negative wattage
     * in the status bar reads as a defect rather than as "full".
     *
     * <p>{@link #POWER_UNKNOWN} is a third answer, and it is not the same as
     * zero: zero means the battery is genuinely taking no power, while the
     * sentinel means the platform could not be asked. The readout drops the
     * segment in both cases rather than printing a confident "0.0W".
     */
    static volatile float sChargePowerW = 0f;

    /** No temperature reading has arrived yet; draw nothing rather than "0掳". */
    static final int TEMP_UNKNOWN = Integer.MIN_VALUE;

    /**
     * The platform would not say how much power is going in; draw nothing
     * rather than "0.0W".
     *
     * <p>Deliberately {@code NaN} so that a comparison against it is written
     * {@code !=} and reads as "is a reading". A sentinel of {@code 0} could not
     * be told apart from an honest zero, which is why the power path needed its
     * own constant instead of reusing the temperature one's meaning.
     */
    static final float POWER_UNKNOWN = Float.NaN;

    /** The battery temperature in whole degrees Celsius, or {@link #TEMP_UNKNOWN}. */
    static volatile int sBatteryTempC = TEMP_UNKNOWN;
    // Rounded to the displayed precision. -1 means the sensor is unavailable.
    static volatile int sCentiAmps = -1, sCentiVolts = -1;

    /** How many SIM slots the reading covers; SIM 1 and SIM 2. */
    static final int SIM_SLOTS = 2;

    /**
     * Signal level per SIM <em>slot</em> 鈥?index 0 is SIM 1, index 1 is SIM 2 鈥?
     * or {@code -1} where that slot is empty or its level is unknown.
     *
     * <p>Only used by the dual-SIM reading; the single row keeps using the
     * {@code transformResId} level above, which tracks the current data SIM.
     *
     * <p>Length is always {@link #SIM_SLOTS}, so the renderer can read it without
     * a length check.
     *
     * <p>Starts at {@code -1} rather than the zero-filled default: {@code 0} is a
     * real reading (a SIM with no service), and a fresh array must not look like
     * "two SIMs, both readable" before telephony has answered once. Getting that
     * wrong draws two grey rows instead of falling back to the single row.
     */
    static volatile int[] sSlotLevels = { -1, -1 };
    static volatile String[] sSlotTypes = { "", "" };
    private static String lastSimNote;

    /** The current default-data SIM's slot, or {@code -1} when it is unknown. */
    static volatile int sDataSlot = -1;

    /** Telephony app context, captured from the first hooked view. */
    private static volatile Context sApplicationContext;
    /** Last tint line logged, so a per-frame call site logs only when it changes. */
    private static volatile String sLastTint;
    /** Next {@link SystemClock#elapsedRealtime} at which telephony may be polled. */
    private static volatile long sSimsDueAt;
    private static volatile boolean sampledLabels;

    static void prepareSignalLabels(TrioAppearance a) {
        if (!sampledLabels && (a.parallelSignal && a.combinedSignal()
                || needsHeaderLabels() || needsTelephonyType())) sSimsDueAt = 0;
    }

    private static boolean needsHeaderLabels() {
        TrioAppearance header = TrioConfig.appearance(true);
        return header.shadeNative && header.parallelSignal && header.combinedSignal();
    }
    /** How often telephony is polled. Signal strength is not a per-frame value. */
    private static final long SIMS_INTERVAL_MS = 2000L;

    /** Raw signal icon ids seen before a host existed, newest last. */
    private static final List<Integer> PENDING = new ArrayList<>();
    private static final int PENDING_MAX = 8;

    /** Signal icon id -> classification code. Ids are process-stable. */
    private static final java.util.concurrent.ConcurrentHashMap<Integer, Integer> CLASSIFIED =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Not a signal-level icon: leave the last level alone. */
    private static final int C_IGNORE = -1;
    /** Genuine "no signal" marker: clear the dots. */
    private static final int C_CLEAR = -2;
    /** Wi-Fi levels are stored as this base plus 0..3, to share one int channel. */
    private static final int C_WIFI_BASE = 100;

    private static final int DEFAULT_FOREGROUND = 0xFFFFFFFF;

    private static Field fLevel;
    private static Field fCharging;
    private static Field fQuick;
    private static Field fLow;
    private static Field fPowerSave;
    private static Field fPerformance;
    private static Field fUseTint;
    private static Field fTint;
    private static Field fLight;
    private static Field fDark;
    private static Field fIntensity;
    private static boolean fieldsReady;

    final View host;
    private final TrioRenderer.ChargeMotion chargeMotion = new TrioRenderer.ChargeMotion();
    boolean outsideSpace;

    // Measure may precede the first draw. Keep the existing space until the unplug fade ends.
    boolean measureOutside() {
        ensureFields(host.getClass());
        outsideSpace = Refl.getBool(fCharging, host, charging) || chargeMotion.amount > 0f;
        return outsideSpace;
    }

    private void syncOutside(TrioSettings cfg, boolean needed) {
        if (cfg.boltMode == Prefs.BOLT_OUTSIDE && cfg.trioStyle != Prefs.STYLE_RECT
                && needed != outsideSpace) {
            outsideSpace = needed;
            host.post(host::requestLayout);
        }
    }

    TrioRenderer.ChargeMotion chargeFrame(TrioSettings cfg) {
        if (!TrioRenderer.ChargeMotion.enabled(cfg)) {
            chargeMotion.reset();
            syncOutside(cfg, charging);
            return null;
        }
        if (chargeMotion.update(charging, quickCharging, android.os.SystemClock.uptimeMillis())) {
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) host.postInvalidateOnAnimation();
            else {
                chargeMotion.reset();
                syncOutside(cfg, charging);
                return null;
            }
        }
        syncOutside(cfg, charging || chargeMotion.amount > 0f);
        return chargeMotion;
    }

    // Battery state of this host.
    int level = -1;
    boolean charging;
    boolean quickCharging;
    boolean low;
    boolean powerSave;
    boolean performanceMode;

    // Tint state of this host.
    boolean useTint;
    int tintColor;
    int lightColor;
    int darkColor;
    float darkIntensity;
    /**
     * Ink last handed to the out-of-ring views under this host, or {@code 0}
     * before the first hand-over.
     *
     * <p>Kept per host rather than in one static: the status bar and the
     * control centre each own a battery container, and the ink is the same for
     * both, so a shared cell would let whichever drew first swallow the change
     * for the other. {@link #foreground()} never returns {@code 0} - it
     * substitutes a default - so the first comparison always fires.
     */
    int outRingInk;

    // Signal levels (shared).
    int wifiLevel = -1;
    int mobileLevel = -1;
    boolean wifiPresent = true;
    boolean islandHideBattery;
    String mobileType = "";
    /**
     * Per-SIM levels by slot; overwritten in place by {@link #refresh()}.
     *
     * <p>Readers consume it during the frame that wrote it - the renderer reads
     * both elements inside one {@code drawInto} - so the array is never held
     * across a refresh. That is what makes reusing it safe; replacing it every
     * frame only moved two ints from the stack to the young generation.
     */
    final int[] slotLevels = { -1, -1 };
    /** How many of {@link #slotLevels} carry a reading. */
    int sims;

    TrioState(View host) {
        this.host = host;
    }

    // ------------------------------------------------------------------ fields

    private static synchronized void ensureFields(Class<?> c) {
        if (fieldsReady) {
            return;
        }
        fLevel = Refl.field(c, "mLevel");
        fCharging = Refl.field(c, "mCharging");
        fQuick = Refl.field(c, "mQuickCharging");
        fLow = Refl.field(c, "mLow");
        fPowerSave = Refl.field(c, "mPowerSave");
        fPerformance = Refl.field(c, "mPerformanceMode");
        fUseTint = Refl.field(c, "mUseTint");
        fTint = Refl.field(c, "mTintColor");
        fLight = Refl.field(c, "mLightColor");
        fDark = Refl.field(c, "mDarkColor");
        fIntensity = Refl.field(c, "mDarkIntensity");
        fieldsReady = fLevel != null;
    }

    /** Re-reads every status value from the host. Cheap enough to call in onDraw. */
    void refresh() {
        ensureFields(host.getClass());
        level = Refl.getInt(fLevel, host, level);
        charging = Refl.getBool(fCharging, host, charging);
        quickCharging = Refl.getBool(fQuick, host, quickCharging);
        low = Refl.getBool(fLow, host, low);
        powerSave = Refl.getBool(fPowerSave, host, powerSave);
        performanceMode = Refl.getBool(fPerformance, host, performanceMode);
        useTint = Refl.getBool(fUseTint, host, useTint);
        tintColor = Refl.getInt(fTint, host, tintColor);
        lightColor = Refl.getInt(fLight, host, lightColor);
        darkColor = Refl.getInt(fDark, host, darkColor);
        darkIntensity = Refl.getFloat(fIntensity, host, darkIntensity);

        resolvePending(resourcesOf(host));

        // One telephony poll is enough for every host, so it is rate-limited here
        // rather than expressed as a background subscription no host owns. It runs
        // before the levels are read so the frame that discovers a change is also
        // the frame that draws it - no extra invalidation round is needed. Polled
        // when the second row is wanted, when the out-of-ring reading needs a
        // level per SIM, or when the icon chain has never answered and the data
        // SIM's own reading is the only thing left to fall back on.
        if (TrioConfig.get().dualSim || TrioConfig.appearance().drawsAnySimRow()
                || TrioConfig.appearance().stackedOut() || TrioConfig.appearance().shadeNative
                || sMobileLevel < 0 || needsTelephonyType()) {
            sampleSimsIfDue();
        }

        wifiLevel = sWifiLevel;
        mobileLevel = sMobileLevel;
        wifiPresent = sWifiPresent;
        islandHideBattery = sIslandHideBattery;
        mobileType = sMobileType;
        // The three battery values are read straight from their statics by the
        // readout's own refresh path, which runs on the layout pass rather than
        // on refresh(), so there is nothing to mirror them into here.

        final int[] slots = sSlotLevels;
        // Written in place, not replaced: refresh() runs once per glyph per
        // frame, and the previous "fresh array each time, never mutated" rule
        // cost two ints of garbage on every one of them. Nothing holds this
        // array across a frame - the renderer reads it during the same draw -
        // so overwriting the two elements is indistinguishable from handing out
        // a new array, without the allocation.
        slotLevels[0] = slots[0];
        slotLevels[1] = slots[1];
        sims = (slots[0] >= 0 ? 1 : 0) + (slots[1] >= 0 ? 1 : 0);

        // Single row, no answer from the icon chain: the row still means "the SIM
        // that carries data", and the sampler resolved exactly which one that is.
        if (mobileLevel < 0 && sDataSlot >= 0 && sDataSlot < SIM_SLOTS
                && slots[sDataSlot] >= 0) {
            mobileLevel = slots[sDataSlot];
        }
    }

    // ------------------------------------------------------------- per-SIM level

    /**
     * Captures the context telephony needs, from a view the module already has.
     *
     * <p>SystemUI is {@code android.uid.systemui} with
     * {@code READ_PRIVILEGED_PHONE_STATE}, and this module runs inside it, so the
     * framework answers these calls without the module's own manifest asking for
     * anything.
     */
    static void attachContext(Context context) {
        if (context == null || sApplicationContext != null) {
            return;
        }
        try {
            final Context app = context.getApplicationContext();
            if (app == null) return;
            sApplicationContext = app;
            // A late hook may have missed bar inflation. Start the clock before
            // any optional network/battery sampler can fail on a different ROM.
            ClockTicker.start(sApplicationContext);
            WifiPresence.start(sApplicationContext);
            // Same context, same reason: the battery broadcast is not routed
            // through the hooked views, so it needs a receiver of its own.
            BatteryPresence.start(sApplicationContext);
        } catch (Throwable ignored) {
            // leave it null; the reading stays on the single-row fallback
        }
    }

    /**
     * Re-reads the per-SIM levels at most once every {@link #SIMS_INTERVAL_MS}.
     *
     * <p>Called from {@code refresh()}, which runs in {@code onDraw}: the guard
     * is what keeps a per-frame call from becoming a per-frame IPC.
     */
    private static void sampleSimsIfDue() {
        final long now = SystemClock.elapsedRealtime();
        if (now < sSimsDueAt) {
            return;
        }
        sSimsDueAt = now + SIMS_INTERVAL_MS;
        sampleSims(sApplicationContext);
    }

    /**
     * Re-reads the per-SIM levels right away, bypassing the frame-rate guard, and
     * reports whether anything changed.
     *
     * <p>Called from the signal-icon hook, which is an event-driven refresh rather
     * than a per-frame one, so the guard is not what protects that path. Repainting
     * only on a real change is what keeps MIUI's own icon churn from becoming a
     * repaint loop.
     */
    static boolean pollSimsNow() {
        if (sApplicationContext == null) {
            return false;
        }
        final int[] before = sSlotLevels;
        final String[] beforeTypes = sSlotTypes;
        final String beforeLabel = sMobileType;
        final int beforeData = sDataSlot;
        sampleSims(sApplicationContext);
        final int[] after = sSlotLevels;
        return beforeData != sDataSlot || before[0] != after[0] || before[1] != after[1]
                || !beforeLabel.equals(sMobileType) || !java.util.Arrays.equals(beforeTypes, sSlotTypes);
    }

    /**
     * Reads one signal level per SIM slot straight from telephony.
     *
     * <p>Why not the signal icons: {@code transformResId} is static and its
     * arguments name neither a SIM nor a slot, so the icons cannot say which SIM
     * a level belongs to. The framework can, and {@link SubscriptionInfo} is the
     * one place that maps a subscription to its slot 鈥?resolved at run time
     * rather than assumed, because the ids differ per device.
     *
     * <p>Lint checks the manager's manifest. The actual caller is SystemUI.
     * Check its permissions before sampling and retain the previous reading
     * when the subscription service rejects a query.
     */
    @SuppressLint("MissingPermission")
    private static void sampleSims(Context context) {
        if (context == null) {
            return;
        }
        final int[] levels = { -1, -1 };
        final String[] types = { "", "" };
        final boolean fallbackType = needsTelephonyType();
        final boolean labels = fallbackType || (TrioConfig.appearance().parallelSignal
                && TrioConfig.appearance().combinedSignal()) || needsHeaderLabels();
        int dataSlot = -1;
        try {
            // The host is SystemUI. Some ROMs grant only the privileged variant.
            if (context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                    != PackageManager.PERMISSION_GRANTED
                    && context.checkSelfPermission("android.permission.READ_PRIVILEGED_PHONE_STATE")
                    != PackageManager.PERMISSION_GRANTED) {
                noteSims("phone state permission denied");
                return;
            }
            final SubscriptionManager subs =
                    (SubscriptionManager) context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE);
            final TelephonyManager tel =
                    (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (subs == null || tel == null) {
                return;
            }
            final int dataSubId = SubscriptionManager.getDefaultDataSubscriptionId();
            final int[] ids = { -1, -1 };
            List<SubscriptionInfo> infos = null;
            try {
                infos = subs.getActiveSubscriptionInfoList();
            } catch (RuntimeException ignored) {
                // Some builds expose the slot lookup but not the full subscription list.
            }
            if (infos != null) for (SubscriptionInfo info : infos) {
                if (info == null) continue;
                int slot = info.getSimSlotIndex();
                if (slot >= 0 && slot < SIM_SLOTS) ids[slot] = info.getSubscriptionId();
            }
            boolean answered = infos != null;
            for (int slot = 0; slot < SIM_SLOTS; slot++) {
                if (ids[slot] < 0) {
                    try {
                        SubscriptionInfo info = subs.getActiveSubscriptionInfoForSimSlotIndex(slot);
                        answered = true;
                        if (info != null && info.getSimSlotIndex() == slot) {
                            ids[slot] = info.getSubscriptionId();
                        }
                    } catch (RuntimeException ignored) {
                        // Keep the other slot usable.
                    }
                }
                int id = ids[slot];
                if (id < 0 || (slot == 1 && id == ids[0])) continue;
                if (id == dataSubId) dataSlot = slot;
                try {
                    TelephonyManager perSim = tel.createForSubscriptionId(id);
                    levels[slot] = levelOf(perSim);
                    if (labels) types[slot] = networkLabel(perSim);
                } catch (RuntimeException ignored) {
                    // A missing network type must not erase a valid level.
                }
                if (levels[slot] < 0) levels[slot] = TrioHooks.nativeSignalLevel(id);
            }
            if (!answered) {
                noteSims("subscription lookup unavailable");
                return;
            }
            if (fallbackType) {
                // During a SIM switch, only a sole active subscription is unambiguous.
                int source = dataSlot;
                if (source < 0 && (ids[0] >= 0) != (ids[1] >= 0)) source = ids[0] >= 0 ? 0 : 1;
                setMobileType(source < 0 ? "" : types[source]);
            }
            if (TrioHooks.debugLog()) {
                noteSims("active=" + (ids[0] >= 0) + "," + (ids[1] >= 0)
                        + " levels=" + levels[0] + "," + levels[1] + " dataSlot=" + dataSlot
                        + " types=" + types[0] + "," + types[1] + " fallbackType=" + fallbackType);
            }
        } catch (SecurityException denied) {
            // The subscription service can reject a particular user or subscription.
            return;
        } catch (Throwable ignored) {
            // A failed subscription query is not a SIM removal.
            return;
        }
        // Publish only once the whole reading is consistent, so a frame never
        // pairs SIM 1's level with SIM 2's from a different poll.
        sSlotTypes = types;
        sampledLabels = labels;
        sSlotLevels = levels;
        sDataSlot = dataSlot;
    }

    private static void noteSims(String note) {
        if (!TrioHooks.debugLog() || note.equals(lastSimNote)) return;
        lastSimNote = note;
        TrioHooks.log(TrioHooks.LOG_INFO, "SIM slots: " + note);
    }

    @SuppressLint("MissingPermission")
    private static String networkLabel(TelephonyManager sim) {
        int type = sim.getDataNetworkType();
        if (type == TelephonyManager.NETWORK_TYPE_UNKNOWN) type = sim.getVoiceNetworkType();
        return switch (type) {
            case TelephonyManager.NETWORK_TYPE_NR -> "5G";
            case TelephonyManager.NETWORK_TYPE_LTE -> "4G";
            case TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA,
                    TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_HSPA,
                    TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G";
            case TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE,
                    TelephonyManager.NETWORK_TYPE_GSM -> "2G";
            default -> "";
        };
    }

    /**
     * The 0..4 level MIUI draws for one subscription, or {@code -1}.
     *
     * <p>Deliberately <em>not</em> AOSP's {@code SignalStrength.getLevel()}: MIUI
     * labels its bars from its own level and the two disagree. A live Xiaomi 14 on
     * 5G NR reported {@code level = 3} with {@code miuiLevel = 4} on both SIMs
     * while the stock bar drew a full four bars, so a dual row fed by
     * {@code getLevel()} sat one notch below the icon the single row matches.
     */
    private static int levelOf(TelephonyManager perSim) {
        try {
            if (perSim == null) {
                return -1;
            }
            final SignalStrength strength = perSim.getSignalStrength();
            if (strength == null) {
                return -1;
            }
            final int level = miuiLevel(strength);
            if (level >= 0 && level <= 4) return level;
            final int standard = strength.getLevel();
            return standard >= 0 && standard <= 4 ? standard : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * MIUI's own signal level, the one its status bar icon is chosen from, or
     * AOSP's where MIUI does not provide it.
     *
     * <p>{@code SignalStrength.getMiuiLevel()} is a MIUI addition absent from the
     * public SDK - even the SDK 37 {@code android.jar} has only
     * {@code getLevel()} - so it is reached reflectively. MIUI's own
     * {@code MobileSignalController.updateTelephony()} makes exactly this call to
     * pick {@code stat_sys_signal_N}, which is why bare {@code getLevel()} can sit
     * a notch below the icon on screen.
     */
    private static int miuiLevel(SignalStrength strength) {
        final Object v = Refl.callByName(strength, "getMiuiLevel");
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        return strength.getLevel();
    }

    private static Resources resourcesOf(View v) {
        try {
            return v.getResources();
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ colours

    /** The plain icon colour: what MIUI would paint the battery icon in. */
    int foreground() {
        // The style follows the bar, not the system theme: MIUI's own fields say
        // what this bar is drawing on, and they are the same pair its icons use.
        // They are the first and only real answer here; the system's night mode is
        // kept as the last resort for a host whose fields never arrived (a host
        // inflated a moment ago, a bar whose tint never came through).
        // Two sources, and neither can be trusted on its own: the fields lag
        // behind a change of background (they still say "white" while every icon
        // has gone black), and the icons keep their last colour once they are
        // hidden by this module (they still say "black" on a dark launcher).
        // Whichever changed more recently is the one that saw the change.
        // The colour SystemUI last painted its own icons in comes first: it is
        // the colour the user is looking at, and it arrives as the change lands
        // rather than after it. The fields stay as the fallback.
        // This host's own row, not one global cell. Several rows are on screen
        // and they are tinted to opposite colours in the same frame, so a shared
        // cell hands whichever was tinted last to all of them and every glyph
        // comes out the opposite colour to the icons beside it.
        int c = TrioHooks.rowInk(TrioHooks.rowOf(host));
        if (c == 0) {
            c = useTint ? tintColor : (darkIntensity > 0f ? darkColor : lightColor);
        }
        if (c == 0) {
            c = nightMode() ? 0xFFFFFFFF : DEFAULT_FOREGROUND;
        }
        noteTint(c);
        return c;
    }

    /**
     * Records the tint inputs once per change, so the values MIUI is handing over
     * can be read off a device instead of guessed at.
     */
    private void noteTint(int resolved) {
        // A diagnostic, not a state change: it rides on every foreground() call,
        // and MIUI's intensity arrives with per-frame float jitter, so an
        // unconditional INFO here floods logcat on the draw path (issue #40).
        // Same rule as every other dump in TrioHooks: only when the user asked
        // for verbose logging.
        //
        // The gate comes BEFORE the message is built, not after. Building it is
        // four Integer.toHexString calls and six string concatenations, and
        // foreground() runs once per glyph per frame - on a shade pull that is
        // several hundred short-lived Strings a second thrown away, all of them
        // for a line that is not going to be printed. Comparing the previous
        // message is likewise pointless when nothing is printed at all.
        if (!TrioHooks.debugLog()) {
            return;
        }
        final String note = "tint: useTint=" + useTint
                + " tint=" + Integer.toHexString(tintColor)
                + " light=" + Integer.toHexString(lightColor)
                + " dark=" + Integer.toHexString(darkColor)
                + " intensity=" + darkIntensity
                + " -> " + Integer.toHexString(resolved);
        if (!note.equals(sLastTint)) {
            sLastTint = note;
            TrioHooks.log(TrioHooks.LOG_INFO, note);
        }
    }

    /** The system's night mode, as the configuration currently reports it. */
    private boolean nightMode() {
        final Context context = sApplicationContext;
        if (context == null) {
            return false;
        }
        try {
            return (context.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------ signal levels

    /**
     * Records a signal icon resource id 鈥?the {@code rawResId} the Wi-Fi and
     * mobile binders pass to
     * {@code MiuiStatusBarIconViewHelper.transformResId(int,boolean,boolean)}.
     *
     * <p>Names look like {@code stat_sys_wifi_signal_2} or
     * {@code stat_sys_signal_3}; decorated variants
     * ({@code stat_sys_signal_0_no_voice_darkmode}) still carry the level as the
     * token right after {@code signal}. Ids seen before a {@code Resources} handle
     * exists are buffered and resolved on the next draw.
     */
    static void noteSignalIcon(Resources res, int resId) {
        if (resId == 0) {
            return;
        }
        if (res == null) {
            synchronized (PENDING) {
                if (PENDING.size() >= PENDING_MAX) {
                    PENDING.remove(0);
                }
                PENDING.add(Integer.valueOf(resId));
            }
            return;
        }
        apply(res, resId);
    }

    /**
     * Records Wi-Fi indicator presence and reports whether it changed.
     *
     * <p>Called from the icon container's layout, from the live children: a
     * {@code slot=wifi} child means the indicator is on screen. Reporting the
     * change lets the caller redraw only on the edge, not on every layout pass.
     */
    static boolean setWifiPresent(boolean present) {
        present = WifiPresence.resolve(present, -1);
        if (sWifiPresent == present) {
            return false;
        }
        sWifiPresent = present;
        return true;
    }

    /**
     * Records the mobile network type label and reports whether it changed.
     *
     * <p>Fed from {@code MobileTypeDrawable.measure()} after MIUI has already
     * normalised the string, so whatever the stock status bar would show ("5G",
     * "5GA", "4G") is what lands here. A {@code null} is treated as "no type",
     * which is what the view model holds while the radio is still settling.
     */
    static boolean setMobileType(String type) {
        final String next = type == null ? "" : type;
        if (next.equals(sMobileType)) {
            return false;
        }
        sMobileType = next;
        return true;
    }

    private static void resolvePending(Resources res) {
        if (res == null) {
            return;
        }
        synchronized (PENDING) {
            if (PENDING.isEmpty()) {
                return;
            }
            for (int i = 0; i < PENDING.size(); i++) {
                apply(res, PENDING.get(i).intValue());
            }
            PENDING.clear();
        }
    }

    static int mobileResourceLevel(Resources res, int resId) {
        int code = computeCode(res, resId);
        if (code == C_CLEAR) return 0;
        return code >= 0 && code <= 4 ? code : -1;
    }

    private static void apply(Resources res, int resId) {
        // Classification is a pure function of the resource id, and this runs on
        // the hot transformResId path (20+ call sites, every signal update), so
        // cache it: one getResourceEntryName per distinct id per process.
        final Integer hit = CLASSIFIED.get(Integer.valueOf(resId));
        final int code = hit != null ? hit.intValue() : classify(res, resId);
        if (code == C_IGNORE) {
            return;
        }
        if (code == C_CLEAR) {
            // Not a level icon but a genuine "no signal" marker: clear the dots
            // rather than leaving the last level lit forever.
            sMobileLevel = 0;
            return;
        }
        if (code >= C_WIFI_BASE) {
            sWifiLevel = code - C_WIFI_BASE;
        } else {
            sMobileLevel = code;
        }
    }

    /**
     * Whether {@code resId} is shaped like a real resource id on this device.
     *
     * <p>An Android resource id packs the package id in its top byte. The
     * application's own package is {@code 0x7f}; {@code 0x01} is the framework
     * and {@code 0x00} is the shared "no package" space. Anything else - and in
     * particular {@code 0xffffffff}, which is simply {@code -1} read as unsigned -
     * can never resolve, and asking {@link Resources} about it is what makes
     * AssetManager log the "No package ID" error on every single call.
     *
     * <p>Rejecting those here keeps the error out of logcat by never making the
     * call, since the framework's complaint is emitted natively before the
     * exception reaches Java. {@code 0} is rejected too: it is not a resource at
     * all, and it is the one value {@link #noteSignalIcon} already refuses.
     *
     * <p>This mirrors {@code Resources.getResourceName} rather than second-
     * guessing it: a well-formed id for a resource that does not exist still
     * goes through and is answered by the existing catch, which is correct - that
     * lookup logs nothing, and a genuinely missing drawable is a build fact worth
     * learning.
     */
    private static boolean isResolvableId(int resId) {
        if (resId == 0) {
            return false;
        }
        final int packageId = (resId >>> 24) & 0xFF;
        return packageId != 0x00 && packageId != 0xFF;
    }

    /**
     * Resolves a signal icon id to a classification code, caching the result.
     * Never returns null.
     */
    private static int classify(Resources res, int resId) {
        final int code = computeCode(res, resId);
        CLASSIFIED.put(Integer.valueOf(resId), Integer.valueOf(code));
        return code;
    }

    private static int computeCode(Resources res, int resId) {
        if (!isResolvableId(resId)) {
            // Never hand a non-resource id to Resources. AssetManager2 logs
            // "No package ID ff found for resource ID 0xffffffff" from native
            // code *before* it throws, so a try/catch cannot suppress the line -
            // the only way not to emit it is not to make the call. MIUI passes
            // 0xffffffff through transformResId when a signal has no icon
            // (lastSignalId starts at -1), and that value reaches here.
            return C_IGNORE;
        }
        final String name;
        try {
            name = res.getResourceEntryName(resId);
        } catch (Throwable t) {
            return C_IGNORE;
        }
        if (name == null) {
            return C_IGNORE;
        }
        // Match the primary Wi-Fi entry only. A loose "wifi_signal" substring
        // would also swallow stat_sys_slave_wifi_signal_* and
        // ic_no_internet_wifi_signal_*, which are different indicators.
        final boolean wifi = name.startsWith("stat_sys_wifi_signal");
        if (!wifi && !name.startsWith("stat_sys_signal")) {
            return C_IGNORE;
        }
        final int value = parseLevel(name);
        if (value < 0) {
            // Not a level icon (volte, vonr, data_left, satellite_null, ...):
            // decoration rather than a level change, so keep the last level.
            // The two genuine "no signal" markers are matched exactly, because
            // stat_sys_signal_satellite_null also ends in _null and belongs to
            // the separate satellite indicator.
            if ("stat_sys_signal_null".equals(name)
                    || "stat_sys_signal_flightmode".equals(name)) {
                return C_CLEAR;
            }
            return C_IGNORE;
        }
        return wifi ? C_WIFI_BASE + value : value;
    }

    /** {@code stat_sys_wifi_signal_2} 鈫?2, {@code stat_sys_signal_0_no_voice} 鈫?0. */
    private static int parseLevel(String name) {
        final String[] parts = name.split("_");
        for (int i = 0; i < parts.length - 1; i++) {
            if ("signal".equals(parts[i])) {
                final String n = parts[i + 1];
                if (n.length() == 1 && n.charAt(0) >= '0' && n.charAt(0) <= '9') {
                    return n.charAt(0) - '0';
                }
                return -1;
            }
        }
        return -1;
    }
}
