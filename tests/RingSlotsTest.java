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
import android.os.Bundle;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * Executes production placement, transport and drawing against desktop Android shims.
 *
 * <p>Covers the priority-list model: each of the three zones holds an ORDERED list of
 * candidate pieces, and the first one with something to draw on the current frame wins the
 * zone. That replaces the one-piece-per-zone slots this file used to describe, so the
 * assertions below are about order and fallback rather than about a single id per zone.
 */
public final class RingSlotsTest {
    static int checks;
    static final int SIZE = 480;
    static void ok(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    static TrioSettings base() {
        TrioSettings s = TrioSettings.defaults();
        s.enabled = s.showWifi = s.showMobile = s.showValue = s.showBolt = true;
        s.mobileTypeMode = Prefs.MOBILE_TYPE_IN_RING;
        s.trioStyle = Prefs.STYLE_RING;
        // Three empty zones. The cases that want a placement build it explicitly, so a
        // switch alone can be shown to draw nothing.
        s.ringZones = Prefs.decodeLayout(Prefs.EMPTY_LAYOUT);
        return s;
    }
    /** The ids in one zone, which is the priority order. */
    static int[] zone(TrioSettings s, int z) { return s.ringZones[z]; }
    public static void main(String[] args) throws Exception {
        defaults(); encoding(); placement(); priority(); ownership(); lowPriority();
        dualSignal();
        controlCenter();
        System.out.println("PASS: " + checks + " placement and ownership assertions");
        if (args.length == 0 || !"--logic-only".equals(args[0])) {
            pixels();
            inlineCharge();
            chargingStyles();
            signalColumn();
            parallelSignal();
            valueSizes();
            largerReadings();
            capsuleOutline();
            shadeMorph();
            System.out.println("PASS: " + checks + " free-ring assertions including pixels");
        }
    }

    static void shadeMorph() {
        float p = 0;
        for (float target : new float[]{.4f, .18f, 1f, .9f, .1f, .6f, 0f}) {
            float start = p;
            for (int frame = 0; frame < 24; frame++) {
                float next = ShadeGeometry.advance(p, target, frame == 0 ? 0 : 16, frame * 16L);
                ok(next >= Math.min(p, target) && next <= Math.max(p, target), "no overshoot");
                if (frame == 0 && start == 1f) {
                    ok(!ShadeGeometry.atNative(next, target), "retain first reverse frame at 100%");
                }
                p = next;
            }
            ok(p == target, "reached gesture target " + target);
        }
        ok(ShadeGeometry.advance(.1f, 1f, 5000, 0) < .4f, "held gesture cannot skip the morph");
        ok(ShadeGeometry.advance(.1f, 1f, 210, 210) < .4f, "cold draw leaves intermediate frames");
        ok(ShadeGeometry.advance(.1f, 1f, 900, 900) == 1f, "fling catches up after missed frames");
        ok(ShadeGeometry.atNative(1f, 1f), "return ownership at full expansion");

        for (int style : new int[]{Prefs.STYLE_RING, Prefs.STYLE_CAPSULE}) {
            for (int level : new int[]{0, 76, 100}) {
                TrioSettings s = base();
                s.trioStyle = style;
                s.showSim1 = s.showSim2 = true;
                s.ringZones = Prefs.decodeLayout(style == Prefs.STYLE_RING ? "7|3|8|" : "7|3,4|8|1,5");
                s.capsuleCentered = level != 0;
                TrioState state = new TrioState();
                state.level = level;
                state.slotLevels = new int[]{4, 3};
                state.wifiPresent = false;
                state.mobileType = "5G";
                Graphics2D g = new BufferedImage(240, 140, BufferedImage.TYPE_INT_ARGB).createGraphics();
                int[] digits = {0};
                Canvas c = new Canvas(g) {
                    @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) {
                        if (text.equals(Integer.toString(level))) digits[0]++;
                        super.drawText(text, x, y, paint);
                    }
                };
                TrioRenderer.MorphParts parts = new TrioRenderer.MorphParts();
                TrioRenderer.drawState(c, 240, 140, state, s, parts);
                ok(digits[0] == 0 && parts.size > 0, "no second reading in accessory layer");
                ok(parts.radius[0] > 0 && parts.radius[1] > 0, "both rows start with dots");
                ok(parts.topGap > 0 && parts.bottomGap > 0, "both openings retained");
                ok(parts.active[0] == 4 && parts.active[1] == 3, "capture actual SIM readings");
                TrioRenderer.drawState(c, 240, 140, state, s);
                ok(digits[0] == 1, "normal renderer still owns the reading");
                g.dispose();
            }
        }
    }

    /** A fresh install starts blank; nothing is shipped in any zone. */
    static void defaults() {
        TrioSettings fresh = TrioSettings.defaults();
        for (int z = 0; z < Prefs.ZONE_COUNT; z++) {
            ok(zone(fresh, z).length == 0, "a fresh install starts with zone " + z + " empty");
        }
        ok(Prefs.EMPTY_LAYOUT.equals(Prefs.encodeLayout(fresh.ringZones)),
                "the empty layout round-trips as the empty layout");
    }

    /** The string encoding: round trip, tolerance for junk, and the migration from ints. */
    static void encoding() {
        // Zone 1 carries the value rather than the mobile row: decode's repair
        // moves a stored middle signal row to the bottom band by design, so a
        // mobile fixture here would not (and should not) survive as-is.
        int[][] zones = { { Prefs.PART_VALUE, Prefs.PART_WIFI }, { Prefs.PART_VALUE }, {} };
        String encoded = Prefs.encodeLayout(zones);
        ok("3,1|3||".equals(encoded), "the encoding keeps order and empty zones: " + encoded);
        int[][] back = Prefs.decodeLayout(encoded);
        for (int z = 0; z < 3; z++) {
            ok(Arrays.equals(back[z], zones[z]), "zone " + z + " survives the round trip");
        }
        // Order is the data, so it must not be normalised into sorted order.
        // Value and wifi rather than the mobile row: decoding migrates the
        // legacy mobile id to a SIM id under the dual-SIM model, and the point
        // here is order, not migration.
        int[][] ordered = { { Prefs.PART_VALUE, Prefs.PART_WIFI }, {}, {} };
        ok(Arrays.equals(Prefs.decodeLayout(Prefs.encodeLayout(ordered))[0], ordered[0]),
                "a deliberately reversed list stays reversed");

        // Junk is dropped piece by piece rather than rejecting the whole layout: one
        // damaged entry must not blank the other two zones.
        int[][] tolerant = Prefs.decodeLayout("3,x,99,0,-1,1|2||");
        ok(Arrays.equals(tolerant[0], new int[] { Prefs.PART_VALUE, Prefs.PART_WIFI }),
                "unknown ids are dropped, the rest of the zone survives");
        // The mobile row sat in the middle section, so decoding both repairs it
        // down to the bottom band and migrates the legacy id to a SIM id.
        ok(Arrays.equals(tolerant[2], new int[] { Prefs.PART_SIM_1 }),
                "a middle signal row is repaired to the bottom as a SIM id");
        ok(tolerant[1].length == 0, "the middle section is emptied by the repair");
        // A duplicate in one zone would draw the same thing twice and make the priority
        // list ambiguous about which copy wins.
        int[][] dupe = Prefs.decodeLayout("3,3,1|||");
        ok(Arrays.equals(dupe[0], new int[] { Prefs.PART_VALUE, Prefs.PART_WIFI }),
                "a duplicate inside one zone is collapsed");
        ok(Prefs.decodeLayout(null)[0].length == 0, "null decodes to empty");
        ok(Prefs.decodeLayout("")[0].length == 0, "an empty string decodes to empty");
        ok(Prefs.decodeLayout("|||")[0].length == 0, "extra sections are ignored");

        // The retired packed encodings, four-bit then three-bit.
        String fourBit = Prefs.migrateLayout(String.valueOf(
                Prefs.packRingParts(Prefs.PART_VALUE, Prefs.PART_WIFI, Prefs.PART_MOBILE)), null);
        int[][] migrated = Prefs.decodeLayout(fourBit);
        // The legacy mobile id migrates to a SIM id; the wifi row keeps its
        // middle placement (repair moves mobile-family rows only).
        ok(migrated[0][0] == Prefs.PART_VALUE && migrated[1][0] == Prefs.PART_WIFI
                && migrated[2][0] == Prefs.PART_SIM_1,
                "the four-bit layout migrates every zone");
        for (int z = 0; z < 3; z++) {
            ok(migrated[z].length == 1, "migration produces one candidate per non-empty zone");
        }
        // The three-bit value is a valid four-bit one too, which is exactly why the widths
        // are a parameter: reading it with four-bit shifts scatters the pieces.
        String threeBit = Prefs.migrateLayout(null, String.valueOf(1 | 3 << 3 | 2 << 6));
        int[][] old = Prefs.decodeLayout(threeBit);
        ok(old[0][0] == Prefs.PART_WIFI && old[1][0] == Prefs.PART_VALUE
                && old[2][0] == Prefs.PART_SIM_1, "the three-bit layout migrates to the same zones");
        ok(Prefs.decodeLayout(Prefs.migrateLayout(null, null))[0].length == 0,
                "no stored layout at all migrates to empty");
        // -1 was the automatic-layout sentinel; there is no automatic layout to restore, and
        // promoting it to the old shipped three slots would contradict "fresh is blank".
        ok(Prefs.decodeLayout(Prefs.migrateLayout("-1", null))[0].length == 0,
                "the retired automatic sentinel migrates to empty");

        // Transport: every zone shape survives the bundle and the remote key update.
        // The fixture's middle "2" decodes away (repair moves it to the bottom,
        // where the SIM row already holds its migrated id), so the transported
        // shape is the three-zone remnant the current model actually keeps.
        TrioSettings s = base();
        s.ringZones = Prefs.decodeLayout("3,1|7,8|");
        ok(Arrays.deepEquals(s.copy().ringZones, s.ringZones), "copy keeps the lists");
        ok(TrioSettings.fromBundle(s.toBundle()).equals(s), "bundle round trip");
        TrioSettings other = base();
        ok(other.applyKeyFrom(s, Prefs.KEY_RING_LAYOUT)
                && Arrays.deepEquals(other.ringZones, s.ringZones), "remote key update");
        Bundle partial = new Bundle();
        partial.putBoolean(Prefs.KEY_SHOW_WIFI, false);
        ok(Arrays.deepEquals(TrioSettings.fromBundle(partial, s).ringZones, s.ringZones),
                "an unrelated broadcast preserves the layout");
        ok(!base().equals(s), "the layout participates in equality");
    }

    /** Adding, promoting, moving and removing pieces. */
    static void placement() {
        // Adding puts the piece at the FRONT, because the newest choice is the one that wins.
        TrioSettings s = base();
        s = TrioZones.withPiece(s, 0, TrioZones.Part.VALUE);
        s = TrioZones.withPiece(s, 0, TrioZones.Part.WIFI);
        ok(Arrays.equals(zone(s, 0), new int[] { Prefs.PART_WIFI, Prefs.PART_VALUE }),
                "a second piece is added behind the first");

        // Promoting an existing piece moves it, it does not duplicate it.
        s = TrioZones.withPiece(s, 0, TrioZones.Part.VALUE);
        ok(Arrays.equals(zone(s, 0), new int[] { Prefs.PART_VALUE, Prefs.PART_WIFI }),
                "re-adding promotes instead of duplicating");

        // Moving to another zone removes it from the source: one piece, one place.
        s = TrioZones.withPiece(s, 1, TrioZones.Part.VALUE);
        ok(Arrays.equals(zone(s, 0), new int[] { Prefs.PART_WIFI }),
                "the moved piece leaves its old zone");
        ok(Arrays.equals(zone(s, 1), new int[] { Prefs.PART_VALUE }), "and lands in the new one");

        // Removing one entry reveals what was behind it. withPiece(null) is the "clear this
        // zone" operation instead, which is why the drop is a separate call.
        s = base();
        s = TrioZones.withPiece(s, 0, TrioZones.Part.VALUE);
        s = TrioZones.withPiece(s, 0, TrioZones.Part.WIFI);
        TrioSettings dropped = TrioZones.withoutAt(s, 0, 0);
        ok(zone(dropped, 0).length == 1, "dropping the head keeps the rest of the chain");
        ok(zone(dropped, 0)[0] == Prefs.PART_VALUE, "and the next candidate is revealed");
        ok(zone(s, 0).length == 2, "dropping does not mutate its input");
        ok(zone(TrioZones.withoutAt(s, 0, 5), 0).length == 2,
                "dropping an index that does not exist is a no-op");
        TrioSettings cleared = TrioZones.withPiece(s, 0, null);
        ok(zone(cleared, 0).length == 0, "withPiece(null) clears the whole zone");

        // Reordering within a zone.
        s = base();
        s = TrioZones.withPiece(s, 0, TrioZones.Part.VALUE);
        s = TrioZones.withPiece(s, 0, TrioZones.Part.WIFI);
        TrioSettings up = TrioZones.moveWithin(s, 0, 1, -1);
        ok(Arrays.equals(zone(up, 0), new int[] { Prefs.PART_VALUE, Prefs.PART_WIFI }),
                "one place up promotes");
        ok(Arrays.equals(zone(s, 0), new int[] { Prefs.PART_WIFI, Prefs.PART_VALUE }),
                "reordering does not mutate its input");
        ok(Arrays.equals(zone(TrioZones.moveWithin(s, 0, 0, -1), 0), zone(s, 0)),
                "moving the head further up is a no-op");
        ok(Arrays.equals(zone(TrioZones.moveWithin(s, 1, 0, 1), 1), zone(s, 1)),
                "moving in an empty zone is a no-op");

        // Placing a piece turns its own switch on, so a fresh install does not draw an
        // empty reserved zone.
        TrioSettings off = base();
        off.showWifi = off.showValue = off.showMobile = false;
        TrioSettings on = TrioZones.withPiece(off, 0, TrioZones.Part.WIFI);
        ok(on.showWifi, "placing the arcs switches them on");
        ok(!off.showWifi, "the input is not mutated");

        // Placement accepts whatever the zone accepts - the retired aggregate
        // meter included, because stored layouts may still hold it. The picker
        // is stricter: it offers the accepted AND unretired set. The middle
        // band refuses signal rows, so "everything everywhere" is no longer
        // the rule for either.
        for (TrioZones.Zone z : TrioZones.Zone.values()) {
            for (TrioZones.Part part : TrioZones.Part.values()) {
                final boolean accepted = TrioZones.ringAccepts(z, part);
                TrioSettings placed = TrioZones.withPiece(base(), z.ordinal(), part);
                final int[] landed = zone(placed, z.ordinal());
                ok((landed.length > 0 && landed[0] == TrioZones.encodePart(part)) == accepted,
                        "placement succeeds exactly for the accepted: " + part + "/" + z);
                ok(TrioZones.placementChoices(z, base(), 0).contains(part)
                                == (accepted && TrioZones.placeableParts().contains(part)),
                        "picker offers the accepted and unretired: " + part + "/" + z);
            }
        }
    }

    /** The fallback chain: the first candidate that can draw wins, later ones step in. */
    static void priority() {
        TrioSettings s = base();
        s = TrioZones.withPiece(s, 0, TrioZones.Part.VALUE);   // head
        s = TrioZones.withPiece(s, 0, TrioZones.Part.WIFI);    // promoted to head
        // Now the chain is [WIFI, VALUE]: the arcs lead.
        ok(Arrays.equals(zone(s, 0), new int[] { Prefs.PART_WIFI, Prefs.PART_VALUE }),
                "the chain is recorded in priority order");

        TrioAppearance a = TrioAppearance.of(s);
        ok(a.ring(79, false, 3, "5G", 2).parts[0] == Prefs.PART_WIFI,
                "the head wins when it can draw");
        // With Wi-Fi off the head cannot draw, so the percentage behind it takes the zone -
        // the fallback, not an empty third.
        TrioSettings noWifi = s.copy();
        noWifi.showWifi = false;
        ok(TrioAppearance.of(noWifi).ring(79, false, 3, "5G", 2).parts[0] == Prefs.PART_VALUE,
                "the fallback takes over when the head has nothing to draw");
        // Order is what decides: reversed, the percentage leads even with Wi-Fi available.
        TrioSettings reversed = s.copy();
        reversed.ringZones = Prefs.decodeLayout("3,1||");
        ok(TrioAppearance.of(reversed).ring(79, false, 3, "5G", 2).parts[0] == Prefs.PART_VALUE,
                "the recorded order decides, not the piece's kind");
        // Nothing drawable at all leaves the zone empty rather than painting a stale piece.
        TrioSettings none = s.copy();
        none.showWifi = none.showValue = false;
        ok(TrioAppearance.of(none).ring(79, false, 3, "5G", 2).parts[0] == Prefs.PART_NONE,
                "a zone with no drawable candidate is empty");
        // The bolt only exists while charging, so it steps aside on an idle frame. It is
        // added LAST so it heads the chain - withPiece puts the newest piece at the front.
        TrioSettings charging = base();
        charging = TrioZones.withPiece(charging, 0, TrioZones.Part.VALUE);
        charging = TrioZones.withPiece(charging, 0, TrioZones.Part.BOLT);
        ok(Arrays.equals(zone(charging, 0), new int[] { Prefs.PART_BOLT, Prefs.PART_VALUE }),
                "the bolt heads the chain");
        ok(TrioAppearance.of(charging).ring(79, true, 3, "5G", 2).parts[0] == Prefs.PART_BOLT,
                "the bolt leads while charging");
        ok(TrioAppearance.of(charging).ring(79, false, 3, "5G", 2).parts[0] == Prefs.PART_VALUE,
                "and the percentage steps in while idle");
    }

    static void lowPriority() {
        TrioSettings s = base();
        s.ringZones = Prefs.decodeLayout("7|1,5,3|8|");
        ok(!s.lowShowsValue && TrioAppearance.of(s).ring(10, false, 3, "5G", 2).wifi,
                "#68 opt-in keeps the original Wi-Fi winner");
        TrioSettings on = s.copy();
        on.lowShowsValue = true;
        ok(!s.equals(on) && on.copy().lowShowsValue && TrioSettings.fromBundle(on.toBundle()).lowShowsValue,
                "#68 setting survives copy and broadcast");
        ok(s.applyKeyFrom(on, Prefs.KEY_LOW_SHOWS_VALUE) && s.lowShowsValue, "#68 live update");
        for (int threshold : new int[]{5, 20, 40, 50}) {
            s.lowThreshold = threshold;
            TrioAppearance a = TrioAppearance.of(s);
            for (int level : new int[]{threshold + 1, threshold, threshold - 1, 0, -1, threshold + 1}) {
                for (int wifi : new int[]{-1, 3}) {
                    boolean low = level >= 0 && level <= threshold;
                    TrioAppearance.Ownership o = a.ownership(level, false, wifi, "5G", 2,
                            wifi >= 0, true, false);
                    ok(o.value == low && o.wifi == (!low && wifi >= 0) && o.type == (!low && wifi < 0),
                            "#68 handoff at " + level + "/" + threshold + " wifi=" + wifi);
                }
            }
            ok(Arrays.equals(a.ringZones[1], new int[]{1,5,3}), "#68 order survives recovery");
        }
        s.showValue = false;
        ok(TrioAppearance.of(s).ring(10, false, 3, "5G", 2).wifi, "#68 respects hidden percentage");
        s.showValue = true;
        s.ringZones = Prefs.decodeLayout("3|1,5||");
        ok(TrioAppearance.of(s).ring(10, false, 3, "5G", 2).wifi, "#68 no duplicate from another band");
        s.chargingShowsValue = true;
        ok(TrioAppearance.of(s).ring(90, true, 3, "5G", 2).valueInCentre, "#68 charging still independent");
        s.trioStyle = Prefs.STYLE_CAPSULE;
        s.ringZones = Prefs.decodeLayout("|1,5,3||");
        ok(TrioAppearance.of(s).ownership(10, false, 3, "5G", 2, true, true, false).wifi,
                "#68 capsule retains its own priority");
    }

    /** Ownership follows the final frame, never the mere presence of a candidate. */
    static void ownership() {
        TrioSettings s = base();
        ok(owned(s, false, 3).mask == 0, "an empty ring replaces no native component");
        s.ringZones = Prefs.decodeLayout("3,1|||");
        TrioAppearance a = TrioAppearance.of(s);
        ok(a.hasRingPart(Prefs.PART_WIFI), "the losing candidate stays configured");
        ok(!owned(s, false, 3).wifi && owned(s, false, 3).value,
                "a drawable percentage hands the lower-priority Wi-Fi back");
        s.showValue = false;
        ok(owned(s, false, 3).wifi, "Wi-Fi takes ownership when the head cannot draw");
        s.showValue = true;
        s.ringZones[2] = new int[] { Prefs.PART_WIFI };
        ok(owned(s, false, 3).wifi, "winning in another drawn zone still owns Wi-Fi");

        s.ringZones = Prefs.decodeLayout("4,1|||");
        ok(owned(s, false, 3).wifi && !owned(s, false, 3).bolt,
                "idle frame draws Wi-Fi rather than the unavailable bolt");
        ok(!owned(s, true, 3).wifi && owned(s, true, 3).bolt,
                "charging swaps Wi-Fi ownership for bolt ownership without a settings edit");
        ok(!owned(s, false, -1).wifi, "no Wi-Fi reading cannot claim a native icon");
        s.ringZones = Prefs.decodeLayout("3,4|||");
        ok(!owned(s, true, 3).bolt, "a placed but displaced bolt is handed back");

        s.ringZones = Prefs.decodeLayout("|1||");
        s.chargingShowsValue = true;
        ok(owned(s, false, 3).wifi, "Wi-Fi wins the configured centre while idle");
        ok(!owned(s, true, 3).wifi && owned(s, true, 3).value,
                "charging's final centre override releases the displaced Wi-Fi");
        s.chargingShowsValue = false;

        s.showSim1 = s.showSim2 = true;
        s.ringZones = Prefs.decodeLayout("3,7||3,8|");
        ok(!owned(s, false, 3).mobile, "two losing SIM candidates claim no native slot");
        s.ringZones[2] = new int[] { Prefs.PART_SIM_2 };
        ok(owned(s, false, 3).mobile, "one winning SIM row claims the native mobile group");
        s.showSim2 = false;
        ok(!owned(s, false, 3).mobile, "switching the winning row off releases mobile");

        s.ringZones = Prefs.decodeLayout("|1,6||");
        ok(TrioAppearance.of(s).usesClock(), "a queued clock keeps its time string ready");
        ok(!owned(s, false, 3).clock, "Wi-Fi winning over the clock leaves the native clock");
        ok(owned(s, false, -1).clock, "the clock fallback takes over when Wi-Fi loses ink");
        ok(!TrioAppearance.of(s).ownership(79, false, -1, "5G", 2, false, false, false).clock,
                "an unformatted clock cannot hide the system's time");
        s.ringZones = Prefs.decodeLayout("3,5|||");
        ok(!owned(s, false, 3).type, "a lower-priority network type is handed back");
        s.ringZones = Prefs.decodeLayout("5,3|||");
        ok(owned(s, false, 3).type, "a winning type is owned");
        ok(!TrioAppearance.of(s).ownership(79, false, 3, "", 2, true, true, false).type,
                "an unavailable type is not owned");

        s.ringZones = Prefs.decodeLayout("|||1,6");
        ok(owned(s, false, 3).mask == 0 && !TrioAppearance.of(s).usesClock(),
                "the ring never claims the capsule's undrawn LEFT cell");
        s.ringZones = Prefs.decodeLayout("1|6|7|");
        s.enabled = false;
        ok(owned(s, true, 3).mask == 0, "master off releases every native component");
        s.enabled = s.showSim1 = true;
        TrioAppearance.Ownership island = TrioAppearance.of(s)
                .ownership(79, true, 3, "5G", 2, true, true, true);
        ok(!island.wifi && !island.clock && !island.bolt && !island.value,
                "the hidden island glyph claims no visible in-glyph reading");
        ok(island.mobile && island.outSignal, "the island's existing signal fallback stays owned");
        s.signalMode = Prefs.SIGNAL_OUT_RING;
        s.stackedSignal = false;
        ok(!owned(s, false, 3).mobile, "native out-of-ring signal remains native");
        s.stackedSignal = true;
        ok(owned(s, false, 3).mobile && owned(s, false, 3).outSignal,
                "the explicit stacked reading owns the mobile group");

        s = base();
        s.trioStyle = Prefs.STYLE_CAPSULE;
        s.ringZones = Prefs.decodeLayout("|3,4||1,6");
        ok(owned(s, true, 3).wifi && owned(s, true, 3).value
                        && !owned(s, true, 3).bolt && !owned(s, true, 3).clock,
                "capsule left and right use their actual independent winners");
        ok(owned(s, false, -1).clock, "capsule clock behind Wi-Fi becomes the real winner");
        s.showSim1 = true;
        s.ringZones = Prefs.decodeLayout("3,7|||");
        ok(!owned(s, false, 3).mobile, "capsule's losing signal candidate is not a dot row");
        s.ringZones = Prefs.decodeLayout("7,3|||");
        ok(owned(s, false, 3).mobile, "capsule's actual dot band owns mobile");
        s.ringZones = Prefs.decodeLayout("4|||");
        ok(owned(s, false, 3).mask == 0 && !TrioAppearance.of(s).usesClock(),
                "configured but unavailable candidates must not resurrect the legacy layout");
        s.ringZones = Prefs.decodeLayout(Prefs.EMPTY_LAYOUT);
        ok(owned(s, false, 3).clock && owned(s, false, 3).wifi,
                "untouched capsule keeps the shipped clock and Wi-Fi fallback");
        ok(owned(s, true, 3).bolt && !owned(s, true, 3).wifi,
                "legacy capsule also releases Wi-Fi when charging displaces it");

        s.trioStyle = Prefs.STYLE_RECT;
        s.ringZones = Prefs.decodeLayout("4|||");
        ok(owned(s, false, 3).wifi && !owned(s, true, 3).wifi,
                "rectangle ownership follows its bolt-before-Wi-Fi arbitration too");
    }

    static TrioAppearance.Ownership owned(TrioSettings s, boolean charging, int wifiLevel) {
        return TrioAppearance.of(s).ownership(79, charging, wifiLevel, "5G", 2,
                wifiLevel >= 0, true, false);
    }

    static BufferedImage draw(TrioSettings s, TrioAppearance.Ring r, int level,
                              boolean batteryOnly) throws Exception {
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        Canvas c = new Canvas(g); c.scale(4f, 4f);
        if (batteryOnly) {
            // Clearing parts[2] closes the bottom opening and changes both arcs.
            // Render the same battery underneath the original, unmodified frame.
            Method battery = TrioRenderer.class.getDeclaredMethod("drawBattery", Canvas.class,
                    int.class, int.class, int.class, TrioAppearance.class,
                    float.class, float.class, float.class, float.class, float.class);
            battery.setAccessible(true);
            battery.invoke(null, c, level, 0xffff0000, 0xffffffff, TrioAppearance.of(s),
                    r.gapStart(), r.gapEnd(), r.sweep(), r.arcStart(), 0f);
            g.dispose(); return image;
        }
        Method draw = TrioRenderer.class.getDeclaredMethod("drawFreeRing", Canvas.class, int.class,
                boolean.class, int.class, int.class, int[].class, String.class, int.class,
                int.class, TrioAppearance.class, TrioAppearance.Ring.class, TrioRenderer.MorphParts.class,
                float.class, int.class);
        draw.setAccessible(true);
        draw.invoke(null, c, level, false, 3, 4, new int[] {2, 4}, "5GA", 0xffff0000,
                0xffffffff, TrioAppearance.of(s), r, null, r.bolt ? 1f : 0f, 0xffff0000);
        g.dispose(); return image;
    }

    static void controlCenter() {
        Bundle old = new Bundle();
        old.putBoolean(Prefs.KEY_SHADE_DETAILS, true);
        old.putBoolean(Prefs.KEY_SHADE_POWER, true);
        old.putBoolean(Prefs.KEY_SHADE_TEMP, false);
        TrioSettings upgraded = TrioSettings.fromBundle(old);
        ok(upgraded.shadeTop == Prefs.READING_POWER && upgraded.shadeBottom == 0,
                "upgrade fixed control center switches");
        old.putInt(Prefs.KEY_SHADE_TOP, Prefs.READING_NONE);
        old.putInt(Prefs.KEY_SHADE_BOTTOM, 999);
        ok(!TrioAppearance.of(upgraded).forControlCenter(TrioSettings.fromBundle(old)).perfAnywhere(),
                "empty and invalid rows never revive old readings");
        for (int layout = 0; layout <= Prefs.SHADE_DATA; layout++) {
            for (int type = 0; type <= Prefs.SHADE_TYPE_OFF; type++) {
                TrioSettings s = base();
                s.shadeNative = s.shadeDetails = s.perfPower = s.typeHideOnWifi = true;
                s.shadeSignal = layout;
                s.shadeType = type;
                s.shadeTop = Prefs.READING_VOLTAGE;
                s.shadeBottom = Prefs.READING_CURRENT;
                TrioSettings delivered = TrioSettings.fromBundle(s.copy().toBundle(), base());
                TrioAppearance bar = TrioAppearance.of(delivered);
                TrioAppearance cc = bar.forControlCenter(delivered);
                ok(cc.parallelSignal == (layout == Prefs.SHADE_PARALLEL)
                        && cc.dataSimOnly == (layout == Prefs.SHADE_DATA), "header signal layout");
                ok(cc.combinedSignal() == (type == Prefs.SHADE_TYPE_ABOVE)
                        && cc.typeOutOfRing == (type == Prefs.SHADE_TYPE_ABOVE
                            || type == Prefs.SHADE_TYPE_BESIDE), "header type placement");
                ok(cc.readoutTop == Prefs.READING_VOLTAGE && cc.readoutBottom == Prefs.READING_CURRENT
                        && cc.perfAnywhere(), "header rows survive transport");
                ok(!bar.signalOutOfRing && bar.typeInRing && bar.typeHideOnWifi && bar.perfPower,
                        "custom settings leave status bar alone");
                delivered.shadeNative = false;
                cc = TrioAppearance.of(delivered).forControlCenter(delivered);
                ok(!cc.signalOutOfRing && cc.readoutTop == Prefs.READING_VOLTAGE,
                        "independent readings without native battery");
                delivered.shadeDetails = false;
                bar = TrioAppearance.of(delivered);
                ok(bar.forControlCenter(delivered) == bar, "turning off both overrides follows status bar");
            }
        }
    }

    static void dualSignal() {
        Bundle legacy = new Bundle();
        legacy.putBoolean(Prefs.KEY_DUAL_SIM, true);
        legacy.putBoolean(Prefs.KEY_ENABLED, true);
        // The manager reads the full legacy snapshot and sends a normalized patch.
        android.content.SharedPreferences prefs = new android.content.SharedPreferences() {
            public boolean contains(String k) { return legacy.containsKey(k); }
            public boolean getBoolean(String k, boolean d) { return legacy.getBoolean(k, d); }
            public int getInt(String k, int d) { return legacy.getInt(k, d); }
            public String getString(String k, String d) { return legacy.getString(k, d); }
            public Editor edit() { throw new AssertionError("migration must be read-only"); }
        };
        TrioSettings s = TrioSettings.fromBundle(TrioSettings.from(prefs, 3f).toBundle(), base());
        TrioAppearance.Ring frame = TrioAppearance.of(s).ring(70, false, -1, "5G", 2);
        ok(frame.parts[0] == Prefs.PART_SIM_1 && frame.parts[1] == Prefs.PART_VALUE
                && frame.parts[2] == Prefs.PART_SIM_2, "1.6 dual switch without layout");
        legacy.putString(Prefs.KEY_RING_LAYOUT, Prefs.EMPTY_LAYOUT);
        s = TrioSettings.fromBundle(legacy);
        ok(!TrioAppearance.of(s).drawsAnySimRow()
                && !TrioAppearance.of(TrioSettings.from(prefs, 3f)).drawsAnySimRow(),
                "explicit empty layout stays empty");
        legacy.putString(Prefs.KEY_RING_LAYOUT, "1|3|2");
        s = TrioSettings.fromBundle(legacy);
        ok(s.showSim1 && s.showSim2 && s.ringZones[2][0] == Prefs.PART_SIM_1
                && s.ringZones[0][0] == Prefs.PART_SIM_2 && s.ringZones[0][1] == Prefs.PART_WIFI,
                "old aggregate and dual switch keep other candidates");
        s = base();
        s.showMobile = false;
        s.enableSignalRow(Prefs.PART_SIM_2);
        s.enableSignalRow(Prefs.PART_SIM_1);
        s.enableSignalRow(Prefs.PART_SIM_2);
        ok(s.showMobile && s.ringZones[0].length == 1 && s.ringZones[2].length == 1
                && s.ringZones[0][0] == Prefs.PART_SIM_1 && s.ringZones[2][0] == Prefs.PART_SIM_2,
                "switch assigns an unplaced card once");
        s.ringZones[0] = new int[] { Prefs.PART_TYPE, Prefs.PART_SIM_1 };
        s.showSim1 = false;
        s.enableSignalRow(Prefs.PART_SIM_1);
        ok(s.showSim1 && s.ringZones[0][0] == Prefs.PART_TYPE, "honor explicit priority on re-enable");
        int[] reading = new int[2];
        TrioRenderer.outSignalLevels(true, 2, new int[] {4, -1}, 1, reading);
        ok(reading[0] == 2 && reading[1] < 0, "do not substitute the other SIM for the data SIM");
        TrioRenderer.outSignalLevels(false, 2, new int[] {-1, 0}, 1, reading);
        ok(reading[0] == 0 && reading[1] < 0, "zero bars still means a present SIM");
    }

    static void parallelSignal() {
        for (int style : new int[] { Prefs.STYLE_RING, Prefs.STYLE_CAPSULE }) {
            TrioSettings s = base();
            s.trioStyle = style;
            s.signalMode = Prefs.SIGNAL_PARALLEL;
            s.mobileTypeMode = Prefs.MOBILE_TYPE_OUT_RING;
            s.typeOnSignal = s.shadeNative = true;
            TrioAppearance a = TrioAppearance.of(TrioSettings.fromBundle(s.toBundle(), base()));
            ok(a.parallelSignal && a.combinedSignal() && a.stackedOut(), "parallel round trip");
            ok(!a.forControlCenter(s).parallelSignal, "native header remains stacked");
            int h = 100, w = TrioRenderer.outSignalWidth(h);
            int total = TrioRenderer.signalColumnHeight(h, "5G", a);
            int pair = TrioRenderer.signalWidth(h, 4, a);
            ok(pair > w * 2 && TrioRenderer.signalWidth(h, -1, a) == w, "release second column");
            BufferedImage both = new BufferedImage(pair, total, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = both.createGraphics();
            TrioRenderer.drawSignalColumn(new Canvas(g), pair, total, 1, 4, -1, "4G", "5G", a);
            g.dispose();
            for (int i = 0; i < 2; i++) {
                BufferedImage single = new BufferedImage(w, total, BufferedImage.TYPE_INT_ARGB);
                g = single.createGraphics();
                TrioRenderer.drawSignalColumn(new Canvas(g), w, total, i == 0 ? 1 : 4, -1,
                        -1, i == 0 ? "4G" : "5G", a);
                g.dispose();
                int x0 = i == 0 ? 0 : pair - w;
                ok(Arrays.equals(both.getRGB(x0, 0, w, total, null, 0, w),
                        single.getRGB(0, 0, w, total, null, 0, w)), "independent SIM pixels " + i);
            }
        }
    }

    static void signalColumn() {
        TrioSettings s = base();
        s.stackedSignal = s.typeOnSignal = s.typeHideOnWifi = true;
        s.signalMode = Prefs.SIGNAL_OUT_RING;
        s.mobileTypeMode = Prefs.MOBILE_TYPE_OUT_RING;
        TrioAppearance a = TrioAppearance.of(TrioSettings.fromBundle(s.toBundle(), base()));
        int h = 100;
        int total = TrioRenderer.signalColumnHeight(h, "5GA", a);
        ok(total > h && total < 1.25f * h, "combined column reserves only the extra cap height");
        ok(TrioRenderer.signalColumnHeight(h, a.visibleType("5GA", true), a) == h,
                "hiding type on Wi-Fi releases the label row");
        for (int dp : new int[] {6, 15, 20}) {
            s.outSignalSize = dp;
            for (int size : new int[] {8, 14, 26}) {
                s.outTypeSize = size;
                for (String type : new String[] {"4G", "5G", "5GA"}) {
                    for (int dots : new int[] {-1, 2}) {
                        shortBarLabel(TrioAppearance.of(s), dp * 3, type, dots);
                    }
                }
            }
        }
    }

    static void shortBarLabel(TrioAppearance a, int h, String type, int dots) {
        int total = TrioRenderer.signalColumnHeight(h, type, a);
        int inset = TrioRenderer.signalLabelInset(total), w = TrioRenderer.outSignalWidth(h);
        String context = type + " h=" + h + " dots=" + dots + " size=" + a.outTypeSize;
        ok(total - inset == h, "morph matches signal height " + context);
        BufferedImage full = new BufferedImage(w, total, BufferedImage.TYPE_INT_ARGB);
        BufferedImage bars = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D f = full.createGraphics(), b = bars.createGraphics();
        TrioRenderer.drawSignalColumn(new Canvas(f), w, total, 4, dots, -1, type, a);
        TrioRenderer.drawOutSignal(new Canvas(b), w, h, 4, dots, -1, a);
        f.dispose();
        b.dispose();
        int left = w, right = -1, bottom = -1, changed = 0;
        for (int y = 0; y < total; y++) for (int x = 0; x < w; x++) {
            int bar = y < inset ? 0 : bars.getRGB(x, y - inset);
            if (bar == full.getRGB(x, y)) continue;
            if ((bar >>> 24) != 0) changed++;
            left = Math.min(left, x);
            right = Math.max(right, x);
            bottom = Math.max(bottom, y);
        }
        ok(right >= 0 && left < w * .2f && right < w * .54f && changed == 0,
                "label stays over the first two bars " + context + " x=" + left + ".." + right);
        int secondTop = 0;
        while (secondTop < h && bars.getRGB(Math.round(w * .37f), secondTop) == 0) secondTop++;
        int gap = inset + secondTop - bottom - 1;
        ok(gap >= 0 && gap <= Math.ceil(h * .12f), "short-bar clearance " + context + " gap=" + gap);
    }

    static void inlineCharge() throws Exception {
        TrioSettings s = TrioZones.withPiece(base(), 1, TrioZones.Part.VALUE);
        s.inlineBolt = true;
        s.valueSize = Prefs.MAX_RING_VALUE_SIZE;
        s.valueWeight = 900;
        s.ringStroke = Prefs.MAX_RING_STROKE;
        TrioAppearance a = TrioAppearance.of(s);
        ok(!a.ring(79, false, -1, "", 2).bolt, "idle value has no lightning");
        for (int level : new int[] { 9, 79, 100 }) {
            TrioAppearance.Ring r = a.ring(level, true, -1, "", 2);
            ok(r.inlineBolt && r.bolt, "inline charge owns lightning");
            BufferedImage full = draw(s, r, level, false);
            BufferedImage battery = draw(s, r, level, true);
            int left = 0, right = 0, overlap = 0;
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                int bg = battery.getRGB(x, y);
                if (bg == full.getRGB(x, y)) continue;
                if ((bg >>> 24) != 0) overlap++;
                if (x < SIZE / 2) left++; else right++;
            }
            ok(left > 0 && right > 0 && overlap == 0, "inline charge clears ring at " + level);
        }
        s = TrioZones.withPiece(s, 0, TrioZones.Part.BOLT);
        TrioAppearance.Ring explicit = TrioAppearance.of(s).ring(79, true, -1, "", 2);
        ok(explicit.bolt && !explicit.inlineBolt, "explicit lightning wins without duplication");
    }

    static void chargingStyles() {
        TrioRenderer.ChargeMotion motion = new TrioRenderer.ChargeMotion();
        ok(!motion.update(false, false, 0), "first frame at rest");
        ok(motion.update(true, false, 10) && motion.update(true, false, 110)
                && motion.amount == .5f, "plug opens the outline once");
        ok(motion.update(false, false, 120) && motion.amount == .5f
                && !motion.update(false, false, 270) && motion.amount == 0, "reverse and settle");
        motion.reset();
        ok(!motion.update(true, false, 300) && motion.amount == 1, "attached while already charging");
        motion.update(true, true, 310);
        ok(motion.update(true, true, 410) && motion.quick == .5f && motion.amount == 1,
                "fast charge changes tint without replaying plug");
        ok(!motion.update(true, true, 510) && motion.quick == 1, "no idle redraws");

        for (int style : new int[]{Prefs.STYLE_RING, Prefs.STYLE_CAPSULE}) {
            TrioSettings s = base();
            s.trioStyle = style;
            s.ringZones = Prefs.decodeLayout("7|4,3|8|6");
            s.showSim1 = s.showSim2 = s.roleColors = true;
            s.boltMode = Prefs.BOLT_CONTOUR;
            s.boltAnimation = false;
            s.boltGap = 6;
            s.quickOnDark = 0xff3366aa;
            s.quickOnLight = 0xffcc1199;
            TrioSettings roundTrip = TrioSettings.fromBundle(s.toBundle());
            ok(roundTrip.boltMode == s.boltMode && roundTrip.boltGap == 6
                    && !roundTrip.boltAnimation && roundTrip.quickOnDark == s.quickOnDark
                    && roundTrip.quickOnLight == s.quickOnLight && s.equals(s.copy()), "settings round trip");
            for (int mode = 0; mode <= Prefs.BOLT_OUTSIDE; mode++) {
                s.boltMode = mode;
                ok(owned(s, true, -1).bolt == (mode != Prefs.BOLT_NATIVE), "native bolt ownership " + mode);
                ok(owned(s, true, -1).value == (mode != Prefs.BOLT_FOLLOW), "priority fallback " + mode);
                ok(!owned(s, false, -1).bolt, "unplug releases bolt " + mode);
            }
            s.valueWeight = 900;
            s.valueSize = Prefs.MAX_RING_VALUE_SIZE;
            s.capsuleLength = Prefs.MIN_CAPSULE_LENGTH;
            for (int mode : new int[]{Prefs.BOLT_CONTOUR, Prefs.BOLT_INLINE, Prefs.BOLT_COLOR, Prefs.BOLT_OUTSIDE}) {
                s.boltMode = mode;
                for (int level : new int[]{9, 79, 100}) for (int scale : new int[]{60, 100, 160}) {
                    s.boltScale = scale;
                    s.capsuleCentered = scale != 100;
                    TrioState state = new TrioState();
                    state.charging = state.quickCharging = true;
                    state.level = level;
                    state.wifiPresent = false;
                    TrioRenderer.MorphParts parts = new TrioRenderer.MorphParts();
                    BufferedImage im = new BufferedImage(480, 240, BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g = im.createGraphics();
                    Canvas c = new Canvas(g);
                    TrioRenderer.drawState(c, 480, 240, state, s, parts);
                    ok(parts.size > 0 && (parts.boltGap > 0) == (mode == Prefs.BOLT_CONTOUR),
                            "capture digit and side gap");
                    if (mode == Prefs.BOLT_COLOR) {
                        ok(parts.boltHeight == 0 && parts.outlineColor == s.quickOnLight, "color only");
                    } else {
                        ok(parts.boltHeight > 0 && parts.boltColor == s.quickOnLight
                                && parts.boltX > parts.valueX, "one moving bolt to the right");
                        TrioRenderer.drawState(c, 480, 240, state, s);
                        int x = Math.round(parts.transform[1] + parts.boltX * parts.transform[0]);
                        int y = Math.round(parts.transform[2] + parts.boltY * parts.transform[0]);
                        ok(im.getRGB(x, y) == s.quickOnLight, "bolt center painted " + style + "/" + mode);
                        int right = Math.round(x + parts.boltHeight * parts.transform[0] * .29f);
                        ok(right <= im.getWidth(), "bolt stays in host");
                        if (mode == Prefs.BOLT_OUTSIDE) {
                            TrioAppearance a = TrioAppearance.of(s);
                            float edge = a.capsule ? TrioGeometry.capRight() + .5f * a.ringStroke * TrioGeometry.CAP_STROKE_RATIO
                                    : TrioGeometry.B_CX + TrioGeometry.B_R + .5f * a.ringStroke;
                            ok(parts.boltX - parts.boltHeight * .29f > edge, "external bolt clears outline");
                            int hostW = a.outsideHostWidth(54, 84), hostH = a.capsule ? TrioGeometry.capHostHeightPx(54) : 54;
                            float[] t = new float[3];
                            TrioRenderer.designTransform(hostW, hostH, a, t, true, true);
                            ok(t[1] + (parts.boltX + parts.boltHeight * .29f) * t[0] <= hostW + .01f,
                                    "outside bolt fits measured height and width");
                        }
                    }
                    g.dispose();
                }
            }
            s.boltMode = Prefs.BOLT_INLINE;
            s.ringZones = Prefs.decodeLayout("7|4,1|8|6");
            ok(owned(s, true, 3).wifi && owned(s, true, 3).bolt, "no digits keeps Wi-Fi and outline bolt");
        }
    }

    /** Height of the actual percentage, with the identical battery subtracted. */
    static int valueHeight(int z, int level, int middle, int ends, int stroke) throws Exception {
        return valueHeight(z, level, middle, ends, stroke, Prefs.DEF_VALUE_WEIGHT);
    }

    static int valueHeight(int z, int level, int middle, int ends, int stroke, int weight) throws Exception {
        TrioSettings s = TrioZones.withPiece(base(), z, TrioZones.Part.VALUE);
        s.valueWeight = weight;
        s.ringStroke = stroke;
        s.valueSize = middle;
        s.valueEndSize = ends;
        TrioAppearance.Ring r = TrioAppearance.of(s).ring(level, false, 3, "5G", 2);
        BufferedImage full = draw(s, r, level, false);
        BufferedImage battery = draw(s, r, level, true);
        int first = SIZE, last = -1, overlap = 0;
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
            int bg = battery.getRGB(x, y);
            if (bg == full.getRGB(x, y)) continue;
            first = Math.min(first, y);
            last = Math.max(last, y);
            if ((bg >>> 24) != 0) overlap++;
        }
        String label = " zone=" + z + " level=" + level + " middle=" + middle
                + " ends=" + ends + " stroke=" + stroke;
        ok(first > 0 && last >= first && last < SIZE - 1, "percentage visible and unclipped" + label);
        ok(overlap == 0, "percentage clears the ring" + label);
        if (z == 0) ok(last < 4 * TrioGeometry.ZONE_CUT_TOP, "top stays in its band" + label);
        if (z == 2) ok(first >= 4 * TrioGeometry.ZONE_CUT_BOTTOM, "bottom stays in its band" + label);
        return last - first + 1;
    }

    static void valueSizes() throws Exception {
        int max = Prefs.MAX_RING_VALUE_SIZE, endMax = Prefs.MAX_RING_VALUE_END_SIZE;
        TrioSettings s = base();
        s.valueSize = max;
        s.valueEndSize = endMax;
        TrioSettings delivered = TrioSettings.fromBundle(s.toBundle(), base());
        ok(delivered.valueSize == max && delivered.valueEndSize == endMax,
                "both size settings survive delivery to SystemUI");
        for (int z : new int[]{0, 2}) {
            int previous = valueHeight(z, 64, 16, 36, 14);
            for (int size = 37; size <= endMax; size++) {
                int current = valueHeight(z, 64, 16, size, 14);
                ok(current > previous, "#64: each opening step grows at " + size + " in " + z);
                previous = current;
            }
            ok(previous == valueHeight(z, 64, max, endMax, 14), "centre slider leaves openings alone");
        }
        for (int level : new int[]{8, 64}) {
            int large = valueHeight(1, level, max, 16, 14);
            ok(large > valueHeight(1, level, 56, 16, 14), "#54/#66: larger centre for " + level);
            ok(large == valueHeight(1, level, max, endMax, 14), "openings leave centre alone");
        }
        for (int stroke : new int[]{3, 13, 16}) {
            int oldHeight = valueHeight(1, 65, 56, 36, stroke, 900);
            int newHeight = valueHeight(1, 65, max, 36, stroke, 900);
            ok(newHeight > oldHeight, "bold two-digit centre grows past the old ceiling");
        }
        for (int stroke : new int[]{3, 14, 16}) for (int z = 0; z < 3; z++) {
            int previous = 0;
            for (int size : new int[]{16, 36, 38, 40, 41, 42, 56, 64, 80}) {
                if (z != 1 && size > endMax) break;
                int current = valueHeight(z, 100, size, Math.min(size, endMax), stroke);
                ok(current >= previous, "100 fits without reverse steps in zone " + z);
                previous = current;
            }
        }
    }

    static void largerReadings() throws Exception {
        for (TrioZones.Part part : new TrioZones.Part[]{TrioZones.Part.TYPE, TrioZones.Part.CLOCK}) {
            TrioSettings s = TrioZones.withPiece(base(), 1, part);
            s.typeWeight = s.clockWeight = 900;
            int previous = 0;
            for (int size : new int[]{44, 64}) {
                s.typeSize = s.clockSize = size;
                TrioSettings delivered = TrioSettings.fromBundle(s.toBundle(), base());
                ok(delivered.clockSize == size && delivered.typeSize == size, "#66 ring size delivery");
                TrioAppearance.Ring r = TrioAppearance.of(s).ring(65, false, -1, "5GA", 2);
                BufferedImage full = draw(s, r, 65, false);
                BufferedImage bg = draw(s, r, 65, true);
                int first = SIZE, last = -1, overlap = 0;
                for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                    if (bg.getRGB(x, y) == full.getRGB(x, y)) continue;
                    first = Math.min(first, y);
                    last = Math.max(last, y);
                    if ((bg.getRGB(x, y) >>> 24) != 0) overlap++;
                }
                ok(last - first + 1 > previous && overlap == 0, "#66 ring growth and clearance " + part);
                previous = last - first + 1;
            }
        }

        int saved = TrioGeometry.capsuleLength();
        try {
            TrioSettings s = base();
            s.trioStyle = Prefs.STYLE_CAPSULE;
            s.clockSize = s.valueSize = s.typeSize = 80;
            s.clockWeight = s.valueWeight = s.typeWeight = 900;
            TrioSettings received = TrioSettings.fromBundle(s.toBundle(), base());
            ok(received.clockSize == 80 && received.valueSize == 80 && received.typeSize == 80,
                    "#66 capsule size delivery");
            for (int length : new int[]{-30, -14, 60}) {
                TrioGeometry.setCapsuleLength(length);
                for (String layout : new String[]{"|3||6", "|6||3", "|5||6", "|3||5"}) {
                    s.ringZones = Prefs.decodeLayout(layout);
                    int left = s.ringZones[3][0];
                    String leftLabel = left == 6 ? TrioState.sClockText : left == 3 ? "100" : "5GA";
                    s.typeSuffixScale = 100;
                    for (int inward : new int[]{0, 8}) {
                        s.capsuleLeftDx = inward;
                        s.capsuleRightDx = -inward;
                        assertCapsuleGap(s, leftLabel, length + "/" + layout + "/" + inward);
                    }
                }
            }
        } finally {
            TrioGeometry.setCapsuleLength(saved);
        }
    }

    // Paint the two runs in separate colours, keeping both present during fitting.
    static void assertCapsuleGap(TrioSettings s, String leftLabel, String frame) throws Exception {
        Method draw = TrioRenderer.class.getDeclaredMethod("drawCapsuleLayout", Canvas.class,
                int.class, boolean.class, boolean.class, int.class, int.class, String.class,
                int[].class, int.class, int.class, int.class, TrioAppearance.class, boolean.class,
                TrioRenderer.MorphParts.class, float.class, int.class);
        draw.setAccessible(true);
        BufferedImage image = new BufferedImage(900, 340, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        Canvas canvas = new Canvas(g) {
            @Override public void drawText(String text, float x, float y, android.graphics.Paint paint) {
                paint.setColor(leftLabel.equals(text) ? 0xffff0000 : 0xff0000ff);
                super.drawText(text, x, y, paint);
            }
        };
        canvas.scale(4, 4);
        canvas.translate(10, 10);
        draw.invoke(null, canvas, 100, false, false, -1, 4, "5GA", new int[]{4,4},
                2, 0xff00ff00, 0xff00ff00, TrioAppearance.of(s), false, null, 0f, 0);
        g.dispose();
        int end = -1, start = image.getWidth();
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int pixel = image.getRGB(x, y);
            if ((pixel & 0xff0000) != 0) end = Math.max(end, x);
            if ((pixel & 0xff) != 0) start = Math.min(start, x);
        }
        ok(end >= 0 && start < image.getWidth() && start - end >= 12,
                "#66 visible separated readings " + frame + " edges " + end + "/" + start);
    }

    /** #58/#62: compare the gauge to its empty track, including the arc tangencies. */
    static void capsuleOutline() throws Exception {
        Method draw = TrioRenderer.class.getDeclaredMethod("drawCapsuleLayout", Canvas.class,
                int.class, boolean.class, boolean.class, int.class, int.class, String.class,
                int[].class, int.class, int.class, int.class, TrioAppearance.class, boolean.class,
                TrioRenderer.MorphParts.class, float.class, int.class);
        draw.setAccessible(true);
        TrioSettings s = base();
        s.trioStyle = Prefs.STYLE_CAPSULE;
        s.showSim1 = s.showSim2 = true;
        s.trackAlpha = 64;
        int saved = TrioGeometry.capsuleLength();
        try {
            for (int length : new int[]{Prefs.MIN_CAPSULE_LENGTH, -14, 0, Prefs.MAX_CAPSULE_LENGTH}) {
                TrioGeometry.setCapsuleLength(length);
                for (int stroke : new int[]{13, Prefs.MAX_RING_STROKE}) {
                    s.ringStroke = stroke;
                    for (String layout : new String[]{"7||8|", "5||8|", "|3||"}) {
                        s.ringZones = Prefs.decodeLayout(layout);
                        int previous = -1;
                        BufferedImage empty = null;
                        for (int level : new int[]{0, 25, 50, 80, 99, 100}) {
                            BufferedImage image = new BufferedImage(900, 340, BufferedImage.TYPE_INT_ARGB);
                            Graphics2D g = image.createGraphics();
                            Canvas c = new Canvas(g);
                            c.scale(4f, 4f);
                            c.translate(10, 10);
                            draw.invoke(null, c, level, false, false, -1, 4, "5G",
                                    new int[]{4,4}, 2, 0x80ff0000, 0xff0000ff, TrioAppearance.of(s), false, null, 0f, 0);
                            g.dispose();
                            if (level == 0) empty = image;
                            // The blue text and dots never contribute red. A double stroke
                            // raises alpha above the single charge + track composite (160).
                            int red = 0, maxAlpha = 0;
                            for (int y = 0; y < image.getHeight(); y++) {
                                for (int x = 0; x < image.getWidth(); x++) {
                                    int pixel = image.getRGB(x, y);
                                    if ((pixel & 0xff0000) != 0) {
                                        maxAlpha = Math.max(maxAlpha, pixel >>> 24);
                                        red++;
                                    }
                                }
                            }
                            String frame = length + "/" + stroke + "/" + layout + "/" + level;
                            // On a closed bottom, the round tips can already meet at 99%.
                            ok(red > previous || (level == 100 && layout.equals("|3||") && red == previous),
                                    "charge increases through 100% " + frame
                                    + " red=" + red + " previous=" + previous + " max=" + maxAlpha);
                            ok(maxAlpha <= (level == 100 ? 128 : 160),
                                    "no overpaint at joins " + frame + " alpha=" + maxAlpha);
                            previous = red;
                            if (level == 100) {
                                int right = Math.round((TrioGeometry.capRight() + 10) * 4);
                                ok((image.getRGB(right, 162) & 0xff0000) != 0, "full right arc " + frame);
                                // Check the entire return arc down to the last pixel by the
                                // bottom dots. A centre sample alone misses the grey tail.
                                if (layout.contains("8")) {
                                    int start = Math.round((TrioGeometry.capFlatRight() + 10) * 4);
                                    int sampled = 0, unfilled = 0;
                                    for (int y = 162; y < image.getHeight(); y++) {
                                        for (int x = start; x < image.getWidth(); x++) {
                                            if ((empty.getRGB(x, y) >>> 24) != s.trackAlpha) continue;
                                            sampled++;
                                            if ((image.getRGB(x, y) & 0xff0000) == 0) unfilled++;
                                        }
                                    }
                                    ok(sampled > 0 && unfilled == 0, "no grey tail " + frame);
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            TrioGeometry.setCapsuleLength(saved);
        }
    }

    static void pixels() throws Exception {
        for (TrioZones.Zone zone : TrioZones.Zone.values()) for (TrioZones.Part part : TrioZones.Part.values())
            for (int stroke : new int[] {4, 8, 16}) for (int size : new int[] {18, 90}) {
                TrioSettings s = TrioZones.withPiece(base(), zone.ordinal(), part);
                s.ringStroke = s.arcStroke = stroke;
                s.valueSize = s.valueEndSize = s.typeSize = s.clockSize = size;
                s.valueWeight = s.typeWeight = s.clockWeight = size == 18 ? 100 : 900;
                // A pair the band refuses (a signal row in the middle) never
                // lands; there is no occupant and nothing to render for it.
                if (zone(s, zone.ordinal()).length == 0) {
                    TrioAppearance empty = TrioAppearance.of(s);
                    ok(TrioZones.occupant(zone, empty,
                            empty.ring(100, true, 3, "5GA", 2)) == null,
                            "a refused component has no occupant: " + part + "/" + zone);
                    continue;
                }
                TrioAppearance a = TrioAppearance.of(s);
                TrioAppearance.Ring r = a.ring(100, true, 3, "5GA", 2);
                if (zone == TrioZones.Zone.LEFT) {
                    ok(TrioZones.occupant(zone, a, r) == null, "capsule-only cell has no ring occupant");
                } else {
                    ok(TrioZones.occupant(zone, a, r) == part, "runtime occupant matches requested component");
                }
                BufferedImage full = draw(s, r, 100, false);
                BufferedImage ring = draw(s, r, 100, true);
                int ink = 0, outside = 0, overlap = 0;
                float top = zone == TrioZones.Zone.TOP ? 0
                        : zone == TrioZones.Zone.CENTRE ? TrioGeometry.ZONE_CUT_TOP
                        : TrioGeometry.ZONE_CUT_BOTTOM;
                float bottom = zone == TrioZones.Zone.TOP ? TrioGeometry.ZONE_CUT_TOP
                        : zone == TrioZones.Zone.CENTRE ? TrioGeometry.ZONE_CUT_BOTTOM : 120;
                for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                    if (full.getRGB(x, y) == ring.getRGB(x, y)) continue;
                    ink++;
                    if (y < top * 4 || y >= bottom * 4) outside++;
                    if ((ring.getRGB(x, y) >>> 24) != 0) overlap++;
                }
                String label = part + "/" + zone + "/stroke=" + stroke + "/size=" + size;
                if (zone == TrioZones.Zone.LEFT) {
                    ok(ink == 0, "capsule-only cell never paints in the ring: " + label);
                    continue;
                }
                ok(ink > 0, "component paints ink: " + label);
                ok(outside == 0, "ink stays in its tappable third: " + label + " outside=" + outside);
                ok(overlap == 0, "component clears battery arc: " + label + " overlap=" + overlap);
            }
    }
}
