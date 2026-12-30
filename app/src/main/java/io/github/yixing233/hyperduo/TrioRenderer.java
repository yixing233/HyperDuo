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

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * Draws the "trio" glyph (battery ring + Wi-Fi arcs + signal dots + level indicator)
 * into a host view's canvas, in the 120x120 design space of {@link TrioGeometry}.
 */
final class TrioRenderer {

    private TrioRenderer() {
    }

    private static final Paint STROKE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint FILL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint TEXT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path BOLT = buildBolt();
    private static final Path CHARGE_MARK = buildChargeMark();
    private static final Path WIFI_DOT = buildWifiDot();
    private static final RectF ARC = new RectF();
    /** Scratch for the rectangular battery bar; rewritten every frame, never kept. */
    private static final Path RECT_BAR = new Path();
    /**
     * Scratch for the capsule's outline; rebuilt each pass because the gap the
     * dot rows cut changes with the stroke and with the mobile switch.
     */
    private static final Path CAPSULE = new Path();
    private static final RectF RECT_RECT = new RectF();
    /**
     * Scratch for the ink box {@link #textInkHeight} measures; never kept.
     *
     * <p>An {@link Rect}, not a {@code RectF}: the platform's only
     * {@code getTextBounds} overload that takes a box is
     * {@code getTextBounds(String, int, int, Rect)}, and it reports whole pixels.
     * The desktop shim used to declare a {@code RectF} variant, which made a
     * signature that does not exist on the device compile happily in the harness -
     * it built there and failed only against the real SDK.
     */
    private static final Rect TEXT_INK = new Rect();
    /**
     * Corner radii of the lit bar segment: rounded on the left so it follows the
     * track's capsule, square on the right so the level ends on a clean vertical
     * edge. Order is the {@link Path#addRoundRect} order - TL, TR, BR, BL.
     */
    private static final float[] RECT_RADII = new float[8];

    /**
     * Scratch for the fit transform {@link #designTransform} writes: scale, x, y.
     *
     * <p>Per thread, not shared, because {@code drawInto} recurses through the
     * layout methods while holding the values. A field would let the settings
     * preview and the hooked SystemUI view - separate processes, so a shared
     * field would be fine there - overwrite each other only if they ever shared
     * a thread, which the preview's own draw and the bar's draw can do on the
     * same UI thread inside one process. A ThreadLocal costs one lookup per
     * frame and removes a three-float allocation from every frame of the pull.
     */
    private static final ThreadLocal<float[]> TRANSFORM =
            new ThreadLocal<float[]>() {
                @Override
                protected float[] initialValue() {
                    return new float[3];
                }
            };

    /**
     * The height of the ink {@code text} actually paints at {@code size}, in the
     * same units.
     *
     * <p>Deliberately not {@code ascent + descent}. Those bounds describe the line
     * box a typesetter reserves - leading above the capitals, room below for
     * descenders - and a digits-only reading draws none of it. At 36pt the metrics
     * are 45 units against 26.3 units of ink, so using them to decide whether a line
     * fits makes every string look about 1.7x taller than it is, and the fit shrinks
     * it accordingly.
     *
     * <p>{@code getTextBounds} reports the real drawn extent, which is what "does
     * this fit in that slot" should be asking.
     */
    private static float textInkHeight(String text, float size) {
        TEXT.setTextSize(size);
        TEXT.getTextBounds(text, 0, text.length(), TEXT_INK);
        return TEXT_INK.bottom - TEXT_INK.top;
    }

    /**
     * A baseline that centres the drawn ink on the slot, given the one the font
     * metrics produce.
     *
     * <p>The metrics version puts the middle of {@code ascent..descent} on the slot
     * centre, but those bounds include the leading a face reserves above its
     * capitals and below its descenders. A digits-only reading draws none of that,
     * so its ink sits high - enough that a line fitted to its third still reached
     * into the arc above it.
     *
     * <p>{@code getTextBounds} reports the real ink box relative to the baseline,
     * which is the same space the font metrics use, so the correction is the
     * difference between the two centres. <b>Both are negative above the
     * baseline</b>: mixing in their absolute values, as an earlier version of this
     * did, adds {@code ascent + descent} instead of subtracting it and pushes the
     * baseline most of a line below the slot.
     */
    private static float inkCentredBaseline(String text, float size, float slotCentre) {
        if (text == null || text.isEmpty() || size <= 0f) {
            return slotCentre;
        }
        TEXT.setTextSize(size);
        TEXT.getTextBounds(text, 0, text.length(), TEXT_INK);
        // Both boxes are measured in the same space: y grows downward and the
        // baseline is 0, so `top`/`ascent` are negative. Their centres are therefore
        // comparable directly, and the baseline that centres the ink is the slot
        // centre minus that centre.
        //
        // The previous version mixed the metrics' (ascent + descent) with a baseline
        // built from (ascent - descent), i.e. two different reference points, which
        // pushed every string about 35 units - most of a line - below its slot.
        final float inkCentre = (TEXT_INK.top + TEXT_INK.bottom) * 0.5f;
        return slotCentre - inkCentre;
    }

    /**
     * The weight currently installed on {@link #TEXT}; -1 until first applied.
     *
     * <p>Cached against the installed face rather than per text role: the
     * percentage and the network type can carry different weights and both may
     * be drawn in the same frame, so a role-keyed cache would make the second
     * role skip a swap it still needs. With the shared default (700) this is
     * still zero swaps per frame.
     */
    private static int sTextWeight = -1;

    /**
     * Base face the weight is applied to. {@code Typeface.create(String, int)}
     * only takes a style bitmask, so a numeric weight has to go through the
     * {@code (Typeface, int, boolean)} overload with this as its family.
     */
    private static final Typeface TEXT_BASE = Typeface.create("sans-serif", Typeface.NORMAL);

    /**
     * Path of the font currently installed on {@link #TEXT}, or "" for the system
     * family. The request, not the outcome: see {@link #sFontFailed}.
     */
    private static volatile String sFontPath = "";

    /**
     * The loaded custom face, or null when none is in effect.
     *
     * <p>Held across frames on purpose. Loading a font reads and parses the file,
     * and {@link #applyWeight} runs inside {@code onDraw}; doing that work per
     * frame would be an IO and parse on the render thread, which is exactly what
     * the {@code sTextWeight} cache above exists to avoid. {@link #setFont}
     * refreshes it when - and only when - the setting actually changes.
     */
    private static volatile Typeface sFontFace;

    /**
     * The path whose load was last attempted and rejected, so a missing or
     * unreadable file is not re-read on every frame. Empty means "no failure
     * recorded".
     */
    private static volatile String sFontFailed = "";

    /**
     * Bumped on every font change, and compared by {@link #applyWeight} alongside
     * the weight so a swapped face is never skipped by an unchanged weight.
     */
    private static volatile int sFontGeneration;

    /**
     * Loads the user's font, or falls back to the system family.
     *
     * <p>Called from the settings-change path, never from a draw. Passing the same
     * path twice is free, which matters because the appearance is rebuilt on every
     * frame: the caller can just hand over what the settings say and let this
     * decide whether anything actually moved.
     *
     * <p>A file that cannot be read - deleted, truncated, or refused by the
     * platform - leaves the system face in place and is recorded, so the status
     * bar keeps working and the failure is not retried every frame. The next
     * different path clears that record and tries again.
     */
    static void setFont(String path) {
        final String want = path == null ? "" : path;
        final String current = sFontPath;
        if (want.equals(current)) {
            // Same request. A recorded failure for a path that is still the
            // request is deliberately not retried: the file may be unreadable for
            // a reason that does not change (a permissions mismatch, a directory),
            // and retrying per frame would spin on IO.
            return;
        }
        sFontPath = want;
        sFontFailed = "";
        sFontFace = null;
        sFontGeneration++;
        if (want.length() == 0) {
            return;
        }
        try {
            sFontFace = Typeface.createFromFile(want);
        } catch (Throwable t) {
            sFontFace = null;
            sFontFailed = want;
        }
    }

    /** Whether the current font request failed to load. For diagnostics. */
    static boolean fontFailed() {
        return sFontFailed.length() > 0;
    }

    /** The path {@link #setFont} was last asked for, "" when the system face is in use. */
    static String fontPath() {
        return sFontPath;
    }

    /**
     * Whether the glyph should embolden {@code weight} synthetically.
     *
     * <p>With the system family {@code Typeface.create(base, weight, false)} has
     * nine real weights to choose from and no help is needed. A user-supplied file
     * usually carries one, so asking for 700 and 300 returns the same face and the
     * weight sliders appear dead. Synthetic emboldening restores a visible
     * difference on the same threshold the platform itself uses for "bold", and
     * because every draw path measures its text <em>after</em> this is applied, the
     * wider synthetic face is what the fit math sees - the digits cannot overflow
     * the space they were sized for.
     */
    static boolean fakeBoldFor(int weight) {
        return sFontFace != null && weight >= FAKE_BOLD_FROM;
    }

    /** The weight at or above which a custom face is emboldened synthetically. */
    private static final int FAKE_BOLD_FROM = 600;

    /**
     * The font generation {@link #applyWeight} last installed on {@link #TEXT}.
     *
     * <p>Paired with {@link #sTextWeight} so the cache cannot confuse "the same
     * weight" with "the same face": a font swap leaves the weight alone, and on
     * the weight test alone the swap would be skipped.
     */
    private static int sTextGeneration = -1;

    static {
        STROKE.setStyle(Paint.Style.STROKE);
        STROKE.setStrokeCap(Paint.Cap.ROUND);
        STROKE.setStrokeJoin(Paint.Join.ROUND);
        FILL.setStyle(Paint.Style.FILL);
        TEXT.setStyle(Paint.Style.FILL);
        TEXT.setTextAlign(Paint.Align.CENTER);
        TEXT.setLetterSpacing(TrioGeometry.VALUE_LETTER_SPACING);
    }

    // ------------------------------------------------------------------ public

    static void draw(Canvas canvas, View host, TrioState s) {
        draw(canvas, host, s, TrioConfig.get());
    }

    /**
     * Draws the glyph with the user's current settings. The text size is applied
     * here rather than in the static initialiser so a live settings change is
     * picked up by the very next frame.
     */
    static void draw(Canvas canvas, View host, TrioState s, TrioSettings cfg) {
        drawState(canvas, host.getWidth(), host.getHeight(), s, cfg);
    }

    /**
     * The same frame for a caller that has a canvas of its own instead of a host
     * view to measure - {@code GlyphDrawable} hands the icon view's own bounds
     * through, and the slot it paints into can be asked for nothing else.
     */
    static void drawState(Canvas canvas, int w, int h, TrioState s, TrioSettings cfg) {
        drawState(canvas, w, h, s, cfg, null);
    }

    /** One short transition per host. Initial attachment and idle frames do no animation work. */
    static final class ChargeMotion {
        private int target = -1;
        private long start;
        private float from, fromQuick;
        float amount, quick;

        void reset() { target = -1; amount = quick = 0f; }

        static boolean enabled(TrioSettings cfg) {
            return cfg.boltAnimation && cfg.trioStyle != Prefs.STYLE_RECT
                    && cfg.boltMode != Prefs.BOLT_FOLLOW && cfg.boltMode != Prefs.BOLT_NATIVE;
        }

        boolean update(boolean charging, boolean fast, long now) {
            int next = !charging ? 0 : fast ? 2 : 1;
            if (target != next) {
                start = target < 0 ? now - 250L : now;
                from = amount;
                fromQuick = quick;
                target = next;
            }
            float t = clamp01((now - start) / (charging ? 200f : 150f));
            float eased = t * t * (3f - 2f * t);
            amount = from + ((charging ? 1f : 0f) - from) * eased;
            quick = charging ? fromQuick + ((fast ? 1f : 0f) - fromQuick) * eased : fromQuick;
            return t < 1f;
        }
    }

    /** Capture moving parts in design coordinates, leaving only accessory ink on the canvas. */
    static final class MorphParts {
        final float[] transform = new float[3];
        final float[] dotX = new float[8], dotY = new float[8], radius = new float[2];
        final int[] active = new int[2];
        float valueX, baseline, size, topGap, bottomGap;
        float boltX, boltY, boltHeight, boltGap;
        int boltColor, outlineColor;

        void value(float x, float y, float em) {
            valueX = x;
            baseline = y;
            size = em;
        }

        void dot(int row, int index, float x, float y, float r, int lit) {
            dotX[4 * row + index] = x;
            dotY[4 * row + index] = y;
            radius[row] = r;
            active[row] = lit;
        }
    }

    static void drawState(Canvas canvas, int w, int h, TrioState s, TrioSettings cfg, MorphParts parts) {
        if (w <= 0 || h <= 0 || s == null || cfg == null) {
            return;
        }
        drawInto(canvas, w, h, s.level, s.charging, s.quickCharging, s.powerSave, s.low,
                s.wifiPresent ? s.wifiLevel : -1, s.mobileLevel, s.slotLevels, s.mobileType,
                s.foreground(), cfg, true, s.wifiPresent, true, parts,
                parts == null ? s.chargeFrame(cfg) : null);
    }

    /**
     * Renders the glyph into any canvas of the given size. Kept free of
     * {@link View} so the settings app can preview the exact same drawing code
     * instead of a hand-maintained copy of it.
     */
    static void drawInto(Canvas canvas, int w, int h, int level, boolean charging,
                         boolean powerSave, boolean low, int wifiLevel, int mobileLevel,
                         int fg, TrioSettings cfg) {
        drawInto(canvas, w, h, level, charging, false, powerSave, low, wifiLevel, mobileLevel,
                null, null, fg, cfg, true);
    }

    /**
     * @param quickCharging {@code true} while the host reports a fast charger;
     *   only the bolt's colour changes, never its shape or size.
     * @param slotLevels the per-SIM signal levels by slot - SIM 1 first - or
     *   {@code null} when the caller has none, which keeps the single row.
     * @param clearWhenDone {@code true} when this glyph owns the whole canvas
     *   (the hooked view case); {@code false} when drawing onto a canvas that
     *   already holds the settings app's background.
     */
    static void drawInto(Canvas canvas, int w, int h, int level, boolean charging,
                         boolean quickCharging, boolean powerSave, boolean low,
                         int wifiLevel, int mobileLevel, int[] slotLevels, String mobileType,
                         int fg, TrioSettings cfg, boolean clearWhenDone) {
        // Connected, not merely readable: a live signal of 0 is a weak connection, and -1
        // is "no reading" rather than "no Wi-Fi". Neither answers the question the
        // network-type suppression asks. Inferred here so no caller has to know.
        drawInto(canvas, w, h, level, charging, quickCharging, powerSave, low,
                wifiLevel, mobileLevel, slotLevels, mobileType, fg, cfg, clearWhenDone,
                wifiLevel >= 0);
    }

    /**
     * The same, told outright whether Wi-Fi is CONNECTED.
     *
     * <p>{@code wifiConnected} is separate from {@code wifiLevel} on purpose. The level is
     * a signal strength: 0 means a live but weak link, and -1 means this frame has no
     * reading at all - which is also what an unconnected device reports. Deciding a
     * connection from it conflated three states, and the settings preview (a fixed scene,
     * which always carries a level) then read as "Wi-Fi is up" in every scene but one.
     */
    static void drawInto(Canvas canvas, int w, int h, int level, boolean charging,
                         boolean quickCharging, boolean powerSave, boolean low,
                         int wifiLevel, int mobileLevel, int[] slotLevels, String mobileType,
                         int fg, TrioSettings cfg, boolean clearWhenDone,
                         boolean wifiConnected) {
        drawInto(canvas, w, h, level, charging, quickCharging, powerSave, low, wifiLevel,
                mobileLevel, slotLevels, mobileType, fg, cfg, clearWhenDone, wifiConnected, false, null, null);
    }

    static void drawInto(Canvas canvas, int w, int h, int level, boolean charging,
                         boolean quickCharging, boolean powerSave, boolean low,
                         int wifiLevel, int mobileLevel, int[] slotLevels, String mobileType,
                         int fg, TrioSettings cfg, boolean clearWhenDone,
                         boolean wifiConnected, boolean liveHost, MorphParts parts, ChargeMotion motion) {
        if (w <= 0 || h <= 0 || cfg == null) {
            return;
        }
        // Resolve what is on screen once, here, from the single rule source. The
        // layout methods below read positions off it instead of re-deriving the
        // switches themselves, which is what used to let the two arrangements
        // drift apart - and let the documentation drift from both.
        final TrioAppearance appearance = TrioAppearance.of(cfg);
        // The capsule's length belongs to the frame: every horizontal quantity below reads it
        // through TrioGeometry, and setting it here - once, before anything is drawn - is what
        // keeps the outline, the fill, the cells and the hit boxes on one shape.
        TrioGeometry.setCapsuleLength(appearance.capsuleLength);
        // The transform is asked for rather than worked out here, because the
        // settings screen's tappable zones have to land on the very pixels this
        // drawing lands on. Two copies of the fit - one to draw with and one to
        // hit-test with - is precisely how a hot spot drifts off the thing it
        // names. See designTransform.
        final float[] transform = parts == null ? TRANSFORM.get() : parts.transform;
        final float charge = motion != null ? motion.amount : charging ? 1f : 0f;
        if (!designTransform(w, h, appearance, transform, liveHost, charge)) {
            return;
        }
        final float scale = transform[0];
        // Both callers - the hooked view and the settings preview - come through
        // here, so this one line is enough to keep the loaded face in step with
        // the setting. The call is free when nothing changed; the load it may
        // trigger happens only on the frame a new path arrives, never per frame.
        setFont(appearance.fontPath);
        // The two arrangements have different ink extents, so each is fitted to
        // the host view with its own box.
        final boolean rect = appearance.rect;
        final boolean capsule = appearance.capsule;

        if (clearWhenDone) {
            // The native onDraw only clears the canvas on its non-legacy path
            // (MiuiBatteryMeterIconView.onDraw L543-544). On the legacy path it just
            // calls super.onDraw and returns, so the framework's battery drawable
            // would show through underneath the glyph. Clear unconditionally: our
            // glyph is the sole content of this view either way.
            canvas.drawColor(0, PorterDuff.Mode.CLEAR);
        }

        final float quick = motion != null ? motion.quick : quickCharging ? 1f : 0f;
        final int indicator = chargeColor(appearance, fg, quick);
        int role = roleColor(appearance, level, charging, powerSave, low, fg);
        if (appearance.integratedBolt() || appearance.boltMode == Prefs.BOLT_COLOR) {
            int base = roleColor(appearance, level, false, powerSave, low, fg);
            boolean colorOnly = appearance.boltMode == Prefs.BOLT_COLOR;
            if (colorOnly || (appearance.roleColors && !powerSave && !low
                    && level > appearance.lowThreshold && level >= TrioGeometry.CRITICAL_LEVEL)) {
                role = blend(base, indicator, charge);
            }
        }
        if (parts != null) parts.outlineColor = role;

        // A slot with no reading counts as absent, so a single-SIM device - or a
        // poll that has not answered yet - is not mistaken for a second SIM.
        final int[] slots = (slotLevels != null && slotLevels.length >= TrioState.SIM_SLOTS)
                ? slotLevels : null;
        final int sims = (slots == null) ? 0
                : (slots[0] >= 0 ? 1 : 0) + (slots[1] >= 0 ? 1 : 0);

        final int save = canvas.save();
        canvas.translate(transform[1], transform[2]);
        canvas.scale(scale, scale);

        if (capsule) {
            drawCapsuleLayout(canvas, level, charging, quickCharging, wifiLevel, mobileLevel, mobileType,
                    slots, sims, role, fg, appearance, wifiConnected, parts, charge, indicator);
        } else if (rect) {
            drawRectLayout(canvas, level, charging, quickCharging, wifiLevel, mobileLevel,
                    slots, sims, mobileType, role, fg, appearance, wifiConnected);
        } else {
            TrioAppearance.Ring ring = appearance.ring(level, charging, wifiLevel, mobileType,
                    sims, wifiConnected);
            drawFreeRing(canvas, level, quickCharging, wifiLevel, mobileLevel, slots, mobileType,
                    role, fg, appearance, ring, parts, charge, indicator);
        }

        if (appearance.boltMode == Prefs.BOLT_OUTSIDE && charge > 0f) {
            float right = capsule ? TrioGeometry.CAP_INK_X + TrioGeometry.capInkW()
                    : TrioGeometry.INK_X + TrioGeometry.INK_W;
            float cy = capsule ? (TrioGeometry.CAP_TOP + TrioGeometry.CAP_BOTTOM) * .5f : TrioGeometry.B_CY;
            float height = appearance.outsideHeight();
            float cx = right + (appearance.outsideWidth() - height * BOLT_ASPECT * .5f) * charge;
            chargeMark(canvas, parts, cx, cy, height * charge, indicator);
        }

        canvas.restoreToCount(save);
    }

    /**
     * Measure once at a fixed size. Integer bounds sampled at each slider
     * step used to make 42 draw smaller than 41. The cap depends only on the
     * text and layout, so increasing the request can never reduce the fit.
     */
    private static float fitRingText(Canvas canvas, String text, float requested, int suffixScale,
                                     int zone, int stroke, TrioAppearance.Ring ring) {
        final float reference = 256f;
        final float h = Math.max(1f, textInkHeight(text, reference)) / reference;
        final float w = Math.max(1f, measureType(text, reference, suffixScale)) / reference;
        float room = TrioGeometry.zoneTextRoomH(zone);
        if (zone != 1) {
            return Math.min(requested, Math.min(room / h, TrioGeometry.openingChord(zone, stroke) / w));
        }
        // Condensed labels still belong to the centre band. Leave one unit
        // at either cut for font hinting. Percentages may use empty openings.
        if (ring.parts[1] != Prefs.PART_VALUE) {
            room = Math.min(room, TrioGeometry.ZONE_CUT_BOTTOM - TrioGeometry.ZONE_CUT_TOP - 2f);
        }
        final float cy = TrioGeometry.zoneTextCy(1, stroke);
        if (ring.parts[0] != Prefs.PART_NONE && !Prefs.isSignalRow(ring.parts[0])) {
            room = Math.min(room, 2f * (cy - TrioGeometry.ZONE_CUT_TOP));
        }
        if (ring.parts[2] != Prefs.PART_NONE && !Prefs.isSignalRow(ring.parts[2])) {
            room = Math.min(room, 2f * (TrioGeometry.ZONE_CUT_BOTTOM - cy));
        }
        // At their widest span the end beads are closer to the centre than the
        // other two. Keep a two-unit gap even at maximum dot scale.
        if (Prefs.isSignalRow(ring.parts[0]) || Prefs.isSignalRow(ring.parts[2])) {
            final float reach = TrioGeometry.B_R * (float) Math.cos(
                    Math.toRadians(TrioGeometry.BEAD_SPAN_DEG / 2f)) - TrioGeometry.maxBeadR();
            room = Math.min(room, 2f * (reach - Math.abs(cy - TrioGeometry.B_CY) - 2f));
        }
        // Keep existing type and clock settings unchanged. Above 44, allow the
        // text to grow taller even when a wide label already fills the chord.
        final float aspect;
        if (ring.parts[1] == Prefs.PART_VALUE) {
            aspect = text.length() == 2 ? 0.8f : 1f;
        } else {
            aspect = requested > 44f ? Math.max(0.72f, 44f / requested) : 1f;
        }
        final float minWidth = w * aspect;
        // Test the two outer corners against the inner radius. Solve
        // (w*s/2)^2 + (h*s/2 + offset)^2 = radius^2 for the maximum size s.
        final float offset = Math.abs(cy - TrioGeometry.B_CY);
        final float radius = TrioGeometry.B_R - stroke * 0.5f - 1.5f;
        final float sum = minWidth * minWidth + h * h;
        final float cap = 2f * ((float) Math.sqrt(sum * radius * radius - minWidth * minWidth * offset * offset)
                - h * offset) / sum;
        final float size = Math.min(requested, Math.min(room / h, cap));
        if (aspect < 1f) {
            final float edge = offset + size * h * 0.5f;
            final float chord = 2f * (float) Math.sqrt(Math.max(0f, radius * radius - edge * edge));
            if (w * size > chord) canvas.scale(chord / (w * size), 1f);
        }
        return size;
    }

    private static int blend(int from, int to, float t) {
        if (t <= 0f) return from;
        if (t >= 1f) return to;
        int color = 0;
        for (int shift = 0; shift < 32; shift += 8) {
            int a = (from >>> shift) & 255;
            color |= Math.round(a + (((to >>> shift) & 255) - a) * t) << shift;
        }
        return color;
    }

    private static int chargeColor(TrioAppearance a, int fg, float quick) {
        if (!a.roleColors && a.boltMode != Prefs.BOLT_COLOR) return fg;
        boolean dark = isDarkBackground(fg);
        return blend(dark ? a.chargingOnDark : a.chargingOnLight,
                dark ? a.quickOnDark : a.quickOnLight, quick);
    }

    // All custom placements share this silhouette so the shade can move it without a crossfade.
    private static final float BOLT_ASPECT = TrioAppearance.BOLT_ASPECT;

    /** A compact, rounded zigzag in a 12 by 20 box, centered on the origin. */
    private static Path buildChargeMark() {
        Path p = new Path();
        p.moveTo(2.65f, -9.55f);
        p.quadTo(3.95f, -10.65f, 3.55f, -8.7f);
        p.lineTo(2.05f, -2.95f);
        p.quadTo(1.9f, -2.35f, 2.55f, -2.35f);
        p.lineTo(5.05f, -2.35f);
        p.quadTo(6.65f, -2.35f, 5.62f, -.9f);
        p.lineTo(-2.65f, 9.55f);
        p.quadTo(-3.95f, 10.65f, -3.55f, 8.7f);
        p.lineTo(-2.05f, 2.95f);
        p.quadTo(-1.9f, 2.35f, -2.55f, 2.35f);
        p.lineTo(-5.05f, 2.35f);
        p.quadTo(-6.65f, 2.35f, -5.62f, .9f);
        p.close();
        return p;
    }

    static void drawChargeMark(Canvas c, float x, float y, float height, int color) {
        if (height <= 0f) return;
        int save = c.save();
        c.translate(x, y);
        c.scale(height * BOLT_ASPECT / 12f, height / 20f);
        FILL.setColor(color);
        c.drawPath(CHARGE_MARK, FILL);
        c.restoreToCount(save);
    }

    private static void chargeMark(Canvas c, MorphParts parts, float x, float y, float h, int color) {
        if (parts == null) drawChargeMark(c, x, y, h, color);
        else {
            parts.boltX = x;
            parts.boltY = y;
            parts.boltHeight = h;
            parts.boltColor = color;
        }
    }

    private static float contourHeight(TrioAppearance a, float amount) {
        float base = a.ring ? 30f : 20f;
        // Ease past the resting size once, staying within the same host bounds.
        float pop = amount * (1f + .55f * (1f - amount) * amount * amount * 2f);
        return base * a.boltScaleFactor() * pop;
    }

    /** Half the missing arc, including round caps. Keep the original path length for level. */
    private static float sideAngle(TrioAppearance a, float h, float amount, float stroke) {
        float radius = a.ring ? TrioGeometry.B_R : TrioGeometry.CAP_RADIUS;
        return capCutAngle(h * .5f + (a.boltGap + stroke * .5f) * amount, radius);
    }

    private static float contour(Canvas c, MorphParts parts, TrioAppearance a, float h,
                                 float amount, float right, float cy, float stroke, int color) {
        if (h <= 0f) return 0f;
        float half = h * BOLT_ASPECT * .5f;
        float x = Math.min(right, right + stroke * .5f - half);
        chargeMark(c, parts, x, cy, h, color);
        if (parts != null) {
            float radius = a.ring ? TrioGeometry.B_R : TrioGeometry.CAP_RADIUS;
            parts.boltGap = radius * (float) Math.toRadians(sideAngle(a, h, amount, stroke));
        }
        return Math.max(0f, right - stroke * .5f - x + half + 2f * amount);
    }

    /** Explicit slots share the editor's thirds and fit ink on BOTH axes. */
    private static void drawFreeRing(Canvas c, int level, boolean quickCharging, int wifiLevel,
                                     int mobileLevel, int[] levels, String type, int role, int fg,
                                     TrioAppearance a, TrioAppearance.Ring r, MorphParts parts,
                                     float charge, int indicator) {
        boolean inline = a.boltMode == Prefs.BOLT_INLINE && r.valueInCentre && charge > 0f;
        float mark = a.boltMode == Prefs.BOLT_CONTOUR || (a.boltMode == Prefs.BOLT_INLINE && !inline)
                ? contourHeight(a, charge) : 0f;
        float inset = contour(c, parts, a, mark, charge, TrioGeometry.B_CX + TrioGeometry.B_R,
                TrioGeometry.B_CY, a.ringStroke, indicator);
        if (parts == null) {
            drawBattery(c, level, role, fg, a, r.gapStart(), r.gapEnd(), r.sweep(), r.arcStart(),
                    mark > 0f ? sideAngle(a, mark, charge, a.ringStroke) : 0f);
        } else {
            float unit = TrioGeometry.B_R * (float) Math.PI / 360f;
            parts.topGap = unit * (r.gapEnd() - r.gapStart()) * r.sweep();
            parts.bottomGap = unit * (360f - r.sweep());
        }
        for (int z = 0; z < 3; z++) {
            final int part = r.parts[z];
            if (part == Prefs.PART_NONE) continue;
            final float cx = TrioGeometry.B_CX;
            final float cy = TrioGeometry.ZONE_CY[z];
            final float width = 78f - a.ringStroke;
            final float height = z == 0 ? TrioGeometry.DOT_BOX_TOP
                    : z == 1 ? TrioGeometry.DOT_BOX_CENTRE : TrioGeometry.DOT_BOX_BOTTOM;
            final int save = c.save();
            c.translate(cx, cy);
            if (part == Prefs.PART_WIFI) {
                // The reference bounds include the default stroke. Extra thickness
                // must count before scaling, otherwise the arcs escape their slot.
                final float extra = Math.max(0f, a.arcStroke - TrioGeometry.W_STROKE);
                // The slot fit, then the user's own size inside it.
                final float scale = Math.min(width / (TrioGeometry.W_INK_W + extra),
                        height / (TrioGeometry.W_INK_H + extra)) * a.wifiScaleFactor();
                c.scale(scale, scale);
                c.translate(-TrioGeometry.W_CX, -TrioGeometry.W_INK_CY);
                drawWifiArcs(c, wifiLevel, fg, a);
            } else if (part == Prefs.PART_BOLT) {
                // The bolt is fitted to its slot, then multiplied by the user's size. The
                // product is NOT re-clamped to the slot: a user asking for a bigger bolt
                // wants it bigger, and the slot is a third of the ring rather than a hard
                // edge. Only the ink centre stays pinned, so growing is symmetric.
                final float fit = Math.min(width / 15f, height / TrioGeometry.BOLT_INK_H);
                final float scale = fit * a.boltScaleFactor();
                c.scale(scale, scale);
                c.translate(-TrioGeometry.BOLT_CX_REF, -TrioGeometry.BOLT_INK_CY);
                FILL.setColor(quickCharging ? TrioGeometry.QUICK_CHARGE : fg);
                c.drawPath(BOLT, FILL);
            } else if (part == Prefs.PART_MOBILE
                    || part == Prefs.PART_SIM_1 || part == Prefs.PART_SIM_2) {
                // All three are the same drawing: one row of four level beads. They
                // differ only in which reading feeds them - PART_MOBILE is the aggregate
                // meter, the two SIM parts are the individual cards.
                //
                // The row is drawn by ONE routine regardless of which part it is, and
                // that routine already shapes itself by the third it sits in: beads
                // threaded onto the ring's opening at the top and bottom, a compact
                // horizontal row in the middle. Drawing PART_MOBILE through a separate
                // straight-line path was what made "move the signal to the top" turn
                // into a flat row inside a round ring.
                final int rowLevel = part == Prefs.PART_MOBILE
                        ? mobileLevel
                        : (levels == null ? -1 : levels[part == Prefs.PART_SIM_1 ? 0 : 1]);
                final int active = rowLevel < 0 ? 0 : Math.min(4, rowLevel);
                // The user's size multiplies the reference bead; the opening's room still
                // caps it, so a large setting stops growing rather than overrunning the
                // arc's caps. See TrioGeometry.arcRowDotR's four-argument form.
                drawArcDotRow(c, active, z,
                        TrioGeometry.arcRowDotR(z, a.ringStroke, width, a.dotScaleFactor()),
                        fg, a, parts);
            } else {
                final String text = part == Prefs.PART_VALUE ? String.valueOf(level)
                        : part == Prefs.PART_TYPE ? type : TrioState.sClockText;
                if (text != null && !text.isEmpty()) {
                    final int weight = part == Prefs.PART_VALUE ? a.valueWeight
                            : part == Prefs.PART_TYPE ? a.typeWeight : a.clockWeight;
                    final float requested = part == Prefs.PART_VALUE
                            ? (z == 1 ? a.valueSize : a.valueEndSize)
                            : part == Prefs.PART_TYPE ? a.typeSize : a.clockSize;
                    applyWeight(weight);
                    final int suffixScale = part == Prefs.PART_TYPE ? a.typeSuffixScale : 100;
                    if (z == 1 && inline) {
                        c.restoreToCount(save);
                        float y = TrioGeometry.zoneTextCy(1, a.ringStroke);
                        float edge = Math.abs(y - TrioGeometry.B_CY) + 20f;
                        float radius = TrioGeometry.B_R - a.ringStroke * .5f - 2f;
                        float room = 2f * (float) Math.sqrt(Math.max(0f, radius * radius - edge * edge));
                        drawChargeGroup(c, parts, text, requested, cx, y, room, 40f,
                                SlotAlign.CENTRE, fg, indicator, a, charge);
                        continue;
                    }
                    if (z == 1 && r.inlineBolt) {
                        drawInlineCharge(c, text, requested, fg, quickCharging, a, parts);
                        c.restoreToCount(save);
                        continue;
                    }
                    float limit = requested;
                    if (z == 1 && inset > 0f) {
                        float widthLimit = 2f * (TrioGeometry.B_R - a.ringStroke * .5f - inset);
                        limit = fitSize(text, requested, widthLimit);
                    }
                    final float fitted = fitRingText(c, text, limit, suffixScale, z, a.ringStroke, r);
                    final float slotCentre = TrioGeometry.zoneTextCy(z, a.ringStroke)
                            - TrioGeometry.ZONE_CY[z];
                    final float baseline = inkCentredBaseline(text, fitted, slotCentre);
                    if (part == Prefs.PART_TYPE) drawType(c, text, 0f, baseline, fitted, fg, a);
                    else if (parts != null && part == Prefs.PART_VALUE) parts.value(cx, cy + baseline, fitted);
                    else {
                        TEXT.setTextAlign(Paint.Align.CENTER);
                        TEXT.setTextSize(fitted);
                        TEXT.setColor(fg);
                        c.drawText(text, 0f, baseline, TEXT);
                    }
                }
            }
            c.restoreToCount(save);
        }
    }

    private static float inlineHeight(String text, float size, TrioAppearance a, float amount) {
        return textInkHeight(text, size) * .85f * a.boltScaleFactor() * amount;
    }

    private static float groupWidth(String text, float size, TrioAppearance a, float amount) {
        applyWeight(a.valueWeight);
        return measureType(text, size, 100) + inlineHeight(text, size, a, amount) * BOLT_ASPECT
                + a.boltGap * amount;
    }

    // Fit digits, space and bolt as a unit. Capture both anchors in global design coordinates.
    private static void drawChargeGroup(Canvas c, MorphParts parts, String text, float size,
                                        float x, float y, float room, float height, SlotAlign align,
                                        int fg, int indicator, TrioAppearance a, float amount) {
        if (size <= 0f || room <= 0f) return;
        float width = groupWidth(text, size, a, amount);
        float mark = inlineHeight(text, size, a, amount);
        float fit = Math.min(1f, Math.min(room / width, height / Math.max(1f,
                Math.max(textInkHeight(text, size), mark))));
        if (align == SlotAlign.LEFT) x += width * fit * .5f;
        if (align == SlotAlign.RIGHT) x -= width * fit * .5f;
        float digits = x - (mark * BOLT_ASPECT + a.boltGap * amount) * fit * .5f;
        TEXT.setTextAlign(Paint.Align.CENTER);
        float baseline = inkCentredBaseline(text, size * fit, y);
        if (parts != null) parts.value(digits, baseline, size * fit);
        else {
            TEXT.setColor(fg);
            c.drawText(text, digits, baseline, TEXT);
        }
        chargeMark(c, parts, x + (width - mark * BOLT_ASPECT) * fit * .5f, y, mark * fit, indicator);
    }

    /** Legacy inline_bolt keeps its original size and placement. */
    private static void drawInlineCharge(Canvas c, String text, float requested, int fg,
                                         boolean quickCharging, TrioAppearance a, MorphParts parts) {
        final float h = Math.min(40f, textInkHeight(text, requested));
        final float cy = TrioGeometry.zoneTextCy(1, a.ringStroke);
        final float radius = TrioGeometry.B_R - a.ringStroke * 0.5f - 2f;
        final float edge = Math.abs(cy - TrioGeometry.B_CY) + h * 0.5f;
        final float chord = 2f * (float) Math.sqrt(Math.max(0f, radius * radius - edge * edge));
        final float scale = h * Math.min(1f, a.boltScaleFactor()) / TrioGeometry.BOLT_INK_H;
        final float bolt = scale * TrioGeometry.BOLT_INK_W;
        final float gap = 3f;
        final float size = fitSize(text, Math.min(requested, h * 256f / textInkHeight(text, 256f)),
                chord - bolt - gap);
        final float width = measureType(text, size, 100);
        final float y = cy - TrioGeometry.ZONE_CY[1];
        TEXT.setTextAlign(Paint.Align.CENTER);
        TEXT.setColor(fg);
        float x = -(bolt + gap) / 2f;
        float baseline = inkCentredBaseline(text, size, y);
        if (parts != null) parts.value(TrioGeometry.B_CX + x, TrioGeometry.ZONE_CY[1] + baseline, size);
        else c.drawText(text, x, baseline, TEXT);
        c.translate((width + gap) / 2f, y);
        c.scale(scale, scale);
        c.translate(-TrioGeometry.BOLT_CX_REF, -TrioGeometry.BOLT_INK_CY);
        FILL.setColor(quickCharging ? TrioGeometry.QUICK_CHARGE : fg);
        c.drawPath(BOLT, FILL);
    }

    /**
     * One card's four level dots, laid along the ring's own curve.
     *
     * <p>Drawn on the arc that passes through the slot, concentric with the battery
     * ring, rather than on a horizontal line. The shipped level dots already bend
     * ({@link TrioGeometry#DOTS} is 104.2, 111.2, 111.7, 105.8 - lowest in the
     * middle), and a placed card that drew a straight row would read as a foreign
     * shape inside a round glyph.
     *
     * <p>Which way the curve bends depends on where the third sits. A row in the
     * bottom third belongs to the ring's lower opening and bows <em>downward</em>,
     * matching {@code DOTS}; a row in the top third belongs to the 12 o'clock
     * opening and bows the other way, so it stays concentric instead of dipping
     * toward the ring centre. The middle third has no opening of its own, so its row
     * follows the ring's side curvature and bows toward the centre.
     *
     * <p>The sagitta is derived from the arc's radius rather than picked: for a chord
     * of half-width {@code w} on a circle of radius {@code R}, the rise is
     * {@code R - sqrt(R^2 - w^2)}. That way the row is always a genuine arc - widen
     * it and it bends more, shrink it and it flattens - exactly as a real slice of
     * the ring would.
     *
     * @param active   how many of the four dots are lit, 0..4
     * @param zone     {@code 0} top, {@code 1} middle, {@code 2} bottom
     * @param radius   dot radius, already fitted to the slot
     */
    private static void drawArcDotRow(Canvas c, int active, int zone, float radius,
                                      int fg, TrioAppearance a, MorphParts parts) {
        final int inactive = withAlpha(fg, a.trackAlpha);
        if (zone == 1) {
            // The middle third is not a notch: the ring runs past it on both sides, so
            // there is no bare arc to thread beads onto. It keeps the row it has always
            // had - four dots in a horizontal line, centred in the slot.
            final float step = radius * 3f;
            for (int dot = 0; dot < 4; dot++) {
                FILL.setColor(dot < active ? fg : inactive);
                float dx = (dot - 1.5f) * step;
                if (parts != null) parts.dot(0, dot, TrioGeometry.B_CX + dx, TrioGeometry.ZONE_CY[zone], radius, active);
                else c.drawCircle(dx, 0f, radius, FILL);
            }
            return;
        }
        // In the top and bottom thirds the dots are threaded onto the arc's own centre
        // line, inside the notch where the ring carries no ink - so a bead as thick as
        // the ring reads as the outline cut into segments. Positioning them inside the
        // glyph instead was the earlier mistake: it made the dots shrink as the stroke
        // grew, which is backwards.
        //
        // Placed in the RING's frame, then converted back into this zone's local space
        // (the caller has already translated to (B_CX, ZONE_CY[z])).
        final float rho = TrioGeometry.B_R;
        // The bare arc this row sits in: the 12 o'clock notch above, the ring's own
        // opening below. Both are GAP_WIDTH_DEG wide.
        final float openingRad = (float) Math.toRadians(TrioGeometry.GAP_WIDTH_DEG);
        // Angular inset for the arc's cap plus the end bead's own radius, and a further
        // unit so the two antialiased edges do not meet.
        final float inset = (radius + a.ringStroke * 0.5f + 1f) / rho;
        final float halfAngle = Math.max(0f, openingRad * 0.5f - inset);
        // The row keeps its own span and does NOT grow with the opening: the notch is
        // deliberately wider than the four beads need, so the arc's ends stand clear of
        // them. Spreading the beads to fill whatever the opening allows would cancel
        // that - the further the ends moved, the further the beads would follow, and the
        // clearance would never change.
        //
        // BEAD_SPAN_DEG is the span the four beads occupy, independent of the notch.
        final float beadHalfAngle = (float) Math.toRadians(TrioGeometry.BEAD_SPAN_DEG * 0.5f);
        final float halfCentreAngle = Math.min(halfAngle, beadHalfAngle);
        for (int dot = 0; dot < 4; dot++) {
            final float t = (dot - 1.5f) / 1.5f;
            final float angle = t * halfCentreAngle;
            // Top third: the notch straddles 12 o'clock, above the ring centre.
            // Bottom third: the opening straddles 6 o'clock, below it.
            final float sign = zone == 2 ? 1f : -1f;
            final float ringX = TrioGeometry.B_CX + rho * (float) Math.sin(angle);
            final float ringY = TrioGeometry.B_CY + sign * rho * (float) Math.cos(angle);
            FILL.setColor(dot < active ? fg : inactive);
            if (parts != null) parts.dot(zone / 2, dot, ringX, ringY, radius, active);
            else c.drawCircle(ringX - TrioGeometry.B_CX, ringY - TrioGeometry.ZONE_CY[zone], radius, FILL);
        }
    }

    /**
     * The rectangular arrangement: two columns of four level dots, the top slot
     * between them, the enlarged percentage below that, and the battery bar
     * across the bottom.
     *
     * <p>Draw order is back to front and does not depend on which slot is used,
     * because none of the pieces overlap: the bar and the dots are the frame, and
     * the value never reaches either.
     *
     * <p>This arrangement has no notch and no ring centre, so the centring switch
     * means nothing here - and {@link TrioAppearance} already says so, which is
     * what lets the settings screen explain the switch's scope instead of
     * silently ignoring it.
     */
    private static void drawRectLayout(Canvas canvas, int level, boolean charging,
                                       boolean quickCharging, int wifiLevel, int mobileLevel,
                                       int[] slotLevels, int sims, String mobileType, int role,
                                       int fg, TrioAppearance a, boolean wifiConnected) {
        final TrioAppearance.Rect r = a.rect(level, charging, wifiLevel, mobileType, sims,
                wifiConnected);
        if (r.dots) {
            drawRectDots(canvas, mobileLevel, slotLevels, r.dual, fg, a);
        }
        drawRectBatteryBar(canvas, level, role, fg, a);

        // One slot at the top, and only one thing in it. The bolt outranks the
        // arcs exactly as it does in the ring arrangement, and the arcs outrank
        // the network type, which shares that slot rather than claiming a second
        // line of its own.
        if (r.bolt) {
            drawRectBolt(canvas, quickCharging ? TrioGeometry.QUICK_CHARGE : fg, a);
        } else if (r.wifi) {
            drawRectWifi(canvas, wifiLevel, fg, a);
        } else if (r.type) {
            drawRectType(canvas, mobileType, fg, a);
        }

        if (r.value) {
            drawRectValue(canvas, level, fg, a);
        }
    }

    // ---------------------------------------------------------- capsule layout

    /**
     * The capsule arrangement: a stadium outline that <em>is</em> the battery
     * gauge, broken at 12 and 6 o'clock by two four-dot rows, with the time on
     * the left inside and the percentage, the arcs or the bolt on the right.
     *
     * <p>Track and charge follow the same path. A full battery needs only one pass:
     * painting a second translucent stroke would darken the outline.
     *
     * <p>Nothing here competes for space the way the ring's notch does: the
     * interior is a fixed two-slot strip, so {@code valueCentred} has nothing to
     * move and the readings simply sit side by side.
     */
    private static void drawCapsuleLayout(Canvas canvas, int level, boolean charging,
                                          boolean quickCharging, int wifiLevel, int mobileLevel, String mobileType,
                                          int[] slotLevels, int sims, int role, int fg,
                                          TrioAppearance a, boolean wifiConnected, MorphParts parts,
                                          float charge, int indicator) {
        final float stroke = a.ringStroke * TrioGeometry.CAP_STROKE_RATIO;
        final TrioAppearance.Capsule cap =
                a.capsule(level, charging, wifiLevel, mobileType, sims, wifiConnected);
        final int left = cap.parts[TrioZones.Zone.LEFT.ordinal()];
        final int right = cap.parts[TrioZones.Zone.CENTRE.ordinal()];
        final int middle = cap.parts[TrioZones.Zone.MIDDLE.ordinal()];
        final boolean inline = a.boltMode == Prefs.BOLT_INLINE && charge > 0f
                && (right == Prefs.PART_VALUE || middle == Prefs.PART_VALUE || left == Prefs.PART_VALUE);
        float mark = a.boltMode == Prefs.BOLT_CONTOUR || (a.boltMode == Prefs.BOLT_INLINE && !inline)
                ? contourHeight(a, charge) : 0f;
        float side = mark > 0f ? sideAngle(a, mark, charge, stroke) : 0f;
        float inset = contour(canvas, parts, a, mark, charge, TrioGeometry.capRight(),
                (TrioGeometry.CAP_TOP + TrioGeometry.CAP_BOTTOM) * .5f, stroke, indicator);
        inset = Math.max(0f, inset - TrioGeometry.capTextInset());

        // The track first, in full, then the charged part over it. `level < 0` is
        // "no reading yet" and fills nothing: painting a whole outline would claim
        // a full battery on a device that had simply not answered.
        STROKE.setStrokeWidth(stroke);
        STROKE.setStyle(Paint.Style.STROKE);
        // One reach per opening, because the two openings no longer necessarily hold the
        // same thing: a dot row is only as wide as its four beads, a reading is as wide as
        // its own ink. The outline is cut back by whichever is there, so a reading sits in a
        // gap the stroke does not run through - which is what makes it legible rather than
        // lost against the line it was drawn over.
        final float topReach = openingReach(cap, TrioZones.Zone.TOP, stroke, level, mobileType, a);
        final float bottomReach =
                openingReach(cap, TrioZones.Zone.BOTTOM, stroke, level, mobileType, a);
        if (parts != null) {
            float straight = (TrioGeometry.capRight() - TrioGeometry.CAP_LEFT) / 2f - TrioGeometry.CAP_RADIUS;
            parts.topGap = openingLength(topReach, straight);
            parts.bottomGap = openingLength(bottomReach, straight);
        } else {
            buildCapsuleOutline(CAPSULE, topReach, bottomReach, 1f, side);
            STROKE.setColor(level >= 100 ? role : withAlpha(fg, a.trackAlpha));
            canvas.drawPath(CAPSULE, STROKE);

            if (level > 0 && level < 100) {
                buildCapsuleOutline(CAPSULE, topReach, bottomReach, level / 100f, side);
                STROKE.setColor(role);
                canvas.drawPath(CAPSULE, STROKE);
            }
        }

        if (cap.dots) {
            drawCapsuleDots(canvas, mobileLevel, slotLevels, cap.dual, stroke, fg, a, cap, parts);
        }

        final String clock = TrioState.sClockText;
        final String value = cap.value ? String.valueOf(level) : null;
        final float height = TrioGeometry.capTextMaxSize(stroke);
        final float leftSize = capsuleTextSize(left, height, true, a);
        final float rightSize = capsuleTextSize(right, height, false, a);
        final String leftText = capsuleText(left, clock, value, mobileType);
        final String rightText = capsuleText(right, clock, value, mobileType);

        final float cy = TrioGeometry.capInteriorCy(stroke);
        if (middle != Prefs.PART_NONE || a.capsuleCentered) {
            // The middle stays on the axis while 5G, 5GA and Wi-Fi trade places.
            final float x0 = TrioGeometry.capTextLeft(stroke);
            final float x1 = TrioGeometry.capTextRight(stroke) - inset;
            final float mid = (x0 + x1) * 0.5f;
            final float gap = TrioGeometry.CAP_TEXT_GAP;
            final boolean three = middle != Prefs.PART_NONE;
            final boolean single = !three && (left == Prefs.PART_NONE || right == Prefs.PART_NONE);
            final float room = x1 - x0;
            final float cell = single ? room : three ? (room - 2f * gap) / 3f : (room - gap) / 2f;
            if (three) {
                final boolean alone = left == Prefs.PART_NONE && right == Prefs.PART_NONE;
                drawCenteredCell(canvas, middle, capsuleText(middle, clock, value, mobileType),
                        capsuleTextSize(middle, height, false, a), mid, cy, alone ? room : cell,
                        0f, stroke, quickCharging, wifiLevel, fg, a, parts,
                        inline && right != Prefs.PART_VALUE ? charge : 0f, indicator);
            }
            drawCenteredCell(canvas, left, leftText, leftSize, x0 + cell / 2f, cy + a.capsuleLeftDy,
                    cell, a.capsuleLeftDx, stroke, quickCharging, wifiLevel, fg, a, parts,
                    inline && right != Prefs.PART_VALUE && middle != Prefs.PART_VALUE ? charge : 0f, indicator);
            drawCenteredCell(canvas, right, rightText, rightSize, x1 - cell / 2f, cy + a.capsuleRightDy,
                    cell, a.capsuleRightDx, stroke, quickCharging, wifiLevel, fg, a, parts,
                    inline ? charge : 0f, indicator);
        } else {
            final boolean groupRight = inline && right == Prefs.PART_VALUE;
            final boolean groupLeft = inline && !groupRight;
            final float lw = groupLeft ? groupWidth(leftText, leftSize, a, charge)
                    : capsuleTextWidth(left, leftText, leftSize, a);
            final float rw = groupRight ? groupWidth(rightText, rightSize, a, charge)
                    : capsuleTextWidth(right, rightText, rightSize, a);
            final float widths = lw + rw;
            final float room = TrioGeometry.capReadingTrackWidth(stroke) - inset
                    + a.capsuleRightDx - a.capsuleLeftDx
                    - capsuleIconWidth(left, stroke, a) - capsuleIconWidth(right, stroke, a);
            final float scale = widths > 0f && widths > room ? Math.max(0f, room) / widths : 1f;
            float lx = TrioGeometry.capLeftIconCx(stroke, left) + a.capsuleLeftDx;
            float rx = TrioGeometry.capRightIconCx(stroke, right) + a.capsuleRightDx - inset;
            if (groupLeft) drawChargeGroup(canvas, parts, leftText, leftSize, lx, cy + a.capsuleLeftDy,
                    lw * scale, height, SlotAlign.LEFT, fg, indicator, a, charge);
            else drawCapsuleCell(canvas, left, leftText, leftSize * scale, SlotAlign.LEFT,
                    lx, cy + a.capsuleLeftDy,
                    stroke, quickCharging, wifiLevel, fg, a, parts);
            if (groupRight) drawChargeGroup(canvas, parts, rightText, rightSize, rx, cy + a.capsuleRightDy,
                    rw * scale, height, SlotAlign.RIGHT, fg, indicator, a, charge);
            else drawCapsuleCell(canvas, right, rightText, rightSize * scale, SlotAlign.RIGHT,
                    rx, cy + a.capsuleRightDy,
                    stroke, quickCharging, wifiLevel, fg, a, parts);
        }

        for (int zone = 0; zone <= 2; zone += 2) {
            final int part = cap.parts[zone];
            if (part == Prefs.PART_NONE) continue;
            final String text = capsuleText(part, clock, value, mobileType);
            final float size = capsuleTextSize(part, TrioGeometry.capOpeningTextEm(stroke), false, a);
            final float width = capsuleTextWidth(part, text, size, a);
            final float limit = TrioGeometry.capOpeningWidth();
            drawCapsuleCell(canvas, part, text, width > limit ? size * limit / width : size,
                    SlotAlign.CENTRE, TrioGeometry.CAP_INK_X + TrioGeometry.capInkW() * 0.5f,
                    TrioGeometry.capOpeningCy(zone == 0, stroke), stroke, quickCharging, wifiLevel, fg, a, parts);
        }
    }

    private static float capsuleWidth(int part, String text, float size, float stroke, TrioAppearance a) {
        if (part == Prefs.PART_WIFI) {
            return (TrioGeometry.W_INK_W + Math.max(0f, a.arcStroke - TrioGeometry.W_STROKE))
                    * TrioGeometry.capWifiScale(stroke) * a.wifiScaleFactor();
        }
        if (part == Prefs.PART_BOLT) {
            return TrioGeometry.BOLT_INK_W * TrioGeometry.capBoltScale(stroke) * a.boltScaleFactor();
        }
        return capsuleTextWidth(part, text, size, a);
    }

    private static void drawCenteredCell(Canvas c, int part, String text, float size, float x, float y,
                                         float room, float dx, float stroke, boolean quick, int wifi,
                                         int fg, TrioAppearance a, MorphParts parts,
                                         float inline, int indicator) {
        if (part == Prefs.PART_NONE || room <= 0f) return;
        boolean group = part == Prefs.PART_VALUE && inline > 0f;
        final float width = group ? groupWidth(text, size, a, inline) : capsuleWidth(part, text, size, stroke, a);
        if (width <= 0f) return;
        // Fit first. A saved nudge on a shorter capsule may only use the leftover room.
        final float scale = Math.min(1f, room / width);
        final float slack = Math.max(0f, (room - width * scale) / 2f);
        float centre = x + Math.max(-slack, Math.min(dx, slack));
        if (group) {
            drawChargeGroup(c, parts, text, size, centre, y, room, TrioGeometry.capTextMaxSize(stroke),
                    SlotAlign.CENTRE, fg, indicator, a, inline);
            return;
        }
        if (parts != null && part == Prefs.PART_VALUE) {
            parts.value(centre, y + size * scale * TrioGeometry.CAP_HEIGHT_RATIO * .5f, size * scale);
            return;
        }
        final int save = c.save();
        c.translate(centre, y);
        c.scale(scale, scale);
        drawCapsuleCell(c, part, text, size, SlotAlign.CENTRE, 0f, 0f, stroke, quick, wifi, fg, a, null);
        c.restoreToCount(save);
    }

    private static String capsuleText(int part, String clock, String value, String type) {
        switch (part) {
            case Prefs.PART_CLOCK: return clock;
            case Prefs.PART_VALUE: return value;
            case Prefs.PART_TYPE: return type;
            default: return null;
        }
    }

    private static float capsuleTextSize(int part, float height, boolean left, TrioAppearance a) {
        final int setting;
        switch (part) {
            case Prefs.PART_CLOCK: setting = a.clockSize; break;
            case Prefs.PART_VALUE: setting = a.valueSize; break;
            case Prefs.PART_TYPE:
                // Keep the shipped left label aligned with the default percentage.
                setting = left && a.typeSize == Prefs.DEF_TYPE_SIZE ? Prefs.DEF_VALUE_SIZE : a.typeSize;
                break;
            default: return 0f;
        }
        return Math.min(setting * TrioGeometry.CAP_TEXT_SCALE, height);
    }

    private static int capsuleWeight(int part, TrioAppearance a) {
        return part == Prefs.PART_CLOCK ? a.clockWeight
                : part == Prefs.PART_TYPE ? a.typeWeight : a.valueWeight;
    }

    private static float capsuleTextWidth(int part, String text, float size, TrioAppearance a) {
        if (text == null || text.isEmpty()) return 0f;
        applyWeight(capsuleWeight(part, a));
        return measureType(text, size, part == Prefs.PART_TYPE ? a.typeSuffixScale : 100);
    }

    /** From the anchor to the inner tip, including any extra user scaling about the icon centre. */
    private static float capsuleIconWidth(int part, float stroke, TrioAppearance a) {
        if (part == Prefs.PART_WIFI) {
            return TrioGeometry.W_INK_W * TrioGeometry.capWifiScale(stroke)
                    * (1f + a.wifiScaleFactor()) * 0.5f;
        }
        if (part == Prefs.PART_BOLT) {
            return TrioGeometry.BOLT_INK_W * TrioGeometry.capBoltScale(stroke)
                    * (1f + a.boltScaleFactor()) * 0.5f;
        }
        return 0f;
    }

    private static void drawCapsuleCell(Canvas c, int part, String text, float size,
                                        SlotAlign align, float cx, float cy, float stroke,
                                        boolean quickCharging, int wifiLevel, int fg, TrioAppearance a, MorphParts parts) {
        if (part == Prefs.PART_WIFI) {
            drawCapsuleWifi(c, stroke, wifiLevel, fg, a, cx, cy);
        } else if (part == Prefs.PART_BOLT) {
            drawCapsuleBolt(c, stroke, quickCharging ? TrioGeometry.QUICK_CHARGE : fg, a, cx, cy);
        } else if (text != null && !text.isEmpty() && size > 0f) {
            applyWeight(capsuleWeight(part, a));
            final float baseline = cy + size * TrioGeometry.CAP_HEIGHT_RATIO * 0.5f;
            if (parts != null && part == Prefs.PART_VALUE) {
                float half = capsuleTextWidth(part, text, size, a) / 2f;
                parts.value(cx + (align == SlotAlign.LEFT ? half : align == SlotAlign.RIGHT ? -half : 0f),
                        baseline, size);
            } else if (part == Prefs.PART_TYPE) {
                drawType(c, text, cx, baseline, size, fg, a, align);
            } else {
                TEXT.setTextSize(size);
                TEXT.setColor(fg);
                alignFor(align);
                c.drawText(text, cx, baseline, TEXT);
            }
        }
    }

    /**
     * The stadium outline, with a gap cut at the top and bottom centre where the
     * dot rows cross it.
     *
     * <p>Two open subpaths, because that is what the shape is once the rows
     * interrupt it: top-centre-right 閳?top-right run 閳?right cap 閳?
     * bottom-right run 閳?bottom-centre-right, and its mirror. Each cap is two
     * quarter-circle cubics, using the usual circle-to-Bezier constant.
     *
     * <p>With {@code reach} at zero the two subpaths meet on the centre line and
     * the outline reads as continuous, which is the case when the rows are off.
     */
    /**
     * How far the outline is cut back at one opening: the half-width of whatever that opening
     * draws.
     *
     * <p>A dot row is fixed - four beads on their own pitch - but a reading is not: "73" and
     * "100" and "5GA" are three different widths, and a gap cut for the widest of them would
     * leave the line interrupted across half the capsule for the narrowest. So the reach is
     * measured per frame from the piece that band actually holds, and zero when it holds
     * nothing - in which case the outline closes, which is what an empty opening is.
     *
     * <p>This is the third term {@link TrioGeometry#capDotReach} documents: the stroke inks a
     * semicircle of radius {@code stroke / 2} past its cut end, so the clearance has to be
     * carried on top of the piece's own half-span.
     */
    private static float openingReach(TrioAppearance.Capsule cap, TrioZones.Zone band,
                                      float stroke, int level, String type, TrioAppearance a) {
        if (cap == null) {
            return 0f;
        }
        if (cap.dotsIn(band)) {
            return TrioGeometry.capDotReach(stroke);
        }
        // A cell that draws nothing. The LEFT cell is deliberately not routed here:
        // it has its own centre and its own dispatcher, because it is the one cell
        // whose x is not the bands' shared centre.
        final int part = cap.parts[band.ordinal()];
        if (part == Prefs.PART_NONE) {
            return 0f;
        }
        return TrioGeometry.capPieceReach(part, level, type, stroke,
                TrioGeometry.capOpeningTextRoomH(stroke))
                + TrioGeometry.capDotClearance() + stroke * 0.5f;
    }

    /**
     * Walk clockwise from the left edge of the bottom opening. One stroke per pass
     * gives the straights and arcs true joins instead of overlapping round caps (#62).
     * A wide opening on a short capsule cuts into the arc itself. Counting a negative
     * straight here used to leave a grey tail even at 100% (#58).
     */
    private static void buildCapsuleOutline(Path p, float topReach, float bottomReach,
                                            float fraction, float sideAngle) {
        final float r = TrioGeometry.CAP_RADIUS;
        final float top = TrioGeometry.CAP_TOP;
        final float bottom = TrioGeometry.CAP_BOTTOM;
        final float left = TrioGeometry.CAP_LEFT + r;
        final float right = TrioGeometry.capRight() - r;
        final float half = (right - left) * 0.5f;
        final float upper = Math.max(0f, half - topReach);
        final float lower = Math.max(0f, half - bottomReach);
        final float cutTop = capCutAngle(topReach - half, r);
        final float cutBottom = capCutAngle(bottomReach - half, r);
        final float sweep = 180f - cutTop - cutBottom;
        final float arc = (float) Math.toRadians(sweep) * r;
        final float side = lower + arc + upper;
        float remaining = fraction >= 1f ? Float.POSITIVE_INFINITY : 2f * side * fraction;

        p.reset();
        if (lower > 0f) {
            p.moveTo(left + lower, bottom);
            p.lineTo(left + lower - Math.min(lower, remaining), bottom);
            remaining -= lower;
        }
        if (remaining <= 0f || arc <= 0f) return;
        ARC.set(left - r, top, left + r, bottom);
        p.arcTo(ARC, 90f + cutBottom, sweep * Math.min(1f, remaining / arc), lower == 0f);
        remaining -= arc;
        if (remaining <= 0f) return;
        if (upper > 0f) {
            p.lineTo(left + Math.min(upper, remaining), top);
            remaining -= upper;
            if (remaining <= 0f) return;
            if (topReach > 0f) p.moveTo(right - upper, top);
            p.lineTo(right - upper + Math.min(upper, remaining), top);
            remaining -= upper;
        }
        if (remaining <= 0f) return;
        ARC.set(right - r, top, right + r, bottom);
        float start = 270f + cutTop;
        float end = start + sweep * Math.min(1f, remaining / arc);
        if (sideAngle <= 0f) {
            p.arcTo(ARC, start, end - start, upper == 0f);
        } else {
            float before = Math.min(end, 360f - sideAngle);
            float after = Math.max(start, 360f + sideAngle);
            if (before > start) p.arcTo(ARC, start, before - start, upper == 0f);
            if (end > after) p.arcTo(ARC, after, end - after, true);
        }
        remaining -= arc;
        if (remaining > 0f && lower > 0f) {
            p.lineTo(right - Math.min(lower, remaining), bottom);
        }
        if (fraction >= 1f && topReach == 0f && bottomReach == 0f && sideAngle == 0f) p.close();
    }

    private static float openingLength(float reach, float straight) {
        float r = TrioGeometry.CAP_RADIUS;
        return Math.min(reach, straight) + r * (float) Math.toRadians(capCutAngle(reach - straight, r));
    }

    private static float capCutAngle(float overhang, float radius) {
        return overhang <= 0f ? 0f
                : (float) Math.toDegrees(Math.asin(Math.min(1f, overhang / radius)));
    }

    /**
     * The two four-dot rows, riding the outline's own centreline so a dot sits
     * exactly in the gap it interrupts.
     *
     * <p>Unlit steps are drawn too, at {@code trackAlpha}: the outline has a gap
     * there, and leaving it empty would read as a break in the line rather than
     * as an empty step.
     */
    /**
     * The two openings' dot rows, each drawn only if its band holds one.
     *
     * <p>The two rows used to be drawn together, gated by the mobile switch alone. They are
     * separate placements now - {@link TrioAppearance.Capsule#dotsIn} - so a capsule can draw
     * SIM 1 above and nothing below, which is what a user who removed the bottom row asked
     * for. The <b>outline's</b> gap is still cut at both openings while any row exists (see
     * {@code buildCapsuleOutline}'s reach), because a stroke interrupted on one side only
     * reads as damage rather than as a row between two segments.
     */
    static int capsuleRowLevel(int source, int[] levels, int fallback) {
        if (levels != null && levels.length >= 2 && (source == Prefs.PART_SIM_1 || source == Prefs.PART_SIM_2)) {
            return levels[source == Prefs.PART_SIM_1 ? 0 : 1];
        }
        return fallback;
    }

    private static void drawCapsuleDots(Canvas c, int level, int[] slotLevels, boolean dual,
                                        float stroke, int fg, TrioAppearance a,
                                        TrioAppearance.Capsule cap, MorphParts parts) {
        final boolean topRow = cap == null || cap.dotsIn(TrioZones.Zone.TOP);
        final boolean bottomRow = cap == null || cap.dotsIn(TrioZones.Zone.BOTTOM);
        final int top = capsuleRowLevel(cap.topSignal, slotLevels,
                dual && slotLevels != null ? slotLevels[0] : level);
        final int bottom = capsuleRowLevel(cap.bottomSignal, slotLevels,
                dual && slotLevels != null ? slotLevels[1] : level);
        final int inactive = withAlpha(fg, a.trackAlpha);
        final int topActive = top < 0 ? 0 : Math.min(TrioGeometry.RECT_DOT_ROWS, top);
        final int bottomActive = bottom < 0 ? 0 : Math.min(TrioGeometry.RECT_DOT_ROWS, bottom);
        final float topY = TrioGeometry.capDotTopY();
        final float bottomY = TrioGeometry.capDotBottomY();
        final float first = TrioGeometry.capDotCx() - TrioGeometry.CAP_DOT_PITCH * 1.5f;
        FILL.setStyle(Paint.Style.FILL);

        for (int i = 0; i < TrioGeometry.RECT_DOT_ROWS; i++) {
            final float x = first + i * TrioGeometry.CAP_DOT_PITCH;
            if (topRow) {
                FILL.setColor(i < topActive ? fg : inactive);
                if (parts != null) parts.dot(0, i, x, topY, TrioGeometry.CAP_DOT_R, topActive);
                else c.drawCircle(x, topY, TrioGeometry.CAP_DOT_R, FILL);
            }
            if (bottomRow) {
                FILL.setColor(i < bottomActive ? fg : inactive);
                if (parts != null) parts.dot(1, i, x, bottomY, TrioGeometry.CAP_DOT_R, bottomActive);
                else c.drawCircle(x, bottomY, TrioGeometry.CAP_DOT_R, FILL);
            }
        }
    }

    /** The Wi-Fi group moved and scaled into a capsule cell centred on {@code (cx, cy)}. */
    private static void drawCapsuleWifi(Canvas c, float stroke, int level, int fg,
                                        TrioAppearance a, float cx, float cy) {
        // The user's size multiplies the fit, and the placement below is recomputed from the
        // product: offset = centre - reference * scale only stays centred while the scale it
        // was derived from is the scale being drawn.
        final float scale = TrioGeometry.capWifiScale(stroke) * a.wifiScaleFactor();
        final int save = c.save();
        // The caller hands over the CENTRE this cell wants, so the group is placed by
        // subtracting its own ink centre - not by rewriting the right-hand slot's offset.
        // The old expression anchored on capRightCx and then shifted by (cx - capRightCx),
        // which cancels out but only while cx is a CENTRE; once the left cell started
        // passing its own edge it put the arcs half a glyph off.
        c.translate(cx - TrioGeometry.W_CX * scale,
                cy - TrioGeometry.W_INK_CY * scale);
        c.scale(scale, scale);
        drawWifiArcs(c, level, fg, a);
        c.restoreToCount(save);
    }

    /**
     * The charging bolt, in a capsule cell centred on {@code (cx, cy)}.
     *
     * <p>The cell's own fit is the base; the user's size multiplies inside that room. The
     * offsets are recomputed from the resulting scale rather than added to the existing
     * pair, because {@code offset = centre - reference * scale} only keeps the ink centred
     * while the scale it was derived from is the scale being drawn.
     */
    private static void drawCapsuleBolt(Canvas c, float stroke, int color, TrioAppearance a,
                                        float cx, float cy) {
        final float factor = a.boltScaleFactor();
        final float scale = TrioGeometry.capBoltScale(stroke) * factor;
        final int save = c.save();
        c.translate(cx - TrioGeometry.BOLT_CX_REF * scale,
                cy - TrioGeometry.BOLT_INK_CY * scale);
        c.scale(scale, scale);
        FILL.setStyle(Paint.Style.FILL);
        FILL.setColor(color);
        c.drawPath(BOLT, FILL);
        c.restoreToCount(save);
    }

    // ------------------------------------------------------ rectangular pieces

    /**
     * The two mirrored dot columns. Both carry the same level: MIUI's own meter
     * is one column, and drawing two of them is what makes the arrangement
     * symmetrical around the text rather than a list of items on one side.
     *
     * <p>In the dual-SIM reading that symmetry becomes the point: the columns are
     * already two, so the left one reports SIM 1 and the right one SIM 2 - each
     * column being one SIM's four steps, the same shape MIUI's own meter has.
     *
     * @param slotLevels per-SIM levels, or {@code null} to repeat {@code level}
     */
    private static void drawRectDots(Canvas c, int level, int[] slotLevels, boolean dual,
                                     int fg, TrioAppearance a) {
        final int left = (dual && slotLevels != null) ? slotLevels[0] : level;
        final int right = (dual && slotLevels != null) ? slotLevels[1] : level;
        final int inactive = withAlpha(fg, a.trackAlpha);
        final int leftActive = left < 0 ? 0 : Math.min(TrioGeometry.RECT_DOT_ROWS, left);
        final int rightActive = right < 0 ? 0 : Math.min(TrioGeometry.RECT_DOT_ROWS, right);
        for (int i = 0; i < TrioGeometry.RECT_DOT_ROWS; i++) {
            final float y = TrioGeometry.RECT_DOT_TOP + i * TrioGeometry.RECT_DOT_STEP;
            FILL.setColor(i < leftActive ? fg : inactive);
            c.drawCircle(TrioGeometry.RECT_DOT_LX, y, TrioGeometry.RECT_DOT_R, FILL);
            FILL.setColor(i < rightActive ? fg : inactive);
            c.drawCircle(TrioGeometry.RECT_DOT_RX, y, TrioGeometry.RECT_DOT_R, FILL);
        }
    }

    /**
     * The battery bar: the track as one capsule across the full width, then the
     * lit part on top of it.
     *
     * <p>The lit part is rounded on the left and square on the right, so its head
     * follows the track's cap while its tail stays a vertical edge wherever the
     * level happens to fall - a capsule at both ends would read as a pill that
     * shrinks, not as a bar that fills. The radii are clamped by the platform when
     * the segment is shorter than the corner, so a low level cannot draw a knot.
     *
     * <p>The thickness still comes from {@code ringStroke}: it is the one stroke
     * setting, and the settings screen relabels that row "bar thickness" for this
     * arrangement. A second key would only add a row that is inert in whichever
     * arrangement the user is not looking at.
     */
    private static void drawRectBatteryBar(Canvas c, int level, int role, int fg,
                                          TrioAppearance a) {
        final float left = TrioGeometry.RECT_BAR_LEFT;
        final float right = TrioGeometry.RECT_BAR_RIGHT;
        final float r = a.ringStroke * 0.5f;
        final float top = TrioGeometry.RECT_BAR_CY - r;
        final float bottom = TrioGeometry.RECT_BAR_CY + r;

        FILL.setColor(withAlpha(fg, a.trackAlpha));
        RECT_RECT.set(left, top, right, bottom);
        c.drawRoundRect(RECT_RECT, r, r, FILL);

        if (level <= 0) {
            return;
        }
        final float cut = left + (right - left) * clamp01(level / 100f);
        RECT_RECT.set(left, top, cut, bottom);
        RECT_RADII[0] = r;
        RECT_RADII[1] = r;
        RECT_RADII[2] = 0f;
        RECT_RADII[3] = 0f;
        RECT_RADII[4] = 0f;
        RECT_RADII[5] = 0f;
        RECT_RADII[6] = r;
        RECT_RADII[7] = r;
        RECT_BAR.reset();
        RECT_BAR.addRoundRect(RECT_RECT, RECT_RADII, Path.Direction.CW);
        FILL.setColor(role);
        c.drawPath(RECT_BAR, FILL);
    }

    /** The Wi-Fi group moved into the top slot; the arcs themselves are unchanged. */
    private static void drawRectWifi(Canvas c, int level, int fg, TrioAppearance a) {
        final int save = c.save();
        c.translate(TrioGeometry.rectWifiOffsetX(), TrioGeometry.rectWifiOffsetY(a.arcStroke));
        final float rectScale = TrioGeometry.RECT_WIFI_SCALE * a.wifiScaleFactor();
        c.scale(rectScale, rectScale);
        drawWifiArcs(c, level, fg, a);
        c.restoreToCount(save);
    }

    private static void drawRectBolt(Canvas c, int color, TrioAppearance a) {
        final int save = c.save();
        final float factor = a.boltScaleFactor();
        c.translate(TrioGeometry.rectBoltOffsetX(factor), TrioGeometry.rectBoltOffsetY(factor));
        c.scale(TrioGeometry.BOLT_SCALE * factor, TrioGeometry.BOLT_SCALE * factor);
        FILL.setColor(color);
        c.drawPath(BOLT, FILL);
        c.restoreToCount(save);
    }

    /**
     * The network type in the top slot, between the dot columns.
     *
     * <p>Sized against {@link TrioGeometry#RECT_TYPE_SCALE} like the percentage
     * is against its own, so the two read as a pair, and shrunk by
     * {@link #fitSize} if the slot is too narrow for it.
     */
    private static void drawRectType(Canvas c, String type, int fg, TrioAppearance a) {
        final float requested = a.typeSize * TrioGeometry.RECT_TYPE_SCALE;
        applyWeight(a.typeWeight);
        final float size = fitSize(type, requested, TrioGeometry.RECT_TEXT_CLEAR, a.typeSuffixScale);
        drawType(c, type, TrioGeometry.RECT_VALUE_X, TrioGeometry.RECT_TYPE_BASELINE, size, fg, a);
    }

    /** The percentage, in the middle of the arrangement and at its own scale. */
    private static void drawRectValue(Canvas c, int level, int fg, TrioAppearance a) {
        final String text = String.valueOf(level);
        final float requested = a.valueSize * TrioGeometry.RECT_VALUE_SCALE;
        applyWeight(a.valueWeight);
        final float size = fitSize(text, requested, TrioGeometry.RECT_TEXT_CLEAR);
        TEXT.setTextSize(size);
        TEXT.setColor(fg);
        c.drawText(text, TrioGeometry.RECT_VALUE_X, TrioGeometry.RECT_VALUE_BASELINE, TEXT);
    }

    /**
     * The colour of the lit part of the ring and the value text.
     *
     * <p>Priority: critical battery, then power-save/low battery, then charging,
     * then the framework's own foreground. {@code isDarkBackground(fg)} tells
     * which variant of a role colour to use: a light icon colour means the status
     * bar is dark, so the light-background variant applies.
     */
    static int roleColor(TrioAppearance a, int level, boolean charging,
                         boolean powerSave, boolean low, int fg) {
        if (a == null || !a.roleColors) {
            return fg;
        }
        final boolean dark = isDarkBackground(fg);
        if (level >= 0 && level < TrioGeometry.CRITICAL_LEVEL) {
            return dark ? a.criticalOnDark : a.criticalOnLight;
        }
        if (powerSave || low || (level >= 0 && level <= a.lowThreshold)) {
            return dark ? a.lowOnDark : a.lowOnLight;
        }
        if (charging) {
            return dark ? a.chargingOnDark : a.chargingOnLight;
        }
        return fg;
    }

    // ----------------------------------------------------------------- battery

    private static void drawBattery(Canvas c, int level, int role, int fg,
                                    TrioAppearance a, float gapStart, float gapEnd,
                                    float sweep, float start, float sideAngle) {
        STROKE.setStrokeWidth(a.ringStroke);

        STROKE.setColor(withAlpha(fg, a.trackAlpha));
        batteryRing(c, 0f, 1f, gapStart, gapEnd, sweep, start, sideAngle);

        if (level > 0) {
            STROKE.setColor(role);
            batteryRing(c, 0f, Math.min(1f, level / 100f), gapStart, gapEnd, sweep, start, sideAngle);
        }
    }

    /**
     * Draws the open battery arc from progress {@code from} to {@code to},
     * skipping the segment hidden behind the top gap.
     *
     * <p>Both ends are progress of the arc that is <em>actually drawn</em>, not
     * of the full path: the two segments the mouth leaves behind divide the
     * level between them, so 50% ends exactly where the left segment does and
     * the mouth never consumes any of it. Measuring over the whole path instead
     * made the level stand still across the entire width of the mouth - the
     * right half did not start filling until the level had climbed past 67%.
     *
     * <p>{@code sweep}/{@code start} are passed in rather than read from
     * {@link TrioGeometry}, because the arc's angular span depends on whether anything
     * occupies the bottom of the ring this frame - see {@code bottomOpen}.
     */
    private static void batteryRing(Canvas c, float from, float to, float gapStart, float gapEnd,
                                    float sweep, float start, float sideAngle) {
        from = clamp01(from);
        to = clamp01(to);
        if (to <= from) {
            return;
        }
        final float mouthStart = clamp01(gapStart);
        final float mouthEnd = clamp01(gapEnd);
        // Path length that actually carries ink; the level is spread over it.
        final float drawn = mouthStart + (1f - mouthEnd);
        if (drawn <= 0f) {
            return;
        }
        final float visibleFrom = from * drawn;
        final float visibleTo = to * drawn;
        // First segment: visible progress [0, mouthStart] is path [0, mouthStart].
        final float firstEnd = Math.min(visibleTo, mouthStart);
        if (firstEnd > visibleFrom) {
            arcByProgress(c, visibleFrom, firstEnd, TrioGeometry.B_CX, TrioGeometry.B_CY,
                    TrioGeometry.B_R, sweep, start, sideAngle);
        }
        // Second segment: visible progress (mouthStart, drawn] is path (mouthEnd, 1].
        final float secondFrom = Math.max(visibleFrom, mouthStart);
        if (visibleTo > secondFrom) {
            arcByProgress(c, mouthEnd + secondFrom - mouthStart, mouthEnd + visibleTo - mouthStart,
                    TrioGeometry.B_CX, TrioGeometry.B_CY, TrioGeometry.B_R, sweep, start, sideAngle);
        }
    }

    private static void arcByProgress(Canvas c, float from, float to, float cx, float cy, float r,
                                      float sweep, float start, float sideAngle) {
        float first = start + from * sweep;
        if (sideAngle <= 0f) {
            arc(c, cx, cy, r, first, (to - from) * sweep);
            return;
        }
        float end = start + to * sweep;
        float before = Math.min(end, 360f - sideAngle);
        float after = Math.max(first, 360f + sideAngle);
        if (before > first) arc(c, cx, cy, r, first, before - first);
        if (end > after) arc(c, cx, cy, r, after, end - after);
    }

    private static void arc(Canvas c, float cx, float cy, float r, float startDeg, float sweepDeg) {
        ARC.set(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(ARC, startDeg, sweepDeg, false, STROKE);
    }

    // -------------------------------------------------------------------- wifi


    /**
     * The arcs and the dot at their reference coordinates, with no transform of
     * their own: each caller positions the group first. Both arrangements draw
     * the identical group, which is what keeps the Wi-Fi icon the same in both.
     */
    private static void drawWifiArcs(Canvas c, int level, int fg, TrioAppearance a) {
        STROKE.setStrokeWidth(a.arcStroke);
        STROKE.setColor(fg);
        if (level >= 3) {
            arc(c, TrioGeometry.W_CX, TrioGeometry.W1_CY, TrioGeometry.W1_R,
                    TrioGeometry.W1_START, TrioGeometry.W1_SWEEP);
            arc(c, TrioGeometry.W_CX, TrioGeometry.W2_CY, TrioGeometry.W2_R,
                    TrioGeometry.W2_START, TrioGeometry.W2_SWEEP);
        } else if (level == 2) {
            arc(c, TrioGeometry.W_CX, TrioGeometry.W2_CY, TrioGeometry.W2_R,
                    TrioGeometry.W2_START, TrioGeometry.W2_SWEEP);
        }
        if (level >= 1) {
            FILL.setColor(fg);
            c.drawPath(WIFI_DOT, FILL);
        }
    }

    // ------------------------------------------------------------- level dots


    // ------------------------------------------------- out-of-ring signal

    /**
     * Scratch for one capsule bar; rewritten every draw, never kept.
     *
     * <p>The out-of-ring reading is painted on a view of its own rather than
     * inside the glyph's {@code onDraw}, but never reentrantly: it is one view
     * per battery container, and a container paints its children one at a time.
     */
    private static final RectF OUT_BAR = new RectF();

    /**
     * Resolves the two readings the out-of-ring glyph draws: the capsule row, and
     * the dot row beneath it.
     *
     * <p>Row one is the first SIM that answered and row two the second, which is
     * also why the dot row disappears when only one SIM answered. Four ascending
     * bars is what a lone reading looks like, so a single SIM must not be split
     * across two rows just to fill the space.
     *
     * <p>{@code dataSimOnly} collapses the pair the other way: the reading that
     * matters is the data SIM's, and the other one is dropped whether or not it
     * answered. The data SIM keeps the bars, because that is the shape a lone
     * reading has.
     *
     * <p>When telephony never answered, the aggregate reading the glyph itself
     * uses is the last resort, so a missing subscription list does not leave the
     * out-of-ring glyph blank while the in-ring one still reads a level.
     *
     * @param out receives {@code {barLevel, dotLevel}}; a dot level of {@code -1}
     *            means "no second row", and a bar level of {@code -1} means
     *            "nothing to read"
     */
    static void outSignalLevels(boolean dataSimOnly, int mobileLevel, int[] slotLevels,
                               int dataSlot, int[] out) {
        int slot0 = -1;
        int slot1 = -1;
        if (slotLevels != null && slotLevels.length >= TrioState.SIM_SLOTS) {
            slot0 = slotLevels[0];
            slot1 = slotLevels[1];
        }
        final int firstAnswered = slot0 >= 0 ? slot0 : slot1;
        int bars;
        int dots = -1;
        if (dataSimOnly) {
            bars = firstAnswered;
            if (dataSlot == 0) {
                bars = slot0;
            } else if (dataSlot == 1) {
                bars = slot1;
            }
        } else if (slot0 >= 0 && slot1 >= 0) {
            bars = slot0;
            dots = slot1;
        } else {
            bars = firstAnswered;
        }
        if (bars < 0) {
            bars = mobileLevel;
        }
        out[0] = bars;
        out[1] = dots;
    }

    /**
     * How much of the reference box the drawing actually fills, with or without a
     * dot row. Used to centre the ink inside a box that is always
     * {@link TrioGeometry#STACK_INK_H} tall.
     *
     * <p>Deliberately no longer what the scale is divided by. It used to be, and
     * that made a reading without a dot row divide its pixels by a box 209/150
     * times shorter - so the very same four bars came out 1.39x taller beside no
     * dot row than beside one, and the single-SIM reading towered over the
     * dual-SIM one. The box is the reading's frame, not its content.
     */
    static float outSignalInkH(boolean dots) {
        return dots ? TrioGeometry.STACK_INK_H
                : TrioGeometry.STACK_BAR_H[TrioGeometry.STACK_COLUMNS - 1];
    }

    /**
     * The pixel height of the reading's box at the user's {@code sizeDp}, on a
     * display of the given {@code density}.
     *
     * <p>Deliberately independent of any view: the reading's size used to be a
     * share of the row it stood in, so MIUI laying that row out taller - which
     * is exactly what pulling the control centre down does, 88px to 134px on the
     * test device - made the reading grow with it. A dp is fixed.
     *
     * <p>One box for both shapes: a reading with a dot row and one without are
     * given the same box, so switching between them - a second SIM answering, or
     * the data-SIM-only switch - resizes nothing.
     */
    static int outSignalHeight(int sizeDp, float density) {
        if (sizeDp <= 0 || density <= 0f) {
            return 0;
        }
        return Math.max(1, Math.round(sizeDp * density));
    }

    // Most of the label sits in the space above the two shorter bars.
    private static final float SIGNAL_HEADROOM = 1f / 6f;

    static int signalColumnHeight(int height, String type, TrioAppearance a) {
        return a.combinedSignal() && type != null && !type.isEmpty()
                ? height + Math.round(height * SIGNAL_HEADROOM) : height;
    }

    /** The morph and the final drawing must agree on the origin of the bars. */
    static int signalLabelInset(int columnHeight) {
        return columnHeight - Math.round(columnHeight / (1f + SIGNAL_HEADROOM));
    }

    /** A single measured view keeps the label and both SIM rows together in the strip. */
    static void drawSignalColumn(Canvas c, int width, int height, int bars, int dots, int fg,
                                 String type, TrioAppearance a) {
        drawSignalColumn(c, width, height, bars, dots, fg, type, "", a);
    }

    private static final float PAIR_WIDTH = 2.2f;

    static int signalColumnWidth(int width, boolean pair) {
        return pair ? Math.round(width / PAIR_WIDTH) : width;
    }

    static int signalWidth(int height, int second, TrioAppearance a) {
        int single = outSignalWidth(height);
        return a.parallelSignal && second >= 0 ? Math.round(single * PAIR_WIDTH) : single;
    }

    static void drawSignalColumn(Canvas c, int width, int height, int bars, int dots, int fg,
                                 String first, String second, TrioAppearance a) {
        boolean pair = a.parallelSignal && dots >= 0;
        boolean label = a.combinedSignal() && ((first != null && !first.isEmpty())
                || (pair && second != null && !second.isEmpty()));
        int column = signalColumnWidth(width, pair);
        drawColumn(c, column, height, bars, pair ? -1 : dots, fg, first, label, a);
        if (pair) {
            int save = c.save();
            c.translate(width - column, 0);
            drawColumn(c, column, height, dots, -1, fg, second, label, a);
            c.restoreToCount(save);
        }
    }

    private static void drawColumn(Canvas c, int width, int height, int bars, int dots, int fg,
                                   String type, boolean label, TrioAppearance a) {
        if (!label) {
            drawOutSignal(c, width, height, bars, dots, fg, a);
            return;
        }
        final int inset = signalLabelInset(height);
        final int signalHeight = height - inset;
        if (type != null && !type.isEmpty()) {
            applyWeight(a.typeWeight);
            final float scale = signalScale(width, signalHeight);
            final float left = (width - TrioGeometry.STACK_INK_W * scale) * .5f;
            final float gap = Math.max(1f, TrioGeometry.STACK_BAR_W * scale * .24f);
            // Clear the third bar horizontally and the top of the second vertically.
            final float room = 2f * TrioGeometry.STACK_PITCH * scale - gap;
            final float bottom = inset + signalBaseline(signalHeight, dots >= 0, scale)
                    - TrioGeometry.STACK_BAR_H[1] * scale - Math.max(2f, gap);
            float size = fitSize(type, signalHeight * (float) a.outTypeSize / a.outSignalSize,
                    room, a.typeSuffixScale);
            final float inkHeight = textInkHeight(type, size);
            if (inkHeight > bottom && bottom > 0f) {
                size *= bottom / inkHeight;
                textInkHeight(type, size);
            }
            drawType(c, type, left + room * .5f, bottom - Math.max(0, TEXT_INK.bottom), size, fg, a);
        }
        final int save = c.save();
        c.translate(0f, inset);
        drawOutSignal(c, width, signalHeight, bars, dots, fg, a);
        c.restoreToCount(save);
    }

    static float signalScale(float width, float height) {
        return Math.min(width / TrioGeometry.STACK_INK_W, height / TrioGeometry.STACK_INK_H);
    }

    static float signalBaseline(float height, boolean dots, float scale) {
        return (height - outSignalInkH(dots) * scale) * .5f
                + TrioGeometry.STACK_BAR_H[TrioGeometry.STACK_COLUMNS - 1] * scale;
    }

    static int outSignalWidth(int height) {
        if (height <= 0) {
            return 0;
        }
        return Math.max(1,
                Math.round(height * TrioGeometry.STACK_INK_W / TrioGeometry.STACK_INK_H));
    }

    /**
     * Paints the out-of-ring reading into a canvas of its own, in that canvas's
     * pixel space.
     *
     * <p>Laid out from the reference image's own units rather than from the
     * glyph's 120x120 design space: this reading is not inside the ring, and
     * scaling it by the ink box above would tie a status bar height to a number
     * that describes a battery. The reference units are uniform in both axes, so
     * one scale factor keeps the bar steps, the pitch and the round caps in the
     * proportions the reference draws.
     *
     * <p>A reading below four lights its remaining bars in the track colour
     * instead of drawing a partial row: the row length is the reading, and the
     * unlit part of it is what says how much is missing.
     *
     * @return whether anything was painted
     */
    static boolean drawOutSignal(Canvas c, int width, int height, int bars, int dots,
                                 int fg, TrioAppearance a) {
        if (bars < 0 || width <= 0 || height <= 0) {
            return false;
        }
        final boolean dotRow = dots >= 0;
        final float inkW = TrioGeometry.STACK_INK_W;
        // The scale is always taken from the full reference box, never from the
        // shorter ink a reading without a dot row actually fills: that shorter
        // box is only what centres the drawing here, and dividing the pixels by
        // it would make the same bars a third taller whenever the dot row is
        // absent.
        final float scale = signalScale(width, height);
        if (scale <= 0f) {
            return false;
        }
        final int columns = TrioGeometry.STACK_COLUMNS;
        final float x0 = (width - inkW * scale) / 2f;
        // One baseline for all four bars: the steps are in the tops, which is
        // what makes the row read as a level rather than as four separate bars.
        final float baseline = signalBaseline(height, dotRow, scale);
        final float barW = TrioGeometry.STACK_BAR_W * scale;
        final float radius = barW / 2f;
        final float dotR = TrioGeometry.STACK_DOT_D * scale / 2f;
        final float dotCy = baseline
                + (TrioGeometry.STACK_DOT_GAP + TrioGeometry.STACK_DOT_D / 2f) * scale;
        final int inactive = withAlpha(fg, a.trackAlpha);
        for (int i = 0; i < columns; i++) {
            final float left = x0 + i * TrioGeometry.STACK_PITCH * scale;
            FILL.setColor(i < bars ? fg : inactive);
            OUT_BAR.set(left, baseline - TrioGeometry.STACK_BAR_H[i] * scale,
                    left + barW, baseline);
            c.drawRoundRect(OUT_BAR, radius, radius, FILL);
            if (dotRow) {
                FILL.setColor(i < dots ? fg : inactive);
                c.drawCircle(left + radius, dotCy, dotR, FILL);
            }
        }
        return true;
    }

    // ------------------------------------------------------------ top gap fill

    /**
     * Installs {@code weight} on {@link #TEXT}, skipping the work when that
     * weight is already the installed one. Every draw runs inside onDraw, so the
     * cached comparison keeps a per-frame {@code Typeface} allocation off the hot
     * path. The percentage and the network type share this cache because they
     * share the paint; when they differ both pay one swap per frame, which
     * {@link Typeface#create(Typeface, int, boolean)} answers from its own cache.
     *
     * <p>The font generation is part of the cache key. Without it a weight that
     * did not change would skip the swap even though the face behind it did, and a
     * newly picked font would not appear until something else happened to move
     * the weight.
     */
    private static void applyWeight(int weight) {
        if (weight == sTextWeight && sTextGeneration == sFontGeneration) {
            return;
        }
        TEXT.setTypeface(typefaceFor(weight));
        // Always set, never only when true: a leftover synthetic embolden from a
        // heavier weight would otherwise thicken a face that should be plain.
        TEXT.setFakeBoldText(fakeBoldFor(weight));
        sTextWeight = weight;
        sTextGeneration = sFontGeneration;
    }




    /**
     * Draws the network type at {@code x} on {@code baseline}, shrinking the
     * trailing "A" when the user asked for it.
     *
     * <p>{@code Canvas.drawText(CharSequence, ...)} does <em>not</em> apply
     * spans - only a {@code TextPaint} through {@code StaticLayout} does - so
     * the two sizes are drawn as two runs. The {@link Paint} is left aligned for
     * the duration: {@link #TEXT} is centred, and centring each run separately
     * would stack them on the same spot instead of setting them side by side.
     *
     * <p>The suffix shares the main run's baseline, which is what puts its foot
     * on the same line as the "5G" rather than dropping it into the ring.
     *
     * @param x the centre of the whole label: the single-run path passes it
     *          straight to a centred {@link Paint}, and the two-run path uses it
     *          to centre the block it composes
     */
    /**
     * Sets the shared paint's alignment for one cell's reading.
     *
     * <p>An explicit answer from the caller, never inferred from the coordinate. It WAS
     * inferred, by testing whether the anchor passed in was still the capsule's inner
     * edge - and that test broke the moment the left cell could be nudged: the nudge is
     * added to the anchor before the draw, so dx = 0 read as "left-aligned" while dx = 1
     * read as "centred". Half a label sits between those two answers, so the cell snapped
     * sideways by half its own width as soon as it was nudged off zero, and only then
     * began moving a unit at a time. The alignment is a property of WHICH CELL is drawn,
     * which the caller already knows, so it is passed in rather than guessed.
     */
    private static void alignFor(SlotAlign align) {
        TEXT.setTextAlign(align.paint());
    }

    /**
     * How a capsule reading sits in the space it was given.
     *
     * <p>Three answers, not two, and the third is the point: the capsule's left cell reads
     * from the shape's inner edge and its right cell reads TO it, so the pair frames the
     * interior the way a line of text frames a column. The right cell used to be CENTRED in
     * its own slot, which left a gap of whatever the slot had spare between the reading and
     * the outline - so widening the slot moved the number's left edge instead of its right
     * one, and the pair stopped looking like two columns against the two ends.
     *
     * <p>An opening is a full-width row and stays centred: it spans the whole capsule, so
     * there is no edge for it to sit against.
     */
    enum SlotAlign {
        /** Against the interior's left edge: the capsule's left cell. */
        LEFT(Paint.Align.LEFT),
        /** Centred in its row: an opening, and every arrangement but the capsule. */
        CENTRE(Paint.Align.CENTER),
        /** Against the interior's right edge: the capsule's right cell. */
        RIGHT(Paint.Align.RIGHT);

        final Paint.Align paint;

        SlotAlign(Paint.Align paint) {
            this.paint = paint;
        }

        Paint.Align paint() {
            return paint;
        }

        /** The old boolean's two cases, for the callers that only knew centred or not. */
        static SlotAlign of(boolean startAligned) {
            return startAligned ? LEFT : CENTRE;
        }
    }

    /** Centred label, the form every arrangement but the capsule's left cell wants. */
    private static void drawType(Canvas c, String type, float x, float baseline,
                                 float size, int fg, TrioAppearance a) {
        drawType(c, type, x, baseline, size, fg, a, SlotAlign.CENTRE);
    }

    private static void drawType(Canvas c, String type, float x, float baseline,
                                 float size, int fg, TrioAppearance a,
                                 SlotAlign align) {
        if (!TrioGeometry.hasShrunkSuffix(type, a.typeSuffixScale)) {
            TEXT.setTextAlign(align.paint());
            TEXT.setTextSize(size);
            TEXT.setColor(fg);
            c.drawText(type, x, baseline, TEXT);
            return;
        }
        final String base = TrioGeometry.typeBase(type);
        final String suffix = String.valueOf(TrioGeometry.TYPE_SUFFIX);
        final float suffixSize = size * a.typeSuffixScale / 100f;
        // Measure both runs, then place them as one block. The block is what the alignment
        // applies to - its start, its centre or its end - because the shrunk suffix is part
        // of the label, not a second thing beside it.
        TEXT.setTextAlign(Paint.Align.LEFT);
        TEXT.setColor(fg);
        TEXT.setTextSize(size);
        final float baseWidth = TEXT.measureText(base);
        TEXT.setTextSize(suffixSize);
        final float suffixWidth = TEXT.measureText(suffix);
        final float blockWidth = baseWidth + suffixWidth;
        final float left;
        switch (align) {
            case LEFT:
                left = x;
                break;
            case RIGHT:
                left = x - blockWidth;
                break;
            default:
                left = x - blockWidth * 0.5f;
                break;
        }
        TEXT.setTextSize(size);
        c.drawText(base, left, baseline, TEXT);
        float cursor = left + baseWidth;
        TEXT.setTextSize(suffixSize);
        c.drawText(suffix, cursor, baseline, TEXT);
        // Restore the shared paint's centred default: every other text draw in
        // this renderer relies on it, and this method is not the last per frame.
        TEXT.setTextAlign(Paint.Align.CENTER);
    }

    /**
     * Largest font size at which {@code text} fits in {@code clearWidth} design
     * units, capped by {@code requested}. "100" is far wider than "9", so a
     * long value shrinks instead of overrunning the ring.
     */
    private static float fitSize(String text, float requested, float clearWidth) {
        return fitSize(text, requested, clearWidth, 100);
    }

    /**
     * The same fit, measuring the label the way {@link #drawType} will lay it
     * out: a shrunk trailing "A" carries only {@code scalePercent} of the main
     * size, so it takes less room and the main run is left correspondingly
     * larger. Measuring the whole string at {@code requested} would shrink a
     * label that in fact fits.
     */
    private static float fitSize(String text, float requested, float clearWidth,
                                 int scalePercent) {
        if (clearWidth <= 0f) {
            return requested;
        }
        TEXT.setTextSize(requested);
        final float width = measureType(text, requested, scalePercent);
        if (width <= clearWidth || width <= 0f) {
            return requested;
        }
        return requested * (clearWidth / width);
    }

    /**
     * Width of {@code text} at {@code size}, with the trailing suffix scaled.
     *
     * <p>Leaves {@link #TEXT} at {@code size}, which is what every caller wants
     * next: {@link #fitSize} returns and the draw path re-sets the size anyway.
     */
    private static float measureType(String text, float size, int scalePercent) {
        if (!TrioGeometry.hasShrunkSuffix(text, scalePercent)) {
            TEXT.setTextSize(size);
            return TEXT.measureText(text);
        }
        TEXT.setTextSize(size);
        final float base = TEXT.measureText(TrioGeometry.typeBase(text));
        TEXT.setTextSize(size * scalePercent / 100f);
        final float suffix = TEXT.measureText(String.valueOf(TrioGeometry.TYPE_SUFFIX));
        TEXT.setTextSize(size);
        return base + suffix;
    }

    // ----------------------------------------------------------------- helpers

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    /**
     * Pixels per design unit for a host of this size: the uniform scale that
     * fits the 120x120 design box into the view, i.e. the same factor
     * {@link #drawInto} applies to its canvas. Anything drawn outside the
     * canvas (the out-of-ring network type label) has to convert its design-unit
     * size with this, or it will not match the glyph next to it.
     */
    static float inkScale(int w, int h) {
        return inkScale(w, h, TrioGeometry.INK_W, TrioGeometry.INK_H);
    }

    /**
     * The fit for whichever arrangement is selected. The settings preview draws
     * its own label beside the glyph, so it has to know the same factor
     * {@link #drawInto} will use - and that depends on the style.
     */
    static float inkScale(int w, int h, boolean rect) {
        return rect
                ? inkScale(w, h, TrioGeometry.RECT_INK_W, TrioGeometry.RECT_INK_H)
                : inkScale(w, h);
    }

    /**
     * The same fit, chosen by the stored style.
     *
     * <p>Distinct from the boolean overload above because the capsule is a third
     * ink box rather than a variant of one of the other two - and because the
     * out-of-ring label has to agree with whichever arrangement is in force.
     */
    static float inkScale(int w, int h, int style) {
        if (style == Prefs.STYLE_RECT) {
            return inkScale(w, h, TrioGeometry.RECT_INK_W, TrioGeometry.RECT_INK_H);
        }
        if (style == Prefs.STYLE_CAPSULE) {
            // The banded box: the capsule plus the strip either opening draws in. See
            // TrioGeometry.CAP_INK_TOP - the box grew in HEIGHT only, so the width-driven fit
            // is unchanged and the capsule is the pixels it always was.
            return inkScale(w, h, TrioGeometry.capInkW(),
                    TrioGeometry.CAP_INK_BOTTOM - TrioGeometry.CAP_INK_TOP);
        }
        return inkScale(w, h);
    }

    /**
     * The same fit for an arbitrary ink box. The two arrangements have different
     * ink extents, so the scale that fits one does not fit the other.
     */
    static float inkScale(int w, int h, float inkW, float inkH) {
        if (w <= 0 || h <= 0) {
            return 0f;
        }
        return Math.min(w / inkW, h / inkH);
    }

    /**
     * The concrete mapping from the 120x120 design box onto a canvas of this
     * size, as {@code {scale, translateX, translateY}}.
     *
     * <p>This is the whole point of the method existing separately: the drawing
     * path and the settings screen's tappable zones must agree about where a
     * design-space point lands, or a hot spot ends up beside the thing it names.
     * Writing the fit out a second time at the hit-testing end would be a second
     * source of truth for the same arithmetic, and the two would drift the first
     * time either one changed.
     *
     * <p>Callers apply it in this order, exactly as the canvas does: translate by
     * the returned offsets, then scale by the returned factor. Canonically
     * {@code device = design * scale + translate}.
     *
     * @param out receives {@code {scale, translateX, translateY}}; untouched when
     *            the method returns false
     * @return false when there is nothing to draw into, with {@code out} left
     *         alone so a caller cannot accidentally use a stale transform
     */
    static boolean designTransform(int w, int h, TrioAppearance appearance, float[] out) {
        return designTransform(w, h, appearance, out, false, false);
    }

    static boolean designTransform(int w, int h, TrioAppearance appearance,
                                   float[] out, boolean liveHost, boolean charging) {
        return designTransform(w, h, appearance, out, liveHost, charging ? 1f : 0f);
    }

    private static boolean designTransform(int w, int h, TrioAppearance appearance,
                                           float[] out, boolean liveHost, float charge) {
        if (w <= 0 || h <= 0 || appearance == null || out == null || out.length < 3) {
            return false;
        }
        final boolean rect = appearance.rect;
        // The overall-size setting is applied to the fit rather than to the design
        // units: the glyph's whole geometry is expressed in one 120x120 box, so
        // scaling the fit scales every stroke, arc and digit by the same factor
        // and the translate keeps it centred. Doing it anywhere else - a second
        // canvas.scale around the layout calls, say - would scale the stroke
        // widths differently from the radii and the glyph would come apart.
        // SystemUI clips the drawable to the host. Apply enlargement to the host
        // itself, once, while the preview and hit testing use the full multiplier.
        final float zoom = appearance.glyphFit();
        float extra = charge * appearance.outsideWidth();
        float fit = inkScale(w, h, appearance.style);
        if (extra > 0) {
            float width = appearance.capsule ? TrioGeometry.capInkW() : TrioGeometry.INK_W;
            fit = Math.min(fit, w / (width + extra));
        }
        final float scale = fit * (liveHost ? Math.min(1f, zoom) : zoom);
        if (scale <= 0f) {
            return false;
        }
        out[0] = scale;
        if (appearance.capsule) {
            final float boxH = TrioGeometry.CAP_INK_BOTTOM - TrioGeometry.CAP_INK_TOP;
            out[1] = (w - TrioGeometry.capInkW() * scale) / 2f - TrioGeometry.CAP_INK_X * scale;
            out[2] = (h - boxH * scale) / 2f - TrioGeometry.CAP_INK_TOP * scale;
        } else if (rect) {
            out[1] = (w - TrioGeometry.RECT_INK_W * scale) / 2f
                    - TrioGeometry.RECT_INK_X * scale;
            out[2] = (h - TrioGeometry.RECT_INK_H * scale) / 2f
                    - TrioGeometry.RECT_INK_Y * scale;
        } else {
            out[1] = (w - TrioGeometry.INK_W * scale) / 2f - TrioGeometry.INK_X * scale;
            out[2] = (h - TrioGeometry.INK_H * scale) / 2f - TrioGeometry.INK_Y * scale;
        }
        out[1] -= extra * scale * .5f;
        return true;
    }

    /**
     * The shared text face at a numeric weight. The settings app and the hooked
     * side have to agree on it, and so do the in-canvas glyph and the label view
     * drawn beside it.
     *
     * <p>With a custom font loaded this builds on the user's file instead of the
     * system family. The weight overload still runs, because a font that does
     * carry several weights should use them; for the common single-weight file it
     * returns that one face unchanged, and {@link #fakeBoldFor} supplies the
     * visible difference on top.
     */
    static Typeface typefaceFor(int weight) {
        final Typeface base = (sFontFace != null) ? sFontFace : TEXT_BASE;
        return Typeface.create(base, weight, false);
    }

    /**
     * Dresses a real {@code TextView} in the shared face at {@code weight}.
     *
     * <p>The canvas path has {@link #applyWeight} to set the face and the embolden
     * flag together, but a view carries them in two places - the view's own
     * typeface and its paint's fake-bold flag - so the pairing belongs here rather
     * than repeated at every call site. Without the paint half, a single-weight
     * custom file leaves the weight sliders looking dead.
     *
     * <p>Unconditional work, guarded by the caller. Its callers already remember
     * "what did I install last time" as a plain number - see {@code PerfLabel} and
     * {@code OutTypeLabel} - and they add {@link #fontGeneration()} to that test.
     * Comparing the installed {@link Typeface} here instead would be wrong:
     * {@code Typeface.create} is only documented to answer an equal face rather
     * than the same instance, so an identity compare can fail on every pass and,
     * because the embolden flag forces a re-layout, put the view into a layout
     * loop.
     */
    static void styleTextView(android.widget.TextView view, int weight) {
        if (view == null) {
            return;
        }
        view.setTypeface(typefaceFor(weight));
        // Always set, never only when true: a leftover synthetic embolden from a
        // heavier weight would otherwise thicken a face that should be plain.
        view.getPaint().setFakeBoldText(fakeBoldFor(weight));
        // The face and the embolden flag both change the measured width, and a
        // TextView keeps its layout until it is asked to re-measure.
        view.requestLayout();
    }

    /**
     * Bumped whenever the loaded font changes.
     *
     * <p>A view's own "last weight" memory is not enough on its own: picking a new
     * font can leave the weight untouched, and the stored number would then say
     * "nothing to do" while the face behind it had moved. Callers fold this into
     * that test so a font swap reaches them exactly once.
     */
    static int fontGeneration() {
        return sFontGeneration;
    }

    // ----------------------------------------------------------- path builders

    /** The charging bolt outline, in 120x120 design units. */
    private static Path buildBolt() {
        final Path p = new Path();
        p.moveTo(62.1f, 2.2f);
        p.quadTo(62.8f, 2.5f, 62.6f, 3.3f);
        p.lineTo(61.2f, 7.8f);
        p.lineTo(65.9f, 7.8f);
        p.quadTo(66.9f, 7.8f, 67.3f, 8.6f);
        p.quadTo(67.6f, 9.3f, 67.0f, 10.0f);
        p.lineTo(57.0f, 21.3f);
        p.quadTo(56.4f, 22.0f, 55.6f, 21.6f);
        p.quadTo(55.0f, 21.3f, 55.3f, 20.5f);
        p.lineTo(57.4f, 14.1f);
        p.lineTo(52.9f, 14.1f);
        p.quadTo(52.0f, 14.1f, 51.6f, 13.3f);
        p.quadTo(51.3f, 12.6f, 51.9f, 12.0f);
        p.lineTo(61.1f, 2.7f);
        p.quadTo(61.6f, 2.1f, 62.1f, 2.2f);
        p.close();
        return p;
    }

    /** The innermost Wi-Fi dot, in 120x120 design units. */
    private static Path buildWifiDot() {
        final Path p = new Path();
        p.moveTo(59.5f, 69.9f);
        p.cubicTo(61.0f, 69.9f, 65.2f, 70.8f, 66.5f, 73.0f);
        p.cubicTo(66.7f, 73.8f, 66.7f, 74.3f, 66.5f, 75.0f);
        p.cubicTo(63.8f, 78.8f, 61.15f, 80.95f, 59.5f, 80.95f);
        p.cubicTo(57.85f, 80.95f, 55.2f, 78.8f, 52.5f, 75.0f);
        p.cubicTo(52.3f, 74.3f, 52.3f, 73.8f, 52.5f, 73.0f);
        p.cubicTo(53.8f, 70.8f, 58.0f, 69.9f, 59.5f, 69.9f);
        p.close();
        return p;
    }

    /** sRGB luminance test: a light icon colour implies a dark status bar. */
    static boolean isDarkBackground(int color) {
        final float lum = (0.2126f * Color.red(color)
                + 0.7152f * Color.green(color)
                + 0.0722f * Color.blue(color)) / 255f;
        return lum > 0.5f;
    }
}
