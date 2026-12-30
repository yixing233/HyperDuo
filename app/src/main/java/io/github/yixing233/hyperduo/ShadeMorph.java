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

import static io.github.yixing233.hyperduo.ShadeGeometry.mix;
import static io.github.yixing233.hyperduo.ShadeGeometry.ramp;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;

/** A short-lived drawing in the existing Control Center row. Main thread only. */
final class ShadeMorph extends Drawable {
    private static final ArrayList<ShadeMorph> rows = new ArrayList<>(2);
    private static final Runnable tick = ShadeMorph::step;
    private static final Runnable timeout = ShadeMorph::reset;
    private static float position, target;
    private static long lastTime, started;
    private static boolean scheduled;

    static void visible(boolean visible) {
        if (!visible) reset();
        else if (rows.isEmpty() && position == 0f) update(0f);
    }

    static void expand(float fraction) {
        // Ignore idle zeroes from configuration refreshes while the panel is hidden.
        if (rows.isEmpty() && fraction <= 0f) {
            position = target = 0f;
            return;
        }
        update(fraction);
    }

    private static void update(float fraction) {
        try {
            TrioAppearance a = TrioConfig.appearance();
            if (!a.glyph || !a.shadeNative || a.rect || !Float.isFinite(fraction)) {
                reset();
                return;
            }
            target = Math.max(0f, Math.min(1f, fraction));
            if (rows.isEmpty()) {
                if (ShadeGeometry.atNative(position, target)) return;
                TrioHooks.bindShadeRows();
                if (rows.isEmpty()) return;
                lastTime = SystemClock.uptimeMillis();
            }
            View root = rows.get(0).row;
            root.removeCallbacks(timeout);
            if (target == 0f) root.postDelayed(timeout, 500);
            if (!scheduled) step();
        } catch (Throwable error) {
            fail(error);
        }
    }

    static void bind(ViewGroup row, ViewGroup meter, TrioState state, TrioHooks.OutSignalView signal) {
        if (!row.isAttachedToWindow() || row.getWidth() <= 0 || row.getHeight() <= 0 || signal.getWidth() <= 0) return;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).row == row) return;
        View icon = TrioHooks.readingFrame(state.host);
        if (icon.getVisibility() != View.VISIBLE || icon.getWidth() <= 0 || icon.getHeight() <= 0) return;
        if (TrioHooks.debugLog()) TrioHooks.log(TrioHooks.LOG_INFO, "morph bind "
                + icon.getClass().getSimpleName() + " " + icon.getWidth() + "x" + icon.getHeight());
        state.refresh();
        ShadeMorph morph = new ShadeMorph(row, meter, icon, state, signal);
        rows.add(morph);
        morph.setBounds(0, 0, row.getWidth(), row.getHeight());
        row.getOverlay().add(morph);
    }

    // HyperOS translates the replica by the difference between the collapsed
    // and expanded battery widths. With a capsule this offsets the two images
    // throughout the system crossfade. Give both the same screen-space edge.
    static void align(View source) {
        if (rows.isEmpty()) return;
        int[] xy = new int[2];
        float end = 0f;
        for (int i = 0; i < rows.size(); i++) {
            ShadeMorph m = rows.get(i);
            for (View v = m.row; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
                String name = v.getClass().getSimpleName();
                boolean real = name.equals("ControlCenterStatusBarIcon");
                if (!real && !name.equals("ControlCenterFakeStatusIcons")) continue;
                m.panel = v;
                m.icon.getLocationOnScreen(xy);
                m.restRight = xy[0] + m.icon.getWidth() - v.getTranslationX();
                if (real) end = m.restRight;
                break;
            }
        }
        if (source == null || end <= 0f) return;
        source.getLocationOnScreen(xy);
        float start = xy[0] + source.getWidth() - source.getResources().getDisplayMetrics().density
                * .5f * rows.get(0).a.glyphDx;
        if (Math.abs(start - end) > source.getResources().getDisplayMetrics().widthPixels / 3f) return;
        for (int i = 0; i < rows.size(); i++) {
            ShadeMorph m = rows.get(i);
            m.startRight = start;
            m.endRight = end;
            if (TrioHooks.debugLog()) TrioHooks.log(TrioHooks.LOG_INFO, "morph align " + start
                    + " -> " + end + " base=" + m.restRight + " readout=" + m.readoutOffset);
        }
    }

    // A translated row clips its overlay at the translated right edge. Long
    // capsules can extend well beyond that edge. Move only the meter's siblings
    // and leave their layout translations (and the meter itself) intact.
    private static final class StripMotion {
        private final View[] children;
        private final Matrix[] original;
        private final Matrix transform = new Matrix();
        private float offset;

        StripMotion(ViewGroup row, View meter) {
            children = new View[row.getChildCount()];
            original = new Matrix[children.length];
            for (int i = 0; i < children.length; i++) {
                View child = row.getChildAt(i);
                if (child == meter) continue;
                children[i] = child;
                Matrix matrix = child.getAnimationMatrix();
                if (matrix != null) original[i] = new Matrix(matrix);
            }
        }

        void move(float dx) {
            if (dx == offset) return;
            offset = dx;
            for (int i = 0; i < children.length; i++) {
                View child = children[i];
                if (child == null) continue;
                if (dx == 0f) {
                    child.setAnimationMatrix(original[i]);
                    continue;
                }
                if (original[i] == null) {
                    transform.setTranslate(dx, 0f);
                } else {
                    transform.set(original[i]);
                    transform.postTranslate(dx, 0f);
                }
                child.setAnimationMatrix(transform);
            }
        }
    }

    private void placeRow() {
        float correction = panel != null && endRight > 0f
                ? mix(startRight, endRight, target) - restRight - panel.getTranslationX() : 0f;
        row.setTranslationX(rowX + correction);
        if (strip != null) strip.move(readoutOffset * (1f - ShadeGeometry.outlineProgress(position)));
    }

    private static void step() {
        boolean running = scheduled;
        scheduled = false;
        if (rows.isEmpty()) return;
        try {
            long now = SystemClock.uptimeMillis();
            if (!running) started = now;
            position = android.animation.ValueAnimator.areAnimatorsEnabled()
                    ? ShadeGeometry.advance(position, target, now - lastTime, now - started) : target;
            lastTime = now;
            if (ShadeGeometry.atNative(position, target)) {
                clearRows();
                return;
            }
            for (int i = 0; i < rows.size(); i++) {
                ShadeMorph m = rows.get(i);
                if (!m.row.isAttachedToWindow() || m.signal.getParent() != m.row
                        || m.icon.getVisibility() != View.VISIBLE) {
                    reset();
                    return;
                }
                m.placeRow();
                m.revealNativeIcon(position);
                if (!m.a.signalOutOfRing) {
                    m.signal.setTransitionAlpha(position >= SIGNAL_END ? m.signalAlpha : 0f);
                }
                m.invalidateSelf();
            }
            if (position != target) {
                scheduled = true;
                rows.get(0).row.postOnAnimation(tick);
            }
        } catch (Throwable error) {
            fail(error);
        }
    }

    static void detached(View host) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).state.host == host) {
                reset();
                break;
            }
        }
    }

    static void reset() {
        clearRows();
        position = target = 0f;
    }

    private static void clearRows() {
        scheduled = false;
        for (int i = 0; i < rows.size(); i++) {
            ShadeMorph m = rows.get(i);
            m.row.removeCallbacks(tick);
            m.row.removeCallbacks(timeout);
            m.row.setTranslationX(m.rowX);
            if (m.strip != null) m.strip.move(0f);
            m.icon.setClipBounds(m.originalClip);
            m.icon.setTransitionAlpha(m.iconAlpha);
            if (m.nativeBolt != null) m.nativeBolt.setTransitionAlpha(m.boltAlpha);
            if (!m.a.signalOutOfRing) m.signal.setTransitionAlpha(m.signalAlpha);
            m.row.getOverlay().remove(m);
            if (TrioHooks.debugLog()) TrioHooks.log(TrioHooks.LOG_INFO,
                    "morph frames=" + m.draws + " host=" + m.icon.getClass().getSimpleName()
                    + " progress=" + position + " target=" + target);
        }
        rows.clear();
    }

    private static void fail(Throwable error) {
        reset();
        TrioHooks.log(TrioHooks.LOG_WARN, "Control Center transition stopped: " + error);
    }

    private static final float SIGNAL_END = .86f;
    // The system draws its own level, tint and digits behind the advancing
    // edge. The overlay draws only the area to its right, including on reversal.
    private void revealNativeIcon(float p) {
        if (nativeBolt != null) nativeBolt.setTransitionAlpha(boltAlpha * ramp(p, .72f, .9f));
        int width = icon.getWidth();
        cut = Math.round(width * ramp(p, .53f, .92f));
        if (cut == 0) {
            icon.setTransitionAlpha(0f);
            return;
        }
        if (cut == width) {
            icon.setClipBounds(originalClip);
        } else {
            clip.set(0, 0, cut, icon.getHeight());
            if (originalClip != null && !clip.intersect(originalClip)) clip.setEmpty();
            icon.setClipBounds(clip);
        }
        icon.setTransitionAlpha(iconAlpha);
    }

    private final Rect originalClip, clip = new Rect();
    private int cut;
    private final ViewGroup row, meter;
    private View panel;
    private final float rowX, readoutOffset;
    private final StripMotion strip;
    private float startRight, endRight, restRight;
    private final View icon;
    private final View nativeBolt;
    private final float boltAlpha;
    private final TrioHooks.OutSignalView signal;
    private final TrioState state;
    private final float iconAlpha, signalAlpha;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Path outline = new Path(), segment = new Path();
    private final PathMeasure measure = new PathMeasure();
    private final RectF corner = new RectF();
    private final TrioRenderer.MorphParts parts = new TrioRenderer.MorphParts();
    private final Bitmap accessories;
    private final String value;
    private final TrioAppearance a;
    private final float stroke, sourceWidth, sourceHeight, scale, level, labelInset;
    private int draws;

    private ShadeMorph(ViewGroup row, ViewGroup meter, View icon, TrioState state,
                       TrioHooks.OutSignalView signal) {
        this.row = row;
        this.meter = meter;
        rowX = row.getTranslationX();
        this.icon = icon;
        this.signal = signal;
        this.state = state;
        iconAlpha = icon.getTransitionAlpha();
        originalClip = icon.getClipBounds();
        signalAlpha = signal.getTransitionAlpha();
        labelInset = signal.labelInset();
        a = TrioConfig.appearance();
        level = Math.max(0, Math.min(100, state.level)) / 100f;
        value = Integer.toString(Math.max(0, state.level));
        TrioGeometry.setCapsuleLength(a.capsuleLength);
        int height = Math.round(icon.getHeight() * Math.max(1f, a.glyphFit()));
        int w = a.capsule ? TrioGeometry.capHostWidthPx(height) : Math.max(height, icon.getWidth());
        boolean outside = state.charging && a.boltMode == Prefs.BOLT_OUTSIDE;
        if (outside) w = a.outsideHostWidth(height, icon.getWidth());
        int h = a.capsule ? TrioGeometry.capHostHeightPx(height) : height;
        // Only the fixed accessories are rasterized. The moving outline,
        // readings and dots all come from this same layout pass.
        accessories = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        TrioRenderer.drawState(new Canvas(accessories), w, h, state, TrioConfig.get(), parts);
        nativeBolt = parts.boltHeight > 0 || a.boltMode == Prefs.BOLT_COLOR
                ? visibleBolt(meter) : null;
        boltAlpha = nativeBolt == null ? 0f : nativeBolt.getTransitionAlpha();
        paint.setTypeface(TrioRenderer.typefaceFor(a.valueWeight));
        paint.setFakeBoldText(TrioRenderer.fakeBoldFor(a.valueWeight));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setLetterSpacing(TrioGeometry.VALUE_LETTER_SPACING);
        paint.setStrokeCap(Paint.Cap.ROUND);
        scale = parts.transform[0];
        stroke = scale * a.ringStroke * (a.capsule ? TrioGeometry.CAP_STROKE_RATIO : 1f);
        sourceWidth = scale * (a.capsule ? TrioGeometry.capRight() - TrioGeometry.CAP_LEFT : 2f * TrioGeometry.B_R);
        sourceHeight = scale * (a.capsule ? TrioGeometry.CAP_BOTTOM - TrioGeometry.CAP_TOP : 2f * TrioGeometry.B_R);
        boolean rtl = row.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        if (!rtl && !a.signalOutOfRing && a.outOrder[0] == Prefs.OUT_SLOT_SIGNAL) {
            // The dots start inside the glyph, so readings can occupy the future signal slot.
            float ink = (a.capsule ? w : height) * Math.min(1f, a.glyphFit());
            if (outside && a.ring) ink = (TrioGeometry.INK_W + a.outsideWidth()) * scale;
            float signalLeft = signal.getX() + signal.getPivotX() * (1f - signal.getScaleX());
            readoutOffset = meter.getX() - signalLeft + icon.getWidth() - (w + ink) * .5f;
        } else {
            float dx = a.glyphDx * .5f * row.getResources().getDisplayMetrics().density;
            float span = sourceWidth + stroke + (outside ? a.outsideWidth() * scale : 0f);
            readoutOffset = ShadeGeometry.stripOffset(icon.getWidth(), w, span, dx, rtl);
        }
        strip = readoutOffset == 0f ? null : new StripMotion(row, meter);
    }

    @Override public void draw(Canvas c) {
        int save = c.save();
        try {
            draws++;
            float p = position;
            int fg = state.foreground();
            float unit = row.getResources().getDisplayMetrics().density * .5f;
            float iconX = meter.getX(), iconY = meter.getY();
            for (View child = icon; child != meter; ) {
                if (!(child.getParent() instanceof ViewGroup)) {
                    row.post(timeout);
                    return;
                }
                ViewGroup parent = (ViewGroup) child.getParent();
                iconX += child.getX() - parent.getScrollX();
                iconY += child.getY() - parent.getScrollY();
                child = parent;
            }
            float endX = iconX + icon.getWidth() * .476f;
            float endY = iconY + icon.getHeight() * .5f;
            float left = iconX + icon.getWidth() - accessories.getWidth() + a.glyphDx * unit;
            float top = endY - accessories.getHeight() * .5f + a.glyphDy * unit;
            float startX = left + accessories.getWidth() * .5f;
            if (a.boltMode == Prefs.BOLT_OUTSIDE && parts.boltHeight > 0) {
                startX -= a.outsideWidth() * scale * .5f;
            }
            float startY = top + accessories.getHeight() * .5f;
            // Finish the outline before the native fill reaches its left edge.
            float shape = ShadeGeometry.outlineProgress(p);
            float x = mix(startX, endX, shape);
            float y = mix(startY, endY, shape);
            float w = mix(sourceWidth, icon.getWidth() * .75f, shape);
            float h = mix(sourceHeight, icon.getHeight() * .60f, shape);
            float accessory = 1f - ramp(p, .015f, .32f);
            if (accessory > 0) {
                paint.setAlpha(Math.round(255 * accessory));
                c.drawBitmap(accessories, left, top, paint);
            }
            float originX = left + parts.transform[1];
            float originY = top + parts.transform[2];
            int batteryLayer = c.save();
            if (cut > 0) c.clipRect(iconX + cut, 0, row.getWidth(), row.getHeight());
            drawBattery(c, x, y, w, h, fg, shape, 1f - ramp(p, .78f, .92f));
            if (parts.size > 0 && cut < icon.getWidth()) {
                float move = ramp(p, .04f, .56f);
                float size = mix(parts.size * scale, icon.getHeight() * .49f, move);
                paint.setTextSize(size);
                paint.setStyle(Paint.Style.FILL);
                ink(fg, 1f);
                c.drawText(value, mix(originX + parts.valueX * scale, endX, move),
                        mix(originY + parts.baseline * scale, endY + size * .36f, move), paint);
            }
            c.restoreToCount(batteryLayer);
            if (parts.boltHeight > 0 && p < .9f) {
                float move = ramp(p, .06f, .8f);
                float bx = nativeBolt == null ? iconX + icon.getWidth() * .86f
                        : meter.getX() + nativeBolt.getX() + nativeBolt.getWidth() * .5f;
                float by = nativeBolt == null ? endY
                        : meter.getY() + nativeBolt.getY() + nativeBolt.getHeight() * .5f;
                int alpha = Math.round((parts.boltColor >>> 24) * (1f - ramp(p, .72f, .9f)));
                TrioRenderer.drawChargeMark(c, mix(originX + parts.boltX * scale, bx, move),
                        mix(originY + parts.boltY * scale, by, move),
                        mix(parts.boltHeight * scale, icon.getHeight() * .56f, move),
                        TrioRenderer.withAlpha(parts.boltColor, alpha));
            }
            if (!a.signalOutOfRing) drawSignals(c, originX, originY, startX, startY, fg, p);
        } catch (Throwable error) {
            row.post(ShadeMorph::reset);
            TrioHooks.log(TrioHooks.LOG_WARN, "Control Center drawing stopped: " + error);
        } finally {
            c.restoreToCount(save);
        }
    }

    private static View visibleBolt(ViewGroup meter) {
        for (String name : new String[]{"mBatteryChargingView", "mBatteryChargingInView"}) {
            Object object = Refl.get(Refl.field(meter.getClass(), name), meter);
            if (object instanceof View) {
                View v = (View) object;
                if (v.getParent() == meter && v.getVisibility() == View.VISIBLE
                        && v.getWidth() > 0 && v.getHeight() > 0) return v;
            }
        }
        return null;
    }

    /** One clockwise perimeter, starting at six o'clock for both layouts. */
    private void drawBattery(Canvas c, float x, float y, float w, float h, int fg, float t, float alpha) {
        if (alpha <= 0) return;
        float radius = Math.min(w, h) * mix(.5f, .28f, t);
        float left = x - w/2, right = x + w/2, top = y - h/2, bottom = y + h/2;
        outline.rewind();
        outline.moveTo(x, bottom);
        arc(left, bottom - 2 * radius, radius, 90);
        arc(left, top, radius, 180);
        arc(right - 2 * radius, top, radius, 270);
        arc(right - 2 * radius, bottom - 2 * radius, radius, 0);
        outline.close();
        measure.setPath(outline, false);
        float gapScale = scale * (1f - ramp(position, .06f, .55f));
        float bottomGap = parts.bottomGap * gapScale;
        float topGap = parts.topGap * gapScale;
        float sideGap = parts.boltGap * gapScale;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(mix(stroke, 1.4f, t));
        if (level < 1) {
            ink(TrioRenderer.withAlpha(fg, a.trackAlpha), alpha);
            trace(c, topGap, bottomGap, sideGap, 1f);
        }
        if (level > 0) {
            ink(parts.outlineColor, alpha);
            trace(c, topGap, bottomGap, sideGap, level);
        }
    }

    private void arc(float x, float y, float radius, float start) {
        corner.set(x, y, x + 2 * radius, y + 2 * radius);
        outline.arcTo(corner, start, 90f, false);
    }

    private void trace(Canvas c, float topGap, float bottomGap, float sideGap, float fraction) {
        float half = measure.getLength() * .5f;
        float side = half - topGap - bottomGap;
        float distance = 2f * side * fraction;
        segment.rewind();
        measure.getSegment(bottomGap, bottomGap + Math.min(side, distance), segment, true);
        if (distance > side) {
            float start = half + topGap, end = start + distance - side, right = 1.5f * half;
            if (sideGap <= 0f) measure.getSegment(start, end, segment, topGap > 0f);
            else {
                measure.getSegment(start, Math.min(end, right - sideGap), segment, topGap > 0f);
                if (end > right + sideGap) measure.getSegment(right + sideGap, end, segment, true);
            }
        }
        c.drawPath(segment, paint);
    }

    private void drawSignals(Canvas c, float originX, float originY, float x, float y, int fg, float p) {
        if (p >= SIGNAL_END || signal.getAlpha() == 0 || signal.getVisibility() != View.VISIBLE) return;
        // Clear the battery edge before growing vertical bars.
        float slide = ramp(p, .01f, .64f);
        float rise = ramp(p, .30f, SIGNAL_END);
        boolean dual = signal.dots >= 0;
        float zoom = signal.getScaleX();
        float left = signal.getX() + signal.getPivotX() * (1f - zoom);
        float top = signal.getY() + signal.getPivotY() * (1f - zoom);
        top += labelInset * zoom;
        boolean parallel = dual && TrioConfig.appearance(true).parallelSignal;
        float width = TrioRenderer.signalColumnWidth(signal.getWidth(), parallel) * zoom;
        float height = (signal.getHeight() - labelInset) * zoom;
        float s = TrioRenderer.signalScale(width, height);
        float barW = TrioGeometry.STACK_BAR_W * s;
        float x0 = left + (width - TrioGeometry.STACK_INK_W * s + barW) / 2f;
        float baseline = top + TrioRenderer.signalBaseline(height, dual && !parallel, s);
        float dotY = baseline + (TrioGeometry.STACK_DOT_GAP + TrioGeometry.STACK_DOT_D * .5f) * s;
        paint.setStyle(Paint.Style.FILL);
        for (int band = 0; band < 2; band++) {
            boolean bars = band == 0 || parallel;
            float start = x0 + (parallel && band == 1 ? signal.getWidth() * zoom - width : 0f);
            int source = !dual && parts.radius[0] == 0 ? 1 - band : band;
            boolean present = parts.radius[source] > 0;
            boolean wanted = bars || dual;
            if (!present && !wanted) continue;
            float alpha = !wanted ? 1f - slide : present ? 1f : ramp(p, .12f, .42f);
            float r = mix(parts.radius[source] * scale,
                    (bars ? barW : TrioGeometry.STACK_DOT_D * s) * .5f, present ? rise : slide);
            float lift = (bars ? -1f : 1f) * (r + stroke * .65f)
                    * 4f * slide * (1f - slide);
            int active = slide < .5f && present ? parts.active[source] : (band == 0 ? signal.bars : signal.dots);
            for (int i = 0; i < 4; i++) {
                int j = source * 4 + i;
                float fromX = present ? originX + parts.dotX[j] * scale : x + (i - 1.5f) * stroke;
                float fromY = present ? originY + parts.dotY[j] * scale : y + (bars ? -.5f : .5f) * sourceHeight;
                float cx = mix(fromX, start + i * TrioGeometry.STACK_PITCH * s, slide);
                float cy = mix(fromY, bars ? baseline - TrioGeometry.STACK_BAR_H[i] * s * .5f : dotY, rise) + lift;
                float half = bars ? mix(r, TrioGeometry.STACK_BAR_H[i] * s * .5f, rise) : r;
                ink(i < active ? fg : TrioRenderer.withAlpha(fg, a.trackAlpha), alpha);
                c.drawRoundRect(cx - r, cy - half, cx + r, cy + half, r, r, paint);
            }
        }
    }

    private void ink(int color, float opacity) {
        paint.setColor(color);
        paint.setAlpha(Math.round(Color.alpha(color) * opacity));
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
}
