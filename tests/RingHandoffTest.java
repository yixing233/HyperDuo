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

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.util.*;

/** Production handoff methods with a small native view/battery model around them. */
public final class RingHandoffTest {
    static int checks;
    static Meter meter;
    static Container container;
    static void ok(boolean value, String message) {
        checks++; if (!value) throw new AssertionError(message);
    }
    static void layout(String order) {
        TrioSettings next = TrioConfig.get().copy();
        next.ringZones = Prefs.decodeLayout(order);
        TrioConfig.set(next);
    }
    // Model the view tree's strong ownership of an attached clock.
    static Clock attachedClock;
    static void reset(String order) {
        Handler.clear();
        Looper.mainThread = true;
        TrioSettings s = TrioSettings.defaults();
        s.enabled = s.showWifi = s.showMobile = s.showValue = s.showSim1 = s.showSim2 = true;
        s.trioStyle = Prefs.STYLE_RING;
        s.signalMode = Prefs.SIGNAL_IN_RING;
        s.mobileTypeMode = Prefs.MOBILE_TYPE_IN_RING;
        s.chargingShowsValue = false;
        TrioConfig.set(s);
        layout(order);
        TrioState.sWifiPresent = true;
        TrioState.sWifiLevel = 3;
        TrioState.sMobileType = "5G";
        TrioState.sClockText = "19:41";
        meter = new Meter();
        container = new Container();
        HandoffHooks.sOwnershipMeter = new WeakReference<>(meter);
        HandoffHooks.sOwnershipFrame = null;
        HandoffHooks.sAppliedOwnership = -1;
        HandoffHooks.sOwnershipSyncPosted = false;
        HandoffHooks.sFoldedSource = null;
        HandoffHooks.sStatusIconContainer = new WeakReference<>(container);
        attachedClock = new Clock();
        HandoffHooks.sStatusClock = new WeakReference<>(attachedClock);
        HandoffHooks.sClockHidden = false;
        HandoffHooks.island = false;
        HandoffHooks.refolds = 0;
        HandoffHooks.COLLAPSED.clear();
        HandoffHooks.KEYGUARD_ROWS.clear();
        HandoffHooks.KEYGUARD_ADDED.clear();
    }
    static void drain() {
        Handler.flush();
        meter.flush();
        for (View row : HandoffHooks.KEYGUARD_ROWS.keySet()) row.flush();
    }
    static void headerPolicy() {
        reset("|1||");
        Container header = new Container();
        header.parent = new ControlCenterHeaderView();
        ok(HandoffHooks.slotsForRow(header).equals(HandoffHooks.foldedSlots()), "header follows default");
        TrioSettings s = TrioConfig.get().copy();
        s.shadeNative = s.shadeDetails = true;
        s.shadeBottom = Prefs.READING_TEMP;
        s.perfPower = true;
        s.perfTemp = false;
        s.dataSimOnly = true;
        TrioConfig.set(TrioSettings.fromBundle(s.toBundle()));
        TrioAppearance bar = TrioConfig.appearance();
        TrioAppearance cc = bar.forControlCenter(TrioConfig.get());
        ok(HandoffHooks.slotsForRow(header).equals(Arrays.asList("mobile", "stacked_mobile")),
                "header keeps native Wi-Fi and folds SIMs for the stack");
        ok(HandoffHooks.slotsForRow(container).equals(Arrays.asList("wifi")),
                "regular bar still follows ring ownership");
        ok(cc.stackedOut() && !cc.dataSimOnly && !cc.perfPower && cc.perfTemp && !cc.perfTempChargingOnly,
                "independent control center readings");
        ok(!bar.stackedOut() && bar.dataSimOnly && bar.perfPower && !bar.perfTemp,
                "header settings leave the status bar intact");
        header.parent = new ControlCenterStatusBar();
        ok(HandoffHooks.nativeHeader(header), "MIUI 13 ControlCenterStatusBar uses the native header policy");
        header.parent = null;
        ok(!HandoffHooks.nativeHeader(header), "reparented view releases header policy");
    }

    public static void main(String[] args) {
        headerPolicy();
        legacyHost();
        legacyBattery();
        priorityRestoration(); staleWork(); keyguard(); battery(); clock(); nativeType(); scheduling();
        capsuleClock();
        System.out.println("PASS: " + checks + " production handoff assertions");
    }
    static void priorityRestoration() {
        reset("4,1||3,7|");
        View wifi = container.icon("wifi", true);
        View mobile = container.icon("mobile", true);
        View stacked = container.icon("stacked_mobile", true);
        container.ignoredSlots.add("vpn");
        HandoffHooks.refreshOwnership(); drain();
        ok(wifi.getVisibility() == View.GONE && HandoffHooks.COLLAPSED.containsKey(wifi),
                "the actual Wi-Fi winner is folded and recorded");
        ok(mobile.getVisibility() == View.VISIBLE && stacked.getVisibility() == View.VISIBLE,
                "a losing SIM candidate leaves both native pipelines alone");
        ok(container.ignoredSlots.equals(Arrays.asList("vpn", "wifi")),
                "only the actual winner joins ignoredSlots");
        int layouts = container.layoutRequests;
        meter.mCharging = true;
        HandoffHooks.refreshOwnership(); drain();
        ok(wifi.getVisibility() == View.VISIBLE && !HandoffHooks.COLLAPSED.containsKey(wifi),
                "charging displaces Wi-Fi and restores its native view without editing settings");
        ok(!container.ignoredSlots.contains("wifi") && container.ignoredSlots.contains("vpn"),
                "release removes the module slot and preserves an unrelated native slot");
        ok(container.layoutRequests > layouts, "restored zero-size children request remeasurement");
        container.nativeLayout();
        ok(wifi.getWidth() > 0, "the released child gets its native frame back");
        meter.mCharging = false;
        HandoffHooks.refreshOwnership(); drain();
        ok(wifi.getVisibility() == View.GONE, "unplugging reclaims the now-winning Wi-Fi");
        layout("3,1||7|");
        HandoffHooks.refreshOwnership(); drain();
        ok(wifi.getVisibility() == View.VISIBLE && mobile.getVisibility() == View.GONE
                        && stacked.getVisibility() == View.GONE,
                "priority-only edits release Wi-Fi and claim the winning mobile group");
    }
    static void staleWork() {
        reset("1|||");
        View wifi = container.icon("wifi", true);
        HandoffHooks.hideIcon(wifi);
        layout("3,1|||");
        wifi.flush();
        ok(wifi.getVisibility() == View.VISIBLE && !HandoffHooks.COLLAPSED.containsKey(wifi),
                "posted hide rechecks actual ownership, not just placement");
        View nativeHidden = container.icon("wifi", false);
        HandoffHooks.settle(container);
        ok(nativeHidden.getVisibility() == View.GONE,
                "handing a candidate back does not resurrect a natively hidden view");
        layout("4,1|||");
        HandoffHooks.refreshOwnership();
        meter.mCharging = true;
        Handler.flush();
        ok(wifi.getVisibility() == View.VISIBLE && !HandoffHooks.foldedSlots().contains("wifi"),
                "queued ownership sync resolves the newest battery state");
    }
    static void keyguard() {
        reset("4,1|||");
        Bar row = new Bar();
        row.mTintedIconManager.mBlockList.addAll(Arrays.asList("vpn", "mobile"));
        HandoffHooks.KEYGUARD_ROWS.put(row, true);
        HandoffHooks.refreshOwnership(); drain();
        ok(row.mTintedIconManager.mBlockList.equals(Arrays.asList("vpn", "mobile", "wifi")),
                "keyguard combines native policy and actual module ownership");
        meter.mCharging = true;
        HandoffHooks.refreshOwnership(); drain();
        ok(row.mTintedIconManager.mBlockList.equals(Arrays.asList("vpn", "mobile")),
                "runtime priority change releases lockscreen Wi-Fi too");
        meter.mCharging = false;
        HandoffHooks.refreshOwnership(); drain();
        HandoffHooks.island = true;
        HandoffHooks.refreshOwnership(); drain();
        ok(!row.mTintedIconManager.mBlockList.contains("wifi"), "island releases unavailable Wi-Fi");
        HandoffHooks.island = false;
        HandoffHooks.refreshOwnership(); drain();
        HandoffHooks.syncKeyguardRows();
        layout("3,1|||"); row.flush();
        ok(!row.mTintedIconManager.mBlockList.contains("wifi"),
                "posted lockscreen refresh rechecks the latest priority list");
        layout("1|||"); HandoffHooks.blockIcons(row);
        TrioSettings off = TrioConfig.get().copy(); off.enabled = false; TrioConfig.set(off);
        HandoffHooks.blockIcons(row);
        ok(row.mTintedIconManager.mBlockList.equals(Arrays.asList("vpn", "mobile")),
                "master off removes only module-owned lockscreen blocks");
    }
    static void legacyHost() {
        reset("|1||");
        View wifi = container.icon("wifi",true);
        View host = new View();
        host.parent = container;
        TrioState first = HandoffHooks.registerHost(host);
        ok(first == HandoffHooks.registerHost(host) && host.listeners.size() == 1, "one listener per battery");
        host.detach();
        ok(HandoffHooks.stateFor(host) == null && host.listeners.isEmpty(), "inherited detach releases the host");
        TrioState second = HandoffHooks.registerHost(host);
        host.flush();
        ok(first != second && HandoffHooks.placements == 1, "stale attach task is skipped after reinflation");
        ok(wifi.getVisibility() == View.GONE, "first draw settles a previously laid out header");
        host.detach();
        ok(HandoffHooks.HOSTS.isEmpty(), "no detached host retained");
    }
    static void legacyBattery() {
        reset("|4,3||");
        meter.mCharging = true;
        LegacyMeter old = new LegacyMeter();
        HandoffHooks.MeterChildren children = new HandoffHooks.MeterChildren(LegacyMeter.class);
        TrioAppearance.Ownership bolt = HandoffHooks.ownership(meter);
        HandoffHooks.island = true;
        ok(HandoffHooks.drawnBatteryParts(meter) == TrioAppearance.Ownership.NONE,
                "layout fallback hands back native art during island takeover");
        HandoffHooks.island = false;
        ok(bolt.bolt && !bolt.value, "charging bolt wins the centre");
        children.after(old, bolt);
        ok(old.mBatteryTextDigitView.getVisibility() == View.GONE
                && old.mBatteryChargingInView.getVisibility() == View.GONE
                && old.mBatteryChargingView.getVisibility() == View.GONE, "no inner charge overlap");
        ok(old.mBatteryPercentView.getVisibility() == View.VISIBLE
                && old.mBatteryDigitalView.getVisibility() == View.VISIBLE, "external percentage and frame survive");
        layout("|3,4||");
        TrioAppearance.Ownership number = HandoffHooks.ownership(meter);
        children.before(old, number);
        ok(old.mBatteryChargingView.getVisibility() == View.VISIBLE, "bolt released before native policy");
        old.mBatteryChargingView.setVisibility(View.GONE);
        old.mBatteryPercentMarkView.setVisibility(View.GONE);
        children.after(old, number);
        ok(old.mBatteryPercentView.getVisibility() == View.GONE, "legacy standalone number hidden");
        children.before(old, TrioAppearance.Ownership.NONE);
        ok(old.mBatteryTextDigitView.getVisibility() == View.VISIBLE
                && old.mBatteryPercentView.getVisibility() == View.VISIBLE
                && old.mBatteryPercentMarkView.getVisibility() == View.GONE
                && old.mBatteryChargingView.getVisibility() == View.GONE, "only our changes are undone");
    }
    static void battery() {
        reset("4,3|||"); meter.mCharging = true;
        HandoffHooks.applyMeterText(Arrays.asList(meter));
        layout("3,4|||"); meter.flush();
        ok(meter.charging.getVisibility() == View.VISIBLE && meter.mBatteryStyle == 1,
                "a displaced bolt is handed to MIUI with a measurable native style");
        ok(meter.icon.getVisibility() == View.VISIBLE && meter.hollow.getVisibility() == View.GONE,
                "handing back the bolt never hides the glyph host");
        meter.mStoreRealStyle = 3;
        layout("4,3|||"); HandoffHooks.applyMeterText(Arrays.asList(meter)); meter.flush();
        ok(meter.percent.getVisibility() == View.VISIBLE && meter.charging.getVisibility() == View.GONE
                        && meter.mBatteryStyle == 3,
                "a displaced percentage follows the user's native style while the glyph owns the bolt");
        layout("1,4,3|||"); HandoffHooks.applyMeterText(Arrays.asList(meter)); meter.flush();
        ok(meter.mBatteryStyle == 3 && meter.percent.getVisibility() == View.VISIBLE,
                "releasing both respects native percentage style instead of overwriting it with bolt style");
        meter.mStoreRealStyle = 0;
        HandoffHooks.applyMeterText(Arrays.asList(meter)); meter.flush();
        ok(meter.percent.getVisibility() == View.GONE && meter.charging.getVisibility() == View.VISIBLE,
                "release does not force a percentage the system setting did not request");
        meter.mCharging = false;
        HandoffHooks.applyMeterText(Arrays.asList(meter)); meter.flush();
        ok(meter.charging.getVisibility() == View.GONE, "MIUI keeps the released bolt hidden while unplugged");
        TrioSettings off = TrioConfig.get().copy(); off.enabled = false; TrioConfig.set(off);
        meter.mBatteryStyle = 2;
        HandoffHooks.applyMeterText(Arrays.asList(meter)); meter.flush();
        ok(meter.mBatteryStyle == 2, "master off never forces the module's battery style");
    }
    static void clock() {
        reset("|1,6||");
        Clock clock = (Clock) HandoffHooks.sStatusClock.get();
        HandoffHooks.applyClockVisibility();
        ok(clock.getVisibility() == View.VISIBLE, "losing clock candidate leaves native time visible");
        TrioState.sWifiPresent = false;
        HandoffHooks.refreshOwnership(); drain();
        ok(clock.getVisibility() == View.GONE, "clock fallback claims native time on connection change");
        TrioState.sClockText = "";
        HandoffHooks.refreshOwnership(); drain();
        ok(clock.getVisibility() == View.VISIBLE, "empty clock text releases native time");
        TrioState.sClockText = "19:42";
        HandoffHooks.refreshOwnership(); drain();
        clock.policy = View.GONE;
        TrioState.sWifiPresent = true;
        HandoffHooks.refreshOwnership(); drain();
        ok(clock.multitask == View.VISIBLE && clock.getVisibility() == View.GONE,
                "clock release removes our suppression without overriding native policy");
        HandoffHooks.sStatusClock.clear();
        TrioState.sWifiPresent = false;
        HandoffHooks.applyClockVisibility();
        ok(!HandoffHooks.sClockHidden && clock.multitask == View.VISIBLE,
                "detached clock is skipped between inflations");
        attachedClock = new Clock();
        HandoffHooks.sStatusClock = new WeakReference<>(attachedClock);
        HandoffHooks.applyClockVisibility();
        ok(attachedClock.getVisibility() == View.GONE, "new clock receives current ownership");
    }
    static void capsuleClock() {
        reset("|3||6");
        TrioSettings capsule = TrioConfig.get().copy();
        capsule.trioStyle = Prefs.STYLE_CAPSULE;
        TrioConfig.set(capsule);
        Clock nativeClock = (Clock) HandoffHooks.sStatusClock.get();
        TrioState.sClockText = "";
        Context context = new Context();
        context.time = "08:59";
        Context early = new Context() {
            @Override public Context getApplicationContext() { return null; }
        };
        ClockTicker.start(early);
        ok(early.registrations == 0, "ticker never registers on a transient window context");
        ClockTicker.start(context);
        ClockTicker.start(context);
        drain();
        ok(context.registrations == 1 && Handler.timers() == 1, "one ticker per process");
        ok("08:59".equals(TrioState.sClockText) && nativeClock.getVisibility() == View.GONE,
                "#70: saved capsule starts with time before a settings change");
        context.time = "09:00";
        Handler.fireTimer();
        ok("09:00".equals(TrioState.sClockText) && Handler.delay > 0 && Handler.delay <= 60000,
                "#70: missed system tick still advances and realigns");
        int paints = TrioHooks.paints;
        context.send(Intent.ACTION_TIME_TICK, "09:00");
        ok(TrioHooks.paints == paints && Handler.timers() == 1, "duplicate tick avoids redraw");
        context.send(Intent.ACTION_SCREEN_ON, "10:23");
        ok("10:23".equals(TrioState.sClockText), "#61: waking after sleep skips missed minutes");
        context.send(Intent.ACTION_USER_PRESENT, "10:24");
        ok("10:24".equals(TrioState.sClockText), "#61: unlock samples the new minute");
        context.send(Intent.ACTION_TIMEZONE_CHANGED, "11:24");
        ok("11:24".equals(TrioState.sClockText), "timezone change");
        context.send(Intent.ACTION_TIME_CHANGED, "09:30");
        ok("09:30".equals(TrioState.sClockText), "setting wall time backwards");
        context.send(Intent.ACTION_LOCALE_CHANGED, "9:30 AM");
        ok("9:30 AM".equals(TrioState.sClockText) && Handler.timers() == 1, "locale change");
        context.send(Intent.ACTION_TIME_TICK, null);
        drain();
        ok(nativeClock.getVisibility() == View.VISIBLE && TrioState.sClockText.isEmpty(),
                "failed format hands back native time");
        context.time = "09:31";
        Handler.fireTimer(); drain();
        ok(nativeClock.getVisibility() == View.GONE && "09:31".equals(TrioState.sClockText),
                "next tick recovers without touching the settings");

        layout("|3||1");
        ClockTicker.refreshNow(); HandoffHooks.refreshOwnership(); drain();
        ok(nativeClock.getVisibility() == View.VISIBLE && HandoffHooks.ownership().wifi
                && HandoffHooks.ownership().value && Handler.timers() == 0,
                "#71: left Wi-Fi, right percentage releases time and stops the timer");
        TrioState.sWifiPresent = false;
        HandoffHooks.refreshOwnership(); drain();
        ok(nativeClock.getVisibility() == View.VISIBLE && !HandoffHooks.ownership().wifi,
                "#71: losing Wi-Fi does not restore the default capsule clock");
        layout("|3||1,6");
        TrioState.sWifiPresent = true;
        ClockTicker.refreshNow(); HandoffHooks.refreshOwnership(); drain();
        context.send(Intent.ACTION_TIME_TICK, "09:32");
        ok(nativeClock.getVisibility() == View.VISIBLE && "09:32".equals(TrioState.sClockText),
                "the losing clock candidate is kept up to date");
        TrioState.sWifiPresent = false;
        HandoffHooks.refreshOwnership(); drain();
        ok(nativeClock.getVisibility() == View.GONE && "09:32".equals(TrioState.sClockText),
                "fallback clock wins immediately when Wi-Fi drops");
        HandoffHooks.island = true;
        HandoffHooks.refreshOwnership(); drain();
        ok(nativeClock.getVisibility() == View.VISIBLE, "hidden capsule releases native time");
        HandoffHooks.island = false;
        HandoffHooks.refreshOwnership(); drain();
        ok(nativeClock.getVisibility() == View.GONE, "restored capsule reclaims time");
    }
    static void nativeType() {
        reset("5,3|||");
        View type = new View(); type.setVisibility(View.GONE);
        HandoffHooks.prepareNativeTypeRequest(type, true, true);
        ok(HandoffHooks.COLLAPSED.containsKey(type),
                "a suppressed native show is recorded even before its view was visible");
        HandoffHooks.prepareNativeTypeRequest(type, false, true);
        ok(!HandoffHooks.COLLAPSED.containsKey(type),
                "a later native hide cancels restoration rather than resurrecting a stale type");
        type.setVisibility(View.VISIBLE);
        HandoffHooks.prepareNativeTypeRequest(type, true, true);
        ok(type.getVisibility() == View.INVISIBLE && HandoffHooks.unmarkCollapsed(type),
                "a replaced show cannot clone visible type ink and stays restorable");
        HandoffHooks.prepareNativeTypeRequest(type, true, true);
        HandoffHooks.prepareNativeTypeRequest(type, true, false);
        ok(!HandoffHooks.COLLAPSED.containsKey(type),
                "once released the binder owns its visibility and no module record remains");
    }
    static void scheduling() {
        reset("4,1|||");
        HandoffHooks.refreshOwnership(); HandoffHooks.refreshOwnership();
        ok(Handler.queued() == 1, "many frame checks queue one ownership sync");
        drain();
        int refolds = HandoffHooks.refolds;
        TrioAppearance.Ownership cached = HandoffHooks.ownership();
        HandoffHooks.refreshOwnership();
        ok(HandoffHooks.ownership() == cached && Handler.queued() == 0,
                "unchanged frame reuses its ownership answer and schedules no work");
        TrioState.sWifiLevel = 2;
        HandoffHooks.refreshOwnership();
        ok(HandoffHooks.refolds == refolds && Handler.queued() == 0,
                "a strength update with the same winner does not refold the tree");
        meter.mCharging = true;
        Looper.mainThread = false; HandoffHooks.refreshOwnership(); Looper.mainThread = true;
        ok(HandoffHooks.refolds == refolds, "off-thread state changes do not touch views");
        drain();
        ok(HandoffHooks.refolds == refolds + 1 && !HandoffHooks.ownership().wifi,
                "main-thread sync sees the new battery fields before a glyph refresh");
        HandoffHooks.sOwnershipMeter = null;
        ok(HandoffHooks.ownership() == TrioAppearance.Ownership.NONE,
                "missing live meter conservatively claims no native reading");
    }
    public static final class Manager {
        public final List<String> mBlockList = new ArrayList<>();
        public void setBlockList(List<String> value) { mBlockList.clear(); mBlockList.addAll(value); }
    }
    public static final class Bar extends View {
        public final Manager mTintedIconManager = new Manager();
        int folds;
    }
    public static final class Container extends ViewGroup {
        public final List<String> ignoredSlots = new ArrayList<>();
        public void addIgnoredSlots(List<String> slots) {
            for (String slot : slots) if (!ignoredSlots.contains(slot)) ignoredSlots.add(slot);
            requestLayout();
        }
        View icon(String slot, boolean visible) {
            View v = new View(); v.slot = slot; v.setVisibility(visible ? View.VISIBLE : View.GONE);
            children.add(v); return v;
        }
        void nativeLayout() {
            for (View v : children) if (!ignoredSlots.contains(v.slot) && v.getVisibility() == View.VISIBLE) {
                v.layout(0, 0, 20, 20);
            }
        }
    }
    static final class LegacyMeter extends View {
        View mBatteryDigitalView = new View(), mBatteryPercentView = new View(), mBatteryPercentMarkView = new View();
        View mBatteryTextDigitView = new View(), mBatteryChargingView = new View(), mBatteryChargingInView = new View();
    }
    public static final class Meter extends View {
        public View charging = new View(), percent = new View(), icon = new View(), hollow = new View();
        public int mLevel = 79, mBatteryStyle, mStoreRealStyle;
        public boolean mCharging;
        // The firmware's style gates, independent of the module's ownership predicates.
        public void refresh() {
            charging.setVisibility(mCharging && (mBatteryStyle == 1 || mBatteryStyle == 2) ? View.VISIBLE : View.GONE);
            percent.setVisibility(mBatteryStyle == 3 ? View.VISIBLE : View.GONE);
        }
    }
    public static final class Clock extends View {
        int policy = View.VISIBLE, multitask = View.VISIBLE;
        public void setMultiTaskVisibility(int value) {
            multitask = value; setVisibility(policy == View.VISIBLE ? value : policy);
        }
    }
}

final class ControlCenterHeaderView extends View {}
final class ControlCenterStatusBar extends View {}

final class TrioConfig {
    static TrioSettings settings;
    static TrioAppearance appearance;
    static void set(TrioSettings s) { settings = s; appearance = TrioAppearance.of(s); }
    static TrioSettings get() { return settings; }
    static TrioAppearance appearance() { return appearance; }
}
final class TrioState {
    TrioState(View host) { this.host = host; }
    static int sWifiLevel = 3;
    static boolean sWifiPresent = true;
    static String sMobileType = "5G", sClockText = "19:41";
    static int[] sSlotLevels = {3, 4};
    View host;
}
final class TrioRenderer {
    static boolean designTransform(int w, int h, TrioAppearance a, float[] transform,
                                   boolean live, boolean charging) {
        throw new AssertionError("handoff must not perform drawing geometry");
    }
}

final class TrioHooks {
    static final int LOG_WARN = 5;
    static int paints;
    static void nudgeHosts() { paints++; }
    static void refreshOwnership() { HandoffHooks.refreshOwnership(); }
    static void log(int level, String message) {}
}

final class GlyphDrawable { static void uninstall(View host) {} }
final class ShadeMorph { static void detached(View host) {} }
final class HandoffHooks {
    static int placements;
    static void syncGlyphPlacement(View host) { placements++; }
    static void resetGlyphPlacement(View host) {}
    static View batteryContainerOf(View host) { return host.parent; }
    static View iconContainerIn(View row) { return row; }
    static boolean island;
    static Object sModule;
    static int refolds;
    static final int BOLT_STYLE = 1;
    static final List<String> WIFI_SLOTS = Arrays.asList("wifi");
    static final List<String> MOBILE_SLOTS = Arrays.asList("mobile", "stacked_mobile");
    static final List<String> MANAGED_SLOTS = Arrays.asList("wifi", "mobile", "stacked_mobile");
    static final Map<Object, List<String>> KEYGUARD_ADDED = new WeakHashMap<>();
    static final Map<View, Boolean> KEYGUARD_ROWS = new WeakHashMap<>();
    static final Map<View, Boolean> COLLAPSED = new WeakHashMap<>();
    static final List<TrioState> HOSTS = new ArrayList<>();
    static final Map<Object,Integer> LEGACY_STYLES = new WeakHashMap<>();
    static final Field sBatteryStyleField = Refl.field(RingHandoffTest.Meter.class, "mBatteryStyle");
    static final Field sStoreRealStyleField = Refl.field(RingHandoffTest.Meter.class, "mStoreRealStyle");
    static final Field sBatteryIconViewField = Refl.field(RingHandoffTest.Meter.class, "icon");
    static final Field sHollowBatteryIconViewField = Refl.field(RingHandoffTest.Meter.class, "hollow");
    static final Field sMeterLevelField = Refl.field(RingHandoffTest.Meter.class, "mLevel");
    static final Field sMeterChargingField = Refl.field(RingHandoffTest.Meter.class, "mCharging");
    static final Field sIgnoredSlotsField = Refl.field(RingHandoffTest.Container.class, "ignoredSlots");
    static final Method sUpdateChargeAndTextField = Refl.method(RingHandoffTest.Meter.class, "refresh");
    static final Method sClockSetter = Refl.method(RingHandoffTest.Clock.class, "setMultiTaskVisibility", int.class);
    static WeakReference<View> sStatusClock;
    static boolean sClockHidden;
    static WeakReference<View> sStatusIconContainer;
    static WeakReference<View> sOwnershipMeter;
    static OwnershipFrame sOwnershipFrame;
    static final Handler OWNERSHIP_MAIN = new Handler(Looper.getMainLooper());
    static boolean sOwnershipSyncPosted;
    static int sAppliedOwnership = -1;
    static List<String> sFolded = Collections.emptyList();
    static TrioSettings sFoldedSource;
    static boolean sFoldedWifi, sFoldedMobile;
    static boolean islandHideBattery() { return island; }
    static boolean debugLog() { return false; }
    static String slotOf(View view) { return view.slot; }
    static void log(Object module, String text) {}
    static void foldContainers(View row) { ((RingHandoffTest.Bar) row).folds++; }
    static void refoldContainers() {
        refolds++; syncSlots(sStatusIconContainer.get()); settle((ViewGroup) sStatusIconContainer.get());
    }
    static List<View> liveMeters() { return Arrays.asList(sOwnershipMeter.get()); }
    static boolean isOwned(ViewGroup group) { return true; }
    static void diagnose(ViewGroup group, boolean owned) {}
    static void noteSkipped(View group) {}
    static void sampleSignalPresence(ViewGroup group) {}
    static void refreshOutSignal(ViewGroup group) {}
    static void refreshPerfLabel(ViewGroup group) {}
    static void refreshOutTypeLabel(ViewGroup group) {}
    static void suppressNativeTypeViews(ViewGroup group) {}
    static void syncOutSignal(View host) {}
    static void syncPerfLabel(View host) {}
    static void syncOutTypeLabel(View host) {}
    // PRODUCTION_METHODS
}
