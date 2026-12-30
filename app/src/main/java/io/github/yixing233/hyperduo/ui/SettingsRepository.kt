/*
 * Copyright (C) 2026 yixing233 and HyperDuo contributors
 *
 * This file is part of HyperDuo, released under the GNU General Public
 * License v3.0. See the LICENSE file at the repository root, or
 * <https://www.gnu.org/licenses/gpl-3.0.html>.
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */

package io.github.yixing233.hyperduo.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import io.github.yixing233.hyperduo.HyperDuoApp
import io.github.yixing233.hyperduo.Prefs
import io.github.yixing233.hyperduo.TrioSettings
import io.github.yixing233.hyperduo.TrioZones.Zone
import io.github.libxposed.service.XposedService

private val ringZones = listOf(Zone.TOP, Zone.CENTRE, Zone.BOTTOM)
private val capsuleZones = listOf(Zone.TOP, Zone.LEFT, Zone.MIDDLE, Zone.CENTRE, Zone.BOTTOM)

/** Display order differs from the stable IDs in ring_layout. */
internal fun placementZones(capsule: Boolean) = if (capsule) capsuleZones else ringZones

/**
 * Reads and writes every setting, and mirrors each write to the Xposed
 * framework so the hooked SystemUI process sees it immediately.
 *
 * <p>Two stores are involved and only one of them is authoritative for the
 * hooked process:
 *
 * <ul>
 *   <li>the app's own {@link SharedPreferences} file, which drives this UI and
 *       survives while the framework is absent;
 *   <li>the framework's remote-preference group of the same name, which is what
 *       the hooked process actually reads.
 * </ul>
 *
 * <p>The mirror is therefore not "sync on connect and forget": every single
 * write is pushed, otherwise a value the user changes while the service is
 * bound would never reach SystemUI.
 */
class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val service: XposedService? get() = HyperDuoApp.xposedService

    /** The display density, needed to migrate the retired raw-pixel size key. */
    private val density: Float
        get() = appContext.resources.displayMetrics.density

    private fun preferences() =
        appContext.getSharedPreferences(Prefs.NAME, Context.MODE_PRIVATE)

    /** The current values, as the preview should render them. */
    fun read(): TrioSettings = TrioSettings.from(preferences(), density)

    /**
     * The snapshot for a style the user is <em>not</em> currently in.
     *
     * <p>The style tiles need this: each arrangement keeps its own component switches and
     * layout now, so showing the current one under both names would advertise a look that
     * picking that tile does not produce.
     *
     * <p>A pure read of the other arrangement's keys - the stored style is not touched, so
     * nothing observes a transient state and no write is pushed to the hooked process.
     */
    fun readForStyle(style: Int): TrioSettings =
        TrioSettings.from(preferences(), density, Prefs.normalizeTrioStyle(style))

    // ------------------------------------------------------------- appearance

    fun setEnabled(value: Boolean) = writeBoolean(Prefs.KEY_ENABLED, value)
    fun setShowWifi(value: Boolean) = writeStyled(style(), Prefs.KEY_SHOW_WIFI) { e, k ->
        e.putBoolean(k, value) }
    fun setShowMobile(value: Boolean) = writeStyled(style(), Prefs.KEY_SHOW_MOBILE) { e, k ->
        e.putBoolean(k, value) }
    fun setShowValue(value: Boolean) = writeStyled(style(), Prefs.KEY_SHOW_VALUE) { e, k ->
        e.putBoolean(k, value) }
    fun setShowBolt(value: Boolean) = writeStyled(style(), Prefs.KEY_SHOW_BOLT) { e, k ->
        e.putBoolean(k, value) }
    fun setDualSim(value: Boolean) = writeStyled(style(), Prefs.KEY_DUAL_SIM) { e, k ->
        e.putBoolean(k, value) }
    fun setSignalRow(id: Int, enabled: Boolean) {
        val next = TrioSettings.from(preferences(), density)
        if (enabled) next.enableSignalRow(id)
        else if (id == Prefs.PART_SIM_1) next.showSim1 = false
        else next.showSim2 = false
        applyRingAssignment(next)
    }
    fun setValueCentred(value: Boolean) = writeStyled(style(), Prefs.KEY_VALUE_CENTRED) { e, k ->
        e.putBoolean(k, value) }
    /** 0 = hidden, 1 = inside the ring, 2 = outside it. */
    fun setMobileTypeMode(value: Int) = writeStyled(style(), Prefs.KEY_MOBILE_TYPE_MODE) { e, k ->
        e.putInt(k, value) }
    /** Stored IDs stay 0 = ring and 2 = capsule; retired ID 1 returns to the ring. */
    fun setTrioStyle(value: Int) = writeInt(Prefs.KEY_TRIO_STYLE, Prefs.normalizeTrioStyle(value))

    fun setNavStyle(value: Int) = writeInt(Prefs.KEY_NAV_STYLE, Prefs.normalizeNavStyle(value))
    fun setNavLabels(value: Int) = writeInt(Prefs.KEY_NAV_LABELS, Prefs.normalizeNavLabels(value))

    /**
     * The arrangement the user is currently looking at.
     *
     * <p>Every component switch is written under <em>this</em> style's key, so adjusting the
     * capsule cannot reach into the ring's arrangement - see [Prefs.STYLED_KEYS]. Read fresh
     * from storage rather than cached, because the style is itself a setting and a stale copy
     * would write one arrangement's value into the other.
     */
    private fun style(): Int = Prefs.normalizeTrioStyle(preferences()
        .getInt(Prefs.KEY_TRIO_STYLE, Prefs.DEF_TRIO_STYLE))

    /**
     * Writes one per-arrangement value, to this style's own key.
     *
     * <p>[block] receives the resolved key rather than the base one: the whole point is that
     * the caller does not decide which arrangement it is writing.
     */
    private fun writeStyled(
        style: Int,
        base: String,
        block: (SharedPreferences.Editor, String) -> Unit,
    ) {
        val key = Prefs.styledKey(base, style)
        preferences().edit(commit = true) { block(this, key) }
        push { block(it, key) }
        notifyModule()
    }

    /** Publish one layout edit as a single local/remote transaction and one broadcast. */
    fun applyRingAssignment(next: TrioSettings) {
        // The arrangement being written is the snapshot's own, not the stored one: the caller
        // built `next` for a specific style, and a layout written under the wrong key would
        // show up in the other arrangement on the next style switch.
        val style = Prefs.normalizeTrioStyle(next.trioStyle)
        val write: (SharedPreferences.Editor) -> Unit = { e ->
            e.putString(Prefs.styledKey(Prefs.KEY_RING_LAYOUT, style),
                Prefs.encodeLayout(next.ringZones))
            e.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_WIFI, style), next.showWifi)
            e.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_MOBILE, style), next.showMobile)
            e.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_VALUE, style), next.showValue)
            e.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_BOLT, style), next.showBolt)
            e.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_SIM_1, style), next.showSim1)
            e.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_SIM_2, style), next.showSim2)
            e.putInt(Prefs.styledKey(Prefs.KEY_MOBILE_TYPE_MODE, style), next.mobileTypeMode)
        }
        preferences().edit(commit = true) { write(this) }
        push(write)
        notifyModule()
    }

    /**
     * Put a piece at the front of a zone's priority list, or take it out of the layout.
     *
     * <p>Mirrors the old "position" control: 1..3 name a ring zone and 0 (or the external
     * type slot) removes the piece. The three ints are still the three zones, which is why
     * the mapping is kept - the ring's editor drives the priority lists directly.
     */
    fun setRingPartPosition(part: io.github.yixing233.hyperduo.TrioZones.Part, position: Int) {
        val current = TrioSettings.from(preferences(), density)
        val slots = placementZones(current.trioStyle == Prefs.STYLE_CAPSULE)
        if (position in 1..slots.size) {
            applyRingAssignment(
                io.github.yixing233.hyperduo.TrioZones.withPiece(
                    current, slots[position - 1].ordinal, part)
            )
        } else {
            val next = current.copy()
            val id = io.github.yixing233.hyperduo.TrioZones.encodePart(part)
            next.ringZones = io.github.yixing233.hyperduo.TrioSettings.copyZones(current.ringZones)
            for (zone in next.ringZones.indices) {
                next.ringZones[zone] = next.ringZones[zone].filter { it != id }.toIntArray()
            }
            if (part == io.github.yixing233.hyperduo.TrioZones.Part.TYPE) {
                next.mobileTypeMode =
                    if (position == slots.size + 1) Prefs.MOBILE_TYPE_OUT_RING
                    else Prefs.MOBILE_TYPE_OFF
            }
            applyRingAssignment(next)
        }
    }
    /**
     * Wi-Fi's switch and slot as one decision: {@code 0} turns the arcs off and takes them
     * out of the layout, and a positive number puts them in that choice of the current
     * arrangement's cells.
     *
     * <p>One call rather than two setters, because the pair has to move together: between a
     * "switch off" write and a "remove from layout" write the module would be asked to draw
     * arcs it has no slot for, or hold a slot it will not fill.
     *
     * <p>The choice is read through the arrangement's own cell list rather than used as a
     * zone ordinal. The capsule uses top, left, middle, right, bottom while
     * the zones are stored as top, centre, bottom, left, so "third choice" is the right-hand
     * interior for the capsule and the bottom band for the ring - the two are not the same
     * ordinal, and assuming they were is what wrote the capsule's third choice into the
     * bottom band.
     */
    fun setWifiPosition(position: Int) {
        val current = TrioSettings.from(preferences(), density)
        val slots = placementZones(current.trioStyle == Prefs.STYLE_CAPSULE)
        if (position in 1..slots.size) {
            val next = io.github.yixing233.hyperduo.TrioZones.withPiece(
                current, slots[position - 1].ordinal,
                io.github.yixing233.hyperduo.TrioZones.Part.WIFI)
            next.showWifi = true
            applyRingAssignment(next)
        } else {
            val next = current.copy()
            next.showWifi = false
            val id = io.github.yixing233.hyperduo.TrioZones.encodePart(
                io.github.yixing233.hyperduo.TrioZones.Part.WIFI)
            next.ringZones = TrioSettings.copyZones(current.ringZones)
            for (zone in next.ringZones.indices) {
                next.ringZones[zone] = next.ringZones[zone].filter { it != id }.toIntArray()
            }
            applyRingAssignment(next)
        }
    }

    fun setSignalMode(value: Int, stacked: Boolean) {
        val style = style()
        val write: (SharedPreferences.Editor) -> Unit = { editor ->
            editor.putInt(Prefs.styledKey(Prefs.KEY_SIGNAL_MODE, style), value)
            editor.putBoolean(Prefs.styledKey(Prefs.KEY_STACKED_SIGNAL, style), stacked)
        }
        preferences().edit(commit = true) { write(this) }
        push(write)
        notifyModule()
    }

    fun setDataSimOnly(value: Boolean) = writeBoolean(Prefs.KEY_DATA_SIM_ONLY, value)

    // ------------------------------------------------------- performance readouts

    /** Charging power in the out-of-ring strip - see [Prefs.KEY_PERF_POWER]. */
    fun setPerfPower(value: Boolean) = writeBoolean(Prefs.KEY_PERF_POWER, value)
    /** Battery temperature in the out-of-ring strip - see [Prefs.KEY_PERF_TEMP]. */
    fun setPerfTemp(value: Boolean) = writeBoolean(Prefs.KEY_PERF_TEMP, value)
    /** Temperature only while charging - see [Prefs.KEY_PERF_TEMP_CHARGING_ONLY]. */
    fun setPerfTempChargingOnly(value: Boolean) =
        writeBoolean(Prefs.KEY_PERF_TEMP_CHARGING_ONLY, value)
    /** Overall size of the two readouts, in percent - see [Prefs.KEY_PERF_SCALE]. */
    fun setPerfScale(value: Int) = writeInt(Prefs.KEY_PERF_SCALE, value)
    /** Weight of the two readouts - see [Prefs.KEY_PERF_WEIGHT]. */
    fun setPerfWeight(value: Int) = writeInt(Prefs.KEY_PERF_WEIGHT, value)

    /** Size of the in-ring charging bolt, in percent - see [Prefs.KEY_BOLT_SCALE]. */
    fun setBoltScale(value: Int) = writeStyled(style(), Prefs.KEY_BOLT_SCALE) { e, k ->
        e.putInt(k, value) }
    /** Wi-Fi arcs' size, in percent; see [Prefs.KEY_WIFI_SCALE]. */
    fun setWifiScale(value: Int) = writeStyled(style(), Prefs.KEY_WIFI_SCALE) { e, k ->
        e.putInt(k, value) }
    /** Drop the network type while Wi-Fi is up; see [Prefs.KEY_TYPE_HIDE_ON_WIFI]. */
    fun setTypeHideOnWifi(value: Boolean) =
        writeBoolean(Prefs.KEY_TYPE_HIDE_ON_WIFI, value)
    /** While charging the ring centre shows the percentage; see [Prefs.KEY_CHARGING_SHOWS_VALUE]. */
    fun setChargingShowsValue(value: Boolean) =
        writeBoolean(Prefs.KEY_CHARGING_SHOWS_VALUE, value)

    fun setLowShowsValue(value: Boolean) =
        writeBoolean(Prefs.KEY_LOW_SHOWS_VALUE, value)
    fun setShadeNative(value: Boolean) =
        writeBoolean(Prefs.KEY_SHADE_NATIVE, value)
    fun setShadeDetails(value: Boolean) {
        val prefs = preferences()
        val first = value && !prefs.contains(Prefs.KEY_SHADE_TOP) && !prefs.contains(Prefs.KEY_SHADE_BOTTOM)
            && !prefs.contains(Prefs.KEY_SHADE_POWER) && !prefs.contains(Prefs.KEY_SHADE_TEMP)
        if (!first) {
            writeBoolean(Prefs.KEY_SHADE_DETAILS, value)
            return
        }
        val bar = TrioSettings.from(prefs, density)
        val write: (SharedPreferences.Editor) -> Unit = { editor ->
            editor.putInt(Prefs.KEY_SHADE_TOP, if (bar.perfPower) Prefs.READING_POWER else Prefs.READING_NONE)
            editor.putInt(Prefs.KEY_SHADE_BOTTOM, if (bar.perfTemp) Prefs.READING_TEMP else Prefs.READING_NONE)
            editor.putBoolean(Prefs.KEY_SHADE_DETAILS, true)
        }
        prefs.edit(commit = true) { write(this) }
        push(write)
        notifyModule()
    }
    fun setShadeSignal(value: Int) = writeInt(Prefs.KEY_SHADE_SIGNAL, value)
    fun setShadeType(value: Int) = writeInt(Prefs.KEY_SHADE_TYPE, value)
    fun setShadeReading(top: Boolean, value: Int) {
        val current = TrioSettings.from(preferences(), density)
        val other = if (top) current.shadeBottom else current.shadeTop
        val key = if (top) Prefs.KEY_SHADE_TOP else Prefs.KEY_SHADE_BOTTOM
        if (value == Prefs.READING_NONE || value != other) {
            writeInt(key, value)
            return
        }
        // Selecting the other line's reading swaps the pair in a single update.
        val write: (SharedPreferences.Editor) -> Unit = { editor ->
            editor.putInt(Prefs.KEY_SHADE_TOP, current.shadeBottom)
            editor.putInt(Prefs.KEY_SHADE_BOTTOM, current.shadeTop)
        }
        preferences().edit(commit = true) { write(this) }
        push(write)
        notifyModule()
    }
    fun setCapsuleCentered(value: Boolean) =
        writeBoolean(Prefs.KEY_CAPSULE_CENTERED, value)
    fun setTypeOnSignal(value: Boolean) =
        writeBoolean(Prefs.KEY_TYPE_ON_SIGNAL, value)
    fun setInlineBolt(value: Boolean) =
        writeBoolean(Prefs.KEY_INLINE_BOLT, value)
    fun setBoltMode(value: Int) = writeInt(Prefs.KEY_BOLT_MODE, value)
    fun setBoltGap(value: Int) = writeInt(Prefs.KEY_BOLT_GAP, value)
    fun setBoltAnimation(value: Boolean) = writeBoolean(Prefs.KEY_BOLT_ANIMATION, value)
    fun setQuickOnDark(value: Int) = writeInt(Prefs.KEY_COLOR_QUICK_ON_DARK, value)
    fun setQuickOnLight(value: Int) = writeInt(Prefs.KEY_COLOR_QUICK_ON_LIGHT, value)

    /**
     * Size of the ring's level-dot rows, in percent - see [Prefs.KEY_DOT_SCALE].
     *
     * <p>One setter for the top and the bottom rows: they are one piece of ink, and the
     * settings screen offers one row for them.
     */
    fun setDotScale(value: Int) = writeStyled(style(), Prefs.KEY_DOT_SCALE) { e, k ->
        e.putInt(k, value) }

    /**
     * The out-of-ring order, nearest the battery first - see [Prefs.KEY_OUT_ORDER].
     *
     * <p>One write for the whole arrangement rather than a "move this piece" verb: the strip
     * always has exactly three positions, so a swap is expressible as the resulting order
     * and there is no intermediate state another reader could observe.
     */
    fun setOutOrder(order: IntArray) =
        writeString(Prefs.KEY_OUT_ORDER, Prefs.encodeOutOrder(order))
    // ------------------------------------------------------------------- font

    /**
     * Path of the installed font, or the empty string for the system face.
     *
     * See [Prefs.KEY_FONT_PATH]. The caller has already copied the file to a
     * location the hooked process can read; this only records where.
     */
    fun setFontPath(value: String) = writeString(Prefs.KEY_FONT_PATH, value)

    // ----------------------------------------------------------------- colours

    fun setRoleColors(value: Boolean) = writeBoolean(Prefs.KEY_ROLE_COLORS, value)
    fun setColorCriticalOnDark(value: Int) = writeInt(Prefs.KEY_COLOR_CRITICAL_ON_DARK, value)
    fun setColorCriticalOnLight(value: Int) = writeInt(Prefs.KEY_COLOR_CRITICAL_ON_LIGHT, value)
    fun setColorChargingOnDark(value: Int) = writeInt(Prefs.KEY_COLOR_CHARGING_ON_DARK, value)
    fun setColorChargingOnLight(value: Int) = writeInt(Prefs.KEY_COLOR_CHARGING_ON_LIGHT, value)
    fun setColorLowOnDark(value: Int) = writeInt(Prefs.KEY_COLOR_LOW_ON_DARK, value)
    fun setColorLowOnLight(value: Int) = writeInt(Prefs.KEY_COLOR_LOW_ON_LIGHT, value)

    /** Restores all role colours in one write. */
    fun resetRoleColors() {
        preferences().edit(commit = true) {
            putInt(Prefs.KEY_COLOR_CRITICAL_ON_DARK, Prefs.DEF_COLOR_CRITICAL_ON_DARK)
            putInt(Prefs.KEY_COLOR_CRITICAL_ON_LIGHT, Prefs.DEF_COLOR_CRITICAL_ON_LIGHT)
            putInt(Prefs.KEY_COLOR_CHARGING_ON_DARK, Prefs.DEF_COLOR_CHARGING_ON_DARK)
            putInt(Prefs.KEY_COLOR_QUICK_ON_DARK, Prefs.DEF_COLOR_QUICK_ON_DARK)
            putInt(Prefs.KEY_COLOR_QUICK_ON_LIGHT, Prefs.DEF_COLOR_QUICK_ON_LIGHT)
            putInt(Prefs.KEY_COLOR_CHARGING_ON_LIGHT, Prefs.DEF_COLOR_CHARGING_ON_LIGHT)
            putInt(Prefs.KEY_COLOR_LOW_ON_DARK, Prefs.DEF_COLOR_LOW_ON_DARK)
            putInt(Prefs.KEY_COLOR_LOW_ON_LIGHT, Prefs.DEF_COLOR_LOW_ON_LIGHT)
        }
        push { prefs ->
            prefs.putInt(Prefs.KEY_COLOR_CRITICAL_ON_DARK, Prefs.DEF_COLOR_CRITICAL_ON_DARK)
            prefs.putInt(Prefs.KEY_COLOR_CRITICAL_ON_LIGHT, Prefs.DEF_COLOR_CRITICAL_ON_LIGHT)
            prefs.putInt(Prefs.KEY_COLOR_CHARGING_ON_DARK, Prefs.DEF_COLOR_CHARGING_ON_DARK)
            prefs.putInt(Prefs.KEY_COLOR_QUICK_ON_DARK, Prefs.DEF_COLOR_QUICK_ON_DARK)
            prefs.putInt(Prefs.KEY_COLOR_QUICK_ON_LIGHT, Prefs.DEF_COLOR_QUICK_ON_LIGHT)
            prefs.putInt(Prefs.KEY_COLOR_CHARGING_ON_LIGHT, Prefs.DEF_COLOR_CHARGING_ON_LIGHT)
            prefs.putInt(Prefs.KEY_COLOR_LOW_ON_DARK, Prefs.DEF_COLOR_LOW_ON_DARK)
            prefs.putInt(Prefs.KEY_COLOR_LOW_ON_LIGHT, Prefs.DEF_COLOR_LOW_ON_LIGHT)
        }
        notifyModule()
    }

    // ------------------------------------------------------------------ sizing

    fun setLowThreshold(value: Int) = writeInt(Prefs.KEY_LOW_THRESHOLD, value)
    // The size family is per-arrangement: the ring and the capsule are different
    // canvases, so each tunes its own type scale, stroke and figure sizes. The
    // write lands under the CURRENT style's key; the other style keeps its own.
    fun setRingStroke(value: Int) = writeStyled(style(), Prefs.KEY_RING_STROKE) { e, k ->
        e.putInt(k, value) }
    fun setArcStroke(value: Int) = writeStyled(style(), Prefs.KEY_ARC_STROKE) { e, k ->
        e.putInt(k, value) }
    fun setValueSize(value: Int) = writeStyled(style(), Prefs.KEY_VALUE_SIZE) { e, k ->
        e.putInt(k, value) }
    fun setValueEndSize(value: Int) = writeStyled(style(), Prefs.KEY_VALUE_END_SIZE) { e, k ->
        e.putInt(k, value) }
    fun setValueWeight(value: Int) = writeStyled(style(), Prefs.KEY_VALUE_WEIGHT) { e, k ->
        e.putInt(k, value) }
    fun setClockSize(value: Int) = writeStyled(style(), Prefs.KEY_CLOCK_SIZE) { e, k ->
        e.putInt(k, value) }
    fun setClockWeight(value: Int) = writeStyled(style(), Prefs.KEY_CLOCK_WEIGHT) { e, k ->
        e.putInt(k, value) }
    fun setTypeSize(value: Int) = writeStyled(style(), Prefs.KEY_TYPE_SIZE) { e, k ->
        e.putInt(k, value) }
    fun setOutTypeSize(value: Int) = writeInt(Prefs.KEY_OUT_TYPE_SIZE_DP, value)
    fun setOutSignalSize(value: Int) = writeInt(Prefs.KEY_OUT_SIGNAL_SIZE, value)
    fun setOutTypeMarginLeft(value: Int) = writeInt(Prefs.KEY_OUT_TYPE_MARGIN_LEFT, value)
    fun setOutTypeMarginRight(value: Int) = writeInt(Prefs.KEY_OUT_TYPE_MARGIN_RIGHT, value)
    fun setOutSignalMargin(value: Int) = writeInt(Prefs.KEY_OUT_SIGNAL_MARGIN, value)
    fun setTypeSuffixScale(value: Int) = writeStyled(style(), Prefs.KEY_TYPE_SUFFIX_SCALE) { e, k ->
        e.putInt(k, value) }
    fun setTypeWeight(value: Int) = writeStyled(style(), Prefs.KEY_TYPE_WEIGHT) { e, k ->
        e.putInt(k, value) }
    fun setTrackAlpha(value: Int) = writeInt(Prefs.KEY_TRACK_ALPHA, value)

    fun setGlyphHalfPct(value: Int) = writeInt(Prefs.KEY_GLYPH_HALF_PCT, value)
    fun setGlyphDx(value: Int) = writeInt(Prefs.KEY_GLYPH_DX, value)
    fun setGlyphDy(value: Int) = writeInt(Prefs.KEY_GLYPH_DY, value)
    fun setPerfMargin(value: Int) = writeInt(Prefs.KEY_PERF_MARGIN, value)

    /** Interior cell nudges; see [Prefs.KEY_CAPSULE_LEFT_DX]. */
    fun setCapsuleLeftDx(value: Int) = writeInt(Prefs.KEY_CAPSULE_LEFT_DX, value)
    fun setCapsuleLeftDy(value: Int) = writeInt(Prefs.KEY_CAPSULE_LEFT_DY, value)
    fun setCapsuleRightDx(value: Int) = writeInt(Prefs.KEY_CAPSULE_RIGHT_DX, value)
    fun setCapsuleRightDy(value: Int) = writeInt(Prefs.KEY_CAPSULE_RIGHT_DY, value)
    /** Extra straight-run length; see [Prefs.KEY_CAPSULE_LENGTH]. */
    fun setCapsuleLength(value: Int) = writeInt(Prefs.KEY_CAPSULE_LENGTH, value)

    // ---------------------------------------------------------------- advanced

    fun setDebugLog(value: Boolean) = writeBoolean(Prefs.KEY_DEBUG_LOG, value)

    // ----------------------------------------------------------- remote mirror

    /**
     * Pushes every value currently in the app's own file to the framework.
     *
     * <p>Called once when the service binds: while the framework is not
     * connected writes only land in the app's file, so a plain "push on write"
     * would leave SystemUI running with stale values from a previous session.
     */
    fun syncAllToFramework() {
        val current = preferences()
        val snapshot = TrioSettings.from(current, density)
        // The component switches go out under the CURRENT arrangement's key. The hooked
        // process reads the same way, so both sides agree about which set is live without
        // having to exchange two snapshots.
        val style = Prefs.normalizeTrioStyle(snapshot.trioStyle)
        push { prefs ->
            prefs.putBoolean(Prefs.KEY_ENABLED, snapshot.enabled)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_WIFI, style), snapshot.showWifi)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_MOBILE, style), snapshot.showMobile)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_VALUE, style), snapshot.showValue)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_BOLT, style), snapshot.showBolt)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_DUAL_SIM, style), snapshot.dualSim)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_SIM_1, style), snapshot.showSim1)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_SHOW_SIM_2, style), snapshot.showSim2)
            prefs.putInt(Prefs.styledKey(Prefs.KEY_MOBILE_TYPE_MODE, style),
                snapshot.mobileTypeMode)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_VALUE_CENTRED, style),
                snapshot.valueCentred)
            prefs.putInt(Prefs.KEY_TRIO_STYLE, snapshot.trioStyle)
            prefs.putInt(Prefs.KEY_NAV_STYLE, snapshot.navStyle)
            prefs.putInt(Prefs.KEY_NAV_LABELS, snapshot.navLabels)
            prefs.putString(Prefs.styledKey(Prefs.KEY_RING_LAYOUT, style),
                Prefs.encodeLayout(snapshot.ringZones))
            prefs.putBoolean(Prefs.KEY_DATA_SIM_ONLY, snapshot.dataSimOnly)
            prefs.putBoolean(Prefs.KEY_PERF_POWER, snapshot.perfPower)
                prefs.putBoolean(Prefs.KEY_PERF_TEMP, snapshot.perfTemp)
            prefs.putBoolean(Prefs.KEY_PERF_TEMP_CHARGING_ONLY, snapshot.perfTempChargingOnly)
            // The two signal switches and the four capsule nudges. They were writable and
            // they reached SystemUI on every individual write, so nothing looked wrong
            // until the framework rebound: syncAllToFramework() is the ONLY path that
            // replays values chosen while it was unbound, and a key missing from here is
            // simply never restored - the status bar keeps drawing whatever it last heard.
            prefs.putInt(Prefs.styledKey(Prefs.KEY_SIGNAL_MODE, style), snapshot.signalMode)
            prefs.putBoolean(Prefs.styledKey(Prefs.KEY_STACKED_SIGNAL, style),
                snapshot.stackedSignal)
            prefs.putInt(Prefs.KEY_CAPSULE_LEFT_DX, snapshot.capsuleLeftDx)
            prefs.putInt(Prefs.KEY_CAPSULE_LEFT_DY, snapshot.capsuleLeftDy)
            prefs.putInt(Prefs.KEY_CAPSULE_RIGHT_DX, snapshot.capsuleRightDx)
            prefs.putInt(Prefs.KEY_CAPSULE_RIGHT_DY, snapshot.capsuleRightDy)
            prefs.putInt(Prefs.KEY_CAPSULE_LENGTH, snapshot.capsuleLength)
            prefs.putInt(Prefs.KEY_PERF_SCALE, snapshot.perfScale)
            prefs.putInt(Prefs.KEY_PERF_WEIGHT, snapshot.perfWeight)
            prefs.putInt(Prefs.KEY_GLYPH_HALF_PCT, (snapshot.glyphScale * 2).toInt())
            prefs.putInt(Prefs.KEY_GLYPH_DX, snapshot.glyphDx)
            prefs.putInt(Prefs.KEY_GLYPH_DY, snapshot.glyphDy)
            prefs.putInt(Prefs.KEY_PERF_MARGIN, snapshot.perfMargin)
            // A key missing from this list is re-pushed as its default after every
            // framework reconnect, so a chosen font would silently revert on the
            // next bind. This is the list DEVELOPMENT.md calls out for exactly that
            // reason.
            prefs.putString(Prefs.KEY_FONT_PATH, snapshot.fontPath)

            prefs.putBoolean(Prefs.KEY_ROLE_COLORS, snapshot.roleColors)
            prefs.putInt(Prefs.KEY_COLOR_CRITICAL_ON_DARK, snapshot.criticalOnDark)
            prefs.putInt(Prefs.KEY_COLOR_CRITICAL_ON_LIGHT, snapshot.criticalOnLight)
            prefs.putInt(Prefs.KEY_COLOR_CHARGING_ON_DARK, snapshot.chargingOnDark)
            prefs.putInt(Prefs.KEY_COLOR_CHARGING_ON_LIGHT, snapshot.chargingOnLight)
            prefs.putInt(Prefs.KEY_COLOR_LOW_ON_DARK, snapshot.lowOnDark)
            prefs.putInt(Prefs.KEY_COLOR_LOW_ON_LIGHT, snapshot.lowOnLight)
            prefs.putInt(Prefs.KEY_LOW_THRESHOLD, snapshot.lowThreshold)

            prefs.putInt(Prefs.KEY_RING_STROKE, snapshot.ringStroke)
            prefs.putInt(Prefs.KEY_ARC_STROKE, snapshot.arcStroke)
            prefs.putInt(Prefs.KEY_VALUE_SIZE, snapshot.valueSize)
            prefs.putInt(Prefs.KEY_VALUE_WEIGHT, snapshot.valueWeight)
            // The clock's own pair. No migration is needed here even though the two
            // keys are new: TrioSettings reads them with the value's size and weight
            // as the fallback, so writing the snapshot's own clockSize - which the
            // repository has already defaulted to the value's - reproduces exactly
            // the look an install had when the two readings shared one size.
            prefs.putInt(Prefs.KEY_CLOCK_SIZE, snapshot.clockSize)
            prefs.putInt(Prefs.KEY_CLOCK_WEIGHT, snapshot.clockWeight)
            prefs.putInt(Prefs.KEY_TYPE_SIZE, snapshot.typeSize)
            prefs.putInt(Prefs.KEY_OUT_TYPE_SIZE_DP, snapshot.outTypeSize)
            prefs.putInt(Prefs.KEY_OUT_SIGNAL_SIZE, snapshot.outSignalSize)
            prefs.putInt(Prefs.KEY_OUT_TYPE_MARGIN_LEFT, snapshot.outTypeMarginLeft)
            prefs.putInt(Prefs.KEY_OUT_TYPE_MARGIN_RIGHT, snapshot.outTypeMarginRight)
            prefs.putInt(Prefs.KEY_OUT_SIGNAL_MARGIN, snapshot.outSignalMargin)
            prefs.putInt(Prefs.KEY_TYPE_SUFFIX_SCALE, snapshot.typeSuffixScale)
            prefs.putInt(Prefs.KEY_TYPE_WEIGHT, snapshot.typeWeight)
            prefs.putInt(Prefs.KEY_TRACK_ALPHA, snapshot.trackAlpha)

            // Sent on connect as well as on write, because both are drawing sizes the
            // hooked process cannot re-derive: a value changed while the framework was
            // unbound would otherwise never reach SystemUI.
            prefs.putInt(Prefs.KEY_BOLT_SCALE, snapshot.boltScale)
            prefs.putInt(Prefs.KEY_WIFI_SCALE, snapshot.wifiScale)
            prefs.putBoolean(Prefs.KEY_TYPE_HIDE_ON_WIFI, snapshot.typeHideOnWifi)
            prefs.putBoolean(Prefs.KEY_CHARGING_SHOWS_VALUE, snapshot.chargingShowsValue)
            prefs.putBoolean(Prefs.KEY_LOW_SHOWS_VALUE, snapshot.lowShowsValue)
            prefs.putBoolean(Prefs.KEY_SHADE_NATIVE, snapshot.shadeNative)
            prefs.putBoolean(Prefs.KEY_SHADE_DETAILS, snapshot.shadeDetails)
            prefs.putInt(Prefs.KEY_SHADE_TOP, snapshot.shadeTop)
            prefs.putInt(Prefs.KEY_SHADE_BOTTOM, snapshot.shadeBottom)
            prefs.putInt(Prefs.KEY_SHADE_SIGNAL, snapshot.shadeSignal)
            prefs.putInt(Prefs.KEY_SHADE_TYPE, snapshot.shadeType)
            prefs.putBoolean(Prefs.KEY_CAPSULE_CENTERED, snapshot.capsuleCentered)
            prefs.putBoolean(Prefs.KEY_TYPE_ON_SIGNAL, snapshot.typeOnSignal)
            prefs.putBoolean(Prefs.KEY_INLINE_BOLT, snapshot.inlineBolt)
            prefs.putInt(Prefs.KEY_BOLT_MODE, snapshot.boltMode)
            prefs.putInt(Prefs.KEY_BOLT_GAP, snapshot.boltGap)
            prefs.putBoolean(Prefs.KEY_BOLT_ANIMATION, snapshot.boltAnimation)
            prefs.putInt(Prefs.KEY_COLOR_QUICK_ON_DARK, snapshot.quickOnDark)
            prefs.putInt(Prefs.KEY_COLOR_QUICK_ON_LIGHT, snapshot.quickOnLight)
            prefs.putInt(Prefs.KEY_DOT_SCALE, snapshot.dotScale)
            prefs.putString(Prefs.KEY_OUT_ORDER, Prefs.encodeOutOrder(snapshot.outOrder))

            prefs.putBoolean(Prefs.KEY_DEBUG_LOG, current.getBoolean(Prefs.KEY_DEBUG_LOG, Prefs.DEF_DEBUG_LOG))
        }
        notifyModule()
    }

    private fun writeBoolean(key: String, value: Boolean) {
        preferences().edit(commit = true) { putBoolean(key, value) }
        push { it.putBoolean(key, value) }
        notifyModule()
    }

    private fun writeInt(key: String, value: Int) {
        preferences().edit(commit = true) { putInt(key, value) }
        push { it.putInt(key, value) }
        notifyModule()
    }

    private fun writeString(key: String, value: String) {
        preferences().edit(commit = true) { putString(key, value) }
        push { it.putString(key, value) }
        notifyModule()
    }


    /**
     * Tells the hooked process to re-read the settings, carrying the whole
     * snapshot in the intent.
     *
     * <p>This is a second, callback-independent path: the framework's
     * remote-preference change callback is the intended mechanism, but it has
     * been observed to stop reaching SystemUI on device - the daemon database
     * held the new value while the status bar kept drawing the old one. The
     * broadcast is sent even when the service is not bound, because the hooked
     * process is up regardless and only needs the extras.
     *
     * <p>Delivery is asynchronous, so no ordering against [push] is needed; both
     * carry the same values.
     */
    private fun notifyModule() {
        runCatching {
            val intent = Intent(Prefs.ACTION_RELOAD)
                .setPackage(Prefs.SYSTEMUI_PACKAGE)
                .putExtras(TrioSettings.from(preferences(), density).toBundle())
            appContext.sendBroadcast(intent)
        }.onFailure { Log.w(TAG, "cannot notify the hooked process", it) }
    }

    /** Applies [block] to the framework's remote preferences, if connected. */
    private fun push(block: (SharedPreferences.Editor) -> Unit) {
        val bound = service
        if (bound == null) {
            // Not fatal: onServiceBind replays every value through
            // syncAllToFramework(), so the write is not lost. Logged because a
            // silent return here looks exactly like "live updates are broken".
            Log.w(TAG, "framework not bound, settings will sync on connect")
            return
        }
        runCatching {
            // Finish the write before notifying SystemUI about this snapshot.
            bound.getRemotePreferences(Prefs.NAME).edit(commit = true) { block(this) }
        }.onFailure { Log.e(TAG, "cannot push settings to framework", it) }
    }

    private companion object {
        const val TAG = "HyperDuo"
    }
}
