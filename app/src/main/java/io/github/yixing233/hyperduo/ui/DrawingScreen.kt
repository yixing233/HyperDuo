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

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.key
import androidx.compose.ui.unit.Dp

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalWindowInfo
import top.yukonga.miuix.kmp.preference.SwitchPreference
import com.composables.icons.lucide.Moon
import com.composables.icons.lucide.Sun
import com.composables.icons.lucide.Monitor
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.viewinterop.AndroidView
import io.github.yixing233.hyperduo.Prefs
import io.github.yixing233.hyperduo.R
import io.github.yixing233.hyperduo.TrioAppearance
import io.github.yixing233.hyperduo.TrioPreviewView
import io.github.yixing233.hyperduo.TrioSettings
import io.github.yixing233.hyperduo.TrioZones
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Check
import com.composables.icons.lucide.ChevronDown
import com.composables.icons.lucide.ChevronLeft
import com.composables.icons.lucide.ChevronRight
import com.composables.icons.lucide.ChevronUp
import com.composables.icons.lucide.CircleDot
import com.composables.icons.lucide.Info
import com.composables.icons.lucide.Lock
import com.composables.icons.lucide.X
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRowWithContour
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

/** Row rhythm inside the editor card, matching the rest of the settings screen. */
private val DrawingItemMargin = PaddingValues(horizontal = 18.dp, vertical = 16.dp)

/**
 * The battery and signal states the preview can be put into.
 *
 * <p>This exists because three of the six pieces are only reachable in a state the
 * phone is not usually in: the charging bolt needs a charger, the low and critical
 * colours need a low battery, and the dual rows need two answered SIMs. Without a
 * way to ask for those, those pieces would have no tappable presence at all on
 * this page.
 *
 * <p>Each carries the whole state rather than a flag, because they are mutually
 * exclusive: a frame cannot be both charging and critical, and modelling them as
 * independent toggles would allow combinations the renderer has no look for.
 */
private enum class PreviewScene(
    val labelRes: Int,
    val level: Int,
    val charging: Boolean = false,
    val quickCharging: Boolean = false,
    val powerSave: Boolean = false,
    val low: Boolean = false,
    val wifiLevel: Int = WIFI_ON_LEVEL,
    val slotLevels: IntArray? = null,
) {
    Normal(R.string.drawing_scene_normal, 64),
    Charging(R.string.drawing_scene_charging, 88, charging = true),
    QuickCharging(R.string.drawing_scene_quick, 88, charging = true, quickCharging = true),
    Low(R.string.drawing_scene_low, 24, powerSave = true, low = true),
    Critical(R.string.drawing_scene_critical, 12, low = true),
    NoWifi(R.string.drawing_scene_no_wifi, 79, wifiLevel = NO_WIFI_LEVEL),
}

/** The Wi-Fi level the preview shows: mid-strength, so arcs are drawn. */
private const val WIFI_ON_LEVEL = 3

/** What the renderer reads as "no Wi-Fi ink": the percentage drops to the centre. */
private const val NO_WIFI_LEVEL = -1

/** Mobile level the preview shows: full, so the meter is legible. */
private const val MOBILE_LEVEL = 4

/**
 * Per-SIM levels, so the dual reading draws two rows of different heights.
 *
 * <p>SIM 1 one step down from SIM 2, matching the settings screen's own preview
 * strip. Equal levels would make the dual switch invisible in the rectangular
 * arrangement, where the reading only changes which levels the two columns carry.
 */
private val PREVIEW_SLOTS = intArrayOf(2, 4)

/** The same synthetic SIM readings feed the renderer and the placement solver. */
private val PreviewScene.previewSlots: IntArray
    get() = slotLevels ?: PREVIEW_SLOTS

/**
 * The network-type label the preview stands in for the real one.
 *
 * <p>Deliberately the "5GA" form rather than "5G": the trailing A is what the
 * suffix-scale row changes, so it is the only form in which that setting can be
 * seen at all.
 */
private const val PREVIEW_TYPE = "5GA"

/** Last placement, so a runtime override can be explained beside the preview. */
private data class ZoneSelection(val zone: TrioZones.Zone, val part: TrioZones.Part)

/** Keep sheet and placement state alive when individual sections scroll off screen. */
@Composable
internal fun DrawingEditor(
    wide: Boolean,
    listState: LazyListState,
    contentPadding: PaddingValues,
    active: Boolean,
    settings: TrioSettings,
    update: ((SettingsRepository) -> Unit) -> Unit,
    onEditColor: (RoleColor) -> Unit,
    onResetColors: () -> Unit,
    snapshotForStyle: (Int) -> TrioSettings,
) {
    var editing by rememberSaveable { mutableStateOf<TrioSettingsPart?>(null) }
    var sheetVisible by remember(editing) { mutableStateOf(editing != null) }
    var pendingColor by remember { mutableStateOf<RoleColor?>(null) }
    var pendingReset by remember { mutableStateOf(false) }
    // The zone whose picker is open, if any. One at a time: the picker is a dialog,
    // and two stacked pickers would be a state with no sensible dismissal order.
    var picking by remember { mutableStateOf<TrioZones.Zone?>(null) }
    // The third under the finger, so the guide can outline what a press would open.
    var pressed by remember { mutableStateOf<TrioZones.Zone?>(null) }
    var scene by rememberSaveable { mutableStateOf(PreviewScene.Normal) }
    var previewTheme by rememberSaveable { mutableIntStateOf(0) }
    var lastSelection by remember { mutableStateOf<ZoneSelection?>(null) }

    val appearance = remember(settings) { TrioAppearance.of(settings) }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val dark = when (previewTheme) { 1 -> false; 2 -> true; else -> systemDark }

    // This page previews synthetic readings, independently of the switch being
    // edited. Counting the switch would make enabling the second row unreachable.
    val sims = scene.previewSlots.count { it >= 0 }
    val ringSettings = TrioZones.editableRingSettings(settings, scene.level, scene.charging,
        scene.wifiLevel, PREVIEW_TYPE, sims)
    // Which cell the page-level tabs show. Kept in the page rather than in a dialog so the
    // glyph above stays visible while the order is edited - which is the point of editing it.
    var selectedZone by rememberSaveable(settings.trioStyle) { mutableStateOf(TrioZones.Zone.CENTRE) }
    val openZone = selectedZone.takeIf { it in zonesFor(appearance) } ?: TrioZones.Zone.CENTRE
    val chooseZone: (TrioZones.Zone) -> Unit = { zone ->
        if (wide) editing = null
        selectedZone = zone
        pressed = zone
        picking = zone
    }
    /**
     * Edit one zone's priority list.
     *
     * <p>[delta] is {@code -1}/{@code +1} to move an entry up or down, and {@code 0} to drop
     * that single entry. Dropping is deliberately not "clear the zone": when the head is
     * removed the candidate behind it takes over, which is the whole point of a fallback
     * chain.
     */
    val reorderZone: (TrioZones.Zone, Int, Int) -> Unit = { zone, index, delta ->
        // A stale row (the list shrank since it was drawn) resolves to a no-op rather than
        // writing a list built from an index that no longer exists.
        val next = if (delta == 0) {
            TrioZones.withoutAt(settings, zone.ordinal, index)
        } else {
            TrioZones.moveWithin(settings, zone.ordinal, index, delta)
        }
        if (next !== settings) {
            update { r -> applyZoneAssignment(next, r, settings) }
        }
    }

    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val previewHeight = if (wide) (windowHeight * .30f).coerceIn(144.dp, 280.dp)
        else (windowHeight / 6).coerceIn(86.dp, 164.dp)
    val detail = editing.takeIf { wide }
    val sample = detail?.takeIf {
        it == TrioSettingsPart.Readouts || (it == TrioSettingsPart.Type && appearance.typeOutOfRing) ||
            (it == TrioSettingsPart.Mobile && appearance.stackedOut())
    }
    val surface = MiuixTheme.colorScheme.surface
    val pinScenes = !wide && windowHeight >= 600.dp
    val scenes: @Composable () -> Unit = {
        SceneSelector(scene, { scene = it }, Modifier.fillMaxWidth(), wrap = wide)
        if (sample == null) Text(
            stringResource(R.string.preview_edit_hint),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(start = 6.dp, top = 6.dp),
        )
    }

    val overview: LazyListScope.() -> Unit = {
        item("master") {
            Card {
                SwitchPreference(
                    checked = settings.enabled,
                    title = stringResource(R.string.master_title),
                    summary = stringResource(when {
                        !active -> R.string.about_inactive_hint
                        !settings.enabled -> R.string.drawing_master_off
                        else -> R.string.about_activated
                    }),
                    insideMargin = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                    onCheckedChange = { value -> update { it.setEnabled(value) } },
                )
            }
        }
        item("style") {
            DrawingStyleSelector(settings, scene, dark, snapshotForStyle) { style ->
                editing = null
                lastSelection = null
                update { it.setTrioStyle(style) }
            }
        }
        val preview: @Composable () -> Unit = {
            val pin = if (wide) Modifier else Modifier.pinBelowTitle(listState, "preview")
            Column(Modifier.fillMaxWidth().then(pin).background(surface)) {
                PreviewPanel(previewTheme, { previewTheme = it }, dark) {
                    if (sample != null) {
                        DrawingSettingsPreview(sample, settings, scene, dark, previewHeight)
                    } else DrawingGlyph(
                        settings = settings,
                        scene = scene,
                        dark = dark,
                        pressed = pressed,
                        onPressChange = { pressed = it },
                        // A press on the glyph opens that zone's picker: the request is not
                        // "flip something" but "put something else here", so pointing at the
                        // zone is choosing which slot to fill, and the list follows.
                        onPickZone = chooseZone,
                        onEditZone = { zone ->
                            val part = TrioZones.occupant(
                                zone, appearance, scene.level, scene.charging,
                                scene.wifiLevel, PREVIEW_TYPE, sims,
                            )
                            if (part == null) {
                                picking = zone
                            } else {
                                editing = TrioSettingsPart.of(part)
                            }
                        },
                        onEditBattery = { editing = TrioSettingsPart.Battery },
                        modifier = Modifier.fillMaxWidth().height(previewHeight),
                    )
                }
                if (pinScenes) scenes()
            }
        }
        if (wide) item("preview") { preview() } else stickyHeader(key = "preview") { preview() }
        if (!pinScenes) item("scenes") { Column { scenes() } }
    }
    BackHandler(enabled = detail != null && picking == null) { editing = null }
    val rightState = if (detail == null) listState else key(detail) { rememberLazyListState() }
    SectionList(
        listState = rightState,
        contentPadding = contentPadding,
        leading = overview.takeIf { wide },
    ) {
        if (!wide) overview()
        if (detail != null) {
            inlineEditor(rightState, detail, settings, update, onEditColor, onResetColors, ringSettings) { editing = null }
            return@SectionList
        }
        item("order") {
            DrawingSection(R.string.drawing_order_title, PaddingValues(horizontal = 12.dp, vertical = 12.dp)) {
                val zones = zonesFor(appearance)
                ZoneSelector(
                    zones.map { zone -> stringResource(zoneLabelRes(zone, appearance)) },
                    zones.indexOf(openZone).coerceAtLeast(0),
                ) { index ->
                    selectedZone = zones[index]
                    pressed = null
                }

                val chain = appearance.ringZones[openZone.ordinal]
                if (appearance.signalOutOfRing) {
                    SignalOutOfRingNotice()
                }
                val actual = TrioZones.occupant(
                    openZone, appearance, scene.level, scene.charging,
                    scene.wifiLevel, PREVIEW_TYPE, sims,
                )
                Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                    if (chain.isEmpty()) {
                        Text(
                            text = stringResource(R.string.drawing_priority_empty_summary),
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        )
                    }
                    chain.forEachIndexed { index, id ->
                        val part = TrioZones.decodePart(id) ?: return@forEachIndexed
                        PriorityPreferenceRow(
                            index = index,
                            part = part,
                            lastIndex = chain.size - 1,
                            isDrawing = part == actual,
                            onMove = { i, delta -> reorderZone(openZone, i, delta) },
                            onRemove = { reorderZone(openZone, index, REMOVE) },
                            onEdit = { TrioSettingsPart.of(part)?.let { editing = it } },
                        )
                    }
                }

                lastSelection?.takeIf { it.zone == openZone }?.let { selection ->
                    PlacementFeedback(selection, appearance, scene, sims)
                }

                Button(
                    onClick = { picking = openZone },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Text(stringResource(R.string.drawing_priority_add))
                }
            }
        }
        if (appearance.capsule) {
            item("capsuleShape") {
                Box(Modifier.padding(top = 12.dp)) {
                    Card {
                        ArrowPreference(
                            title = stringResource(R.string.capsule_container_title),
                            summary = stringResource(R.string.capsule_container_summary),
                            insideMargin = DrawingItemMargin,
                            onClick = { editing = TrioSettingsPart.Battery },
                        )
                    }
                }
            }
        }
        item("outside") {
            DrawingSection(R.string.drawing_outside_title) {
                DrawingOutsideParts(settings, scene, dark,
                    onEdit = { editing = it },
                    onReorder = { order -> update { it.setOutOrder(order) } },
                )
            }
        }
    }

    val pickZone = picking
    if (pickZone != null) {
        ZonePickerDialog(
            zone = pickZone,
            settings = settings,
            appearance = appearance,
            scene = scene,
            sims = sims,
            onChoose = { part ->
                // Choosing a piece puts it at the FRONT of this zone's priority list; the
                // pieces already there stay behind it as fallbacks. Choosing "empty" removes
                // that one entry, so the next candidate is revealed rather than the zone
                // being wiped.
                val next = TrioZones.withPiece(settings, pickZone.ordinal, part)
                update { r -> applyZoneAssignment(next, r, settings) }
                lastSelection = part?.let { ZoneSelection(pickZone, it) }
                picking = null
            },
            onEdit = { part ->
                picking = null
                editing = TrioSettingsPart.of(part)
            },
            onDismiss = { picking = null },
        )
    }

    val current = editing
    if (!wide && current != null) {
        PartSettingsSheet(
            show = sheetVisible,
            part = current,
            settings = settings,
            ringSettings = ringSettings,
            update = update,
            // The colour picker is the page's own, opened over this dialog: the
            // dialog closes and the picker takes its place, which is the stacking
            // the colour page already uses. Two dialogs at once would be a state
            // the rest of the screen has no way to present.
            onEditColor = { role ->
                pendingColor = role
                sheetVisible = false
            },
            onResetColors = {
                pendingReset = true
                sheetVisible = false
            },
            preview = {
                Column {
                    DrawingSettingsPreview(current, settings, scene, dark)
                    SceneSelector(scene, { scene = it }, Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 16.dp))
                }
            },
            onDismiss = { sheetVisible = false },
            onDismissFinished = {
                editing = null
                pendingColor?.let { role ->
                    pendingColor = null
                    onEditColor(role)
                }
                if (pendingReset) {
                    pendingReset = false
                    onResetColors()
                }
            },
        )
    }
}

/** Keep lazy headers below the collapsing toolbar without relaying out their contents. */
private fun Modifier.pinBelowTitle(state: LazyListState, key: String) = graphicsLayer {
    val header = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
    translationY = (-(header?.offset ?: 0) - PageTopGap.toPx()).coerceAtLeast(0f)
}

@Composable
private fun PreviewPanel(theme: Int, onTheme: (Int) -> Unit, dark: Boolean, content: @Composable () -> Unit) {
    val label = when (theme) {
        1 -> R.string.drawing_theme_light
        2 -> R.string.drawing_theme_dark
        else -> R.string.drawing_theme_system
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Column { content() }
        IconButton(
            onClick = { onTheme((theme + 1) % 3) },
            modifier = Modifier.align(Alignment.TopEnd).size(48.dp),
        ) {
            Icon(
                imageVector = when (theme) {
                    1 -> Lucide.Sun
                    2 -> Lucide.Moon
                    else -> Lucide.Monitor
                },
                contentDescription = stringResource(R.string.preview_background, stringResource(label)),
                tint = (if (dark) Color.White else Color.Black).copy(alpha = 0.7f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private fun LazyListScope.inlineEditor(
    state: LazyListState,
    part: TrioSettingsPart,
    settings: TrioSettings,
    update: ((SettingsRepository) -> Unit) -> Unit,
    onEditColor: (RoleColor) -> Unit,
    onResetColors: () -> Unit,
    ringSettings: TrioSettings = settings,
    onBack: () -> Unit,
) {
    stickyHeader(key = "editorTitle") {
        Row(
            Modifier.fillMaxWidth().pinBelowTitle(state, "editorTitle")
                .background(MiuixTheme.colorScheme.surface).padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Lucide.ChevronLeft, contentDescription = stringResource(R.string.tablet_back),
                    tint = MiuixTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            }
            Text(stringResource(editorLabel(part, TrioAppearance.of(settings))),
                style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
        }
    }
    item(part) {
        Card {
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                PartSettingsContent(part, settings, update, onEditColor, onResetColors, ringSettings)
            }
        }
    }
}

@Composable
private fun DrawingSection(
    titleRes: Int,
    contentPadding: PaddingValues = DrawingItemMargin,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column {
        SmallTitle(
            text = stringResource(titleRes),
            modifier = Modifier.padding(top = 4.dp),
            insideMargin = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        )
        Card {
            Column(modifier = Modifier.fillMaxWidth().padding(contentPadding), content = content)
        }
    }
}

/** The overview describes the saved placement, independent of the sample scene. */
@Composable
internal fun PartsPage(
    wide: Boolean,
    editing: TrioSettingsPart?,
    update: ((SettingsRepository) -> Unit) -> Unit,
    onEditColor: (RoleColor) -> Unit,
    onResetColors: () -> Unit,
    listState: LazyListState,
    contentPadding: PaddingValues,
    settings: TrioSettings,
    onEdit: (TrioSettingsPart?) -> Unit,
    installingFont: Boolean,
    onChooseFont: () -> Unit,
    onClearFont: (String) -> Unit,
) {
    val a = TrioAppearance.of(settings)
    val groups = remember(a.style) {
        listOf(
            R.string.group_appearance to listOf(TrioSettingsPart.Appearance, TrioSettingsPart.Battery,
                TrioSettingsPart.Colors, TrioSettingsPart.Shade),
            R.string.group_network to listOf(TrioSettingsPart.Wifi, TrioSettingsPart.Mobile, TrioSettingsPart.Type),
            R.string.group_charge to listOfNotNull(TrioSettingsPart.Value, TrioSettingsPart.Bolt,
                TrioSettingsPart.Policy.takeIf { a.ring }),
            R.string.group_other to listOfNotNull(TrioSettingsPart.Clock.takeIf { a.slotted },
                TrioSettingsPart.Readouts),
        )
    }
    val detail = editing.takeIf { wide }
    BackHandler(enabled = detail != null) { onEdit(null) }
    val rightState = if (detail == null) listState else key(detail) { rememberLazyListState() }
    val preview: LazyListScope.() -> Unit = {
        item("componentPreview") {
            ComponentPreview(detail, settings, wide = true)
        }
    }
    SectionList(
        rightState, contentPadding, 6.dp, leading = preview.takeIf { wide },
    ) {
        if (detail != null) {
            inlineEditor(rightState, detail, settings, update, onEditColor, onResetColors) { onEdit(null) }
            return@SectionList
        }
        groups.forEach { (heading, parts) ->
            item(heading) {
                DrawingSection(heading, PaddingValues(0.dp)) {
                    parts.forEach { part ->
                        PartRow(part, settings, a) { onEdit(part) }
                    }
                }
            }
        }
        item("font") {
            DrawingSection(R.string.group_font, PaddingValues(0.dp)) {
                val chosen = settings.fontPath
                ArrowPreference(
                    title = stringResource(R.string.font_title),
                    summary = when {
                        installingFont -> stringResource(R.string.font_installing)
                        chosen.isEmpty() -> stringResource(R.string.font_summary_system)
                        else -> File(chosen).name
                    },
                    insideMargin = SettingsItemMargin,
                    enabled = !installingFont,
                    onClick = onChooseFont,
                )
                if (chosen.isNotEmpty()) {
                    ArrowPreference(
                        title = stringResource(R.string.font_clear_title),
                        summary = stringResource(R.string.font_clear_summary),
                        insideMargin = SettingsItemMargin,
                        enabled = !installingFont,
                        onClick = { onClearFont(chosen) },
                    )
                }
            }
        }
    }
}

internal fun editorLabel(part: TrioSettingsPart, a: TrioAppearance): Int = when (part) {
    TrioSettingsPart.Battery -> when {
        a.ring -> R.string.drawing_part_ring
        a.capsule -> R.string.capsule_container_title
        else -> part.labelRes
    }
    else -> drawingPartLabel(part)
}

@Composable
private fun PartRow(part: TrioSettingsPart, settings: TrioSettings, a: TrioAppearance, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 58.dp).padding(start = 18.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(editorLabel(part, a)), modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
        Text(placementSummary(part, settings, a), modifier = Modifier.weight(0.94f),
            style = MiuixTheme.textStyles.footnote1, textAlign = TextAlign.End,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Icon(Lucide.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

@Composable
private fun placementSummary(part: TrioSettingsPart, s: TrioSettings, a: TrioAppearance): String {
    val off = stringResource(R.string.mobile_type_off)
    val native = stringResource(R.string.ring_position_native)
    val outside = stringResource(R.string.mobile_type_outside)
    val emptyCapsule = a.capsule && a.ringZones.all { it.isEmpty() }
    fun zoneOf(piece: TrioZones.Part) = zonesFor(a).firstOrNull {
        a.ringZones[it.ordinal].contains(TrioZones.encodePart(piece))
    }
    val zone = part.part?.let(::zoneOf)
    val placement = zone?.let { stringResource(zoneLabelRes(it, a)) }
    return when (part) {
        TrioSettingsPart.Appearance -> {
            val scale = s.glyphScale.toString().removeSuffix(".0")
            stringResource(if (a.capsule) R.string.trio_style_capsule else R.string.trio_style_ring) + " · $scale%"
        }
        TrioSettingsPart.Battery -> stringResource(R.string.outline_summary, s.ringStroke)
        TrioSettingsPart.Colors -> if (a.roleColors) stringResource(R.string.summary_on) else off
        TrioSettingsPart.Shade -> stringResource(when {
            a.shadeNative && (a.shadeDetails || s.shadeType != Prefs.SHADE_TYPE_AUTO
                || s.shadeSignal != Prefs.SHADE_STACKED) -> R.string.shade_custom
            a.shadeNative -> R.string.summary_native_battery
            a.shadeDetails -> R.string.summary_custom
            else -> R.string.summary_follow
        })
        TrioSettingsPart.Wifi -> when {
            !a.wifi -> native
            emptyCapsule -> stringResource(R.string.drawing_hint_right)
            else -> placement ?: native
        }
        TrioSettingsPart.Mobile -> {
            val sim1 = a.showSim1 && zoneOf(TrioZones.Part.SIM_1) != null
            val sim2 = a.showSim2 && zoneOf(TrioZones.Part.SIM_2) != null
            when {
                a.stackedOut() && a.dataSimOnly -> stringResource(R.string.data_sim_only_title)
                a.parallelSignal -> stringResource(R.string.parallel_signal_title)
                a.stackedOut() -> stringResource(R.string.stacked_signal_title)
                !a.mobile || a.signalOutOfRing -> native
                sim1 && sim2 -> stringResource(R.string.summary_dual)
                sim1 -> stringResource(R.string.drawing_occupant_sim_1)
                sim2 -> stringResource(R.string.drawing_occupant_sim_2)
                emptyCapsule -> stringResource(R.string.summary_auto)
                else -> placement ?: native
            }
        }
        TrioSettingsPart.Type -> when {
            a.combinedSignal() -> stringResource(R.string.summary_combined)
            a.typeOutOfRing -> outside
            a.typeInRing -> placement ?: if (emptyCapsule) stringResource(R.string.drawing_hint_right) else off
            else -> off
        }
        TrioSettingsPart.Value -> if (!a.value) native else placement ?:
            if (emptyCapsule) stringResource(R.string.drawing_hint_right) else native
        TrioSettingsPart.Bolt -> if (a.boltMode != Prefs.BOLT_FOLLOW) {
            stringResource(boltStyles[a.boltMode])
        } else placement ?: when {
            a.ring && a.inlineBolt -> stringResource(R.string.summary_inline)
            emptyCapsule && a.value -> stringResource(R.string.drawing_hint_right)
            else -> native
        }
        TrioSettingsPart.Policy -> listOfNotNull(
            if (s.lowShowsValue) stringResource(R.string.summary_threshold, s.lowThreshold) else null,
            if (s.chargingShowsValue) stringResource(R.string.drawing_scene_charging) else null,
        ).joinToString(" · ").ifEmpty { off }
        TrioSettingsPart.Clock -> placement ?: if (emptyCapsule) stringResource(R.string.drawing_hint_left) else native
        TrioSettingsPart.Readouts -> when {
            s.perfPower && s.perfTemp -> stringResource(R.string.summary_both)
            s.perfPower -> stringResource(R.string.perf_power_title)
            s.perfTemp -> stringResource(R.string.perf_temp_title)
            else -> off
        }
    }
}

private fun drawingPartLabel(part: TrioSettingsPart): Int = when (part) {
    TrioSettingsPart.Appearance -> R.string.drawing_part_appearance
    TrioSettingsPart.Readouts -> R.string.drawing_part_readouts
    else -> part.part?.let(::occupantLabelRes) ?: part.labelRes
}

@Composable
private fun DrawingStyleSelector(
    settings: TrioSettings, scene: PreviewScene, dark: Boolean,
    snapshotForStyle: (Int) -> TrioSettings, onSelect: (Int) -> Unit,
) {
    val styles = listOf(Prefs.STYLE_RING, Prefs.STYLE_CAPSULE)
    val labels = listOf(R.string.trio_style_ring, R.string.trio_style_capsule)
    Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        styles.forEachIndexed { index, style ->
            val chosen = settings.trioStyle == style
            val alternate = remember(style, settings.trioStyle) {
                if (chosen) null else snapshotForStyle(style)
            }
            val sample = remember(settings, alternate) {
                if (alternate == null) settings else settings.withComponentsFrom(alternate, style)
            }
            val shape = RoundedCornerShape(16.dp)
            Row(
                Modifier.weight(1f).clip(shape)
                    .background(if (chosen) MiuixTheme.colorScheme.primary.copy(alpha = 0.12f)
                        else MiuixTheme.colorScheme.surfaceContainer)
                    .semantics { selected = chosen }
                    .clickable(enabled = settings.enabled, role = Role.RadioButton) { if (!chosen) onSelect(style) }
                    .heightIn(min = 56.dp).padding(vertical = 6.dp, horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                DrawingSmallPreview(sample, scene, dark,
                    Modifier.weight(1f, fill = false).size(width = 66.dp, height = 30.dp)
                        .clip(RoundedCornerShape(10.dp)))
                Text(stringResource(labels[index]), style = MiuixTheme.textStyles.body1,
                    color = if (chosen) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface)
            }
        }
    }
}

/**
 * Puts one [TrioPreviewView] into the state a preview wants.
 *
 * <p>Called from BOTH the factory and the update block, which is the point. A Compose
 * {@code AndroidView} runs {@code factory} once and {@code update} only on a
 * recomposition of that node; a LazyColumn item whose parent does not recompose can
 * therefore live its whole life with the state its factory gave it. The factory above
 * used to construct the view and leave it at its defaults - an empty ring - so the
 * preview showed the shipped look instead of the user's, and every settings tile drew
 * the same thing whatever they configured. One function, called from both places, is
 * what makes "the preview shows what you picked" true rather than likely.
 */
private fun applyPreviewState(
    view: TrioPreviewView,
    settings: TrioSettings,
    scene: PreviewScene,
    dark: Boolean,
    /**
     * Ink for the press highlight, or 0 to leave the view's own default alone.
     *
     * <p>Passed in rather than fixed in the view: the preview follows the system theme, and
     * the highlight was a fixed white - invisible on the light surface it spends most of
     * its life on. The callers pass the theme's own primary, so the region under the
     * finger is the same colour as every other "this is selected" in the app.
     */
    accent: Int = 0,
    outType: Boolean = false,
    outSignal: Boolean = false,
    highlight: TrioZones.Zone? = null,
) {
    if (accent != 0) {
        view.setHighlightColors(accent)
    }
    view.setSettings(settings)
    view.setOutTypeOnly(outType)
    view.setOutSignalOnly(outSignal)
    view.setHighlight(highlight)
    view.setPreviewBackground(if (dark) 0xFF1C1B1F.toInt() else 0xFFF2F2F7.toInt())
    view.setForeground(if (dark) 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
    view.setState(scene.level, scene.charging, scene.quickCharging, scene.powerSave,
        scene.low, scene.wifiLevel, MOBILE_LEVEL, scene.previewSlots, PREVIEW_TYPE)
}

@Composable
private fun DrawingSmallPreview(
    settings: TrioSettings, scene: PreviewScene, dark: Boolean, modifier: Modifier,
    outType: Boolean = false, outSignal: Boolean = false,
) {
    AndroidView(
        modifier = modifier,
        // The state is applied here as well as in update: see applyPreviewState.
        factory = { context ->
            TrioPreviewView(context).also {
                applyPreviewState(it, settings, scene, dark, outType = outType,
                    outSignal = outSignal)
            }
        },
        update = { view ->
            applyPreviewState(view, settings, scene, dark, outType = outType,
                outSignal = outSignal)
        },
    )
}

/**
 * The sample at the top of a component's settings sheet.
 *
 * <p>Both branches clip to the same shape as the cards this sheet is made of: the preview
 * is an {@code AndroidView} that paints its own background, and a Compose {@code clip}
 * alone does not reach inside it - the view rounds its own corners, and this keeps the
 * Compose layer from showing a square edge underneath the 12dp it rounds to.
 */
@Composable
internal fun ComponentPreview(part: TrioSettingsPart?, settings: TrioSettings, wide: Boolean = false) {
    var scene by rememberSaveable(part) {
        mutableStateOf(when (part) {
            TrioSettingsPart.Type -> PreviewScene.NoWifi
            TrioSettingsPart.Bolt -> PreviewScene.Charging
            TrioSettingsPart.Policy, TrioSettingsPart.Colors -> PreviewScene.Critical
            else -> PreviewScene.Normal
        })
    }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    if (wide) {
        var theme by rememberSaveable { mutableIntStateOf(0) }
        val dark = when (theme) { 1 -> false; 2 -> true; else -> systemDark }
        val height = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        DrawingSection(R.string.tablet_status_preview) {
            PreviewPanel(theme, { theme = it }, dark) {
                DrawingSettingsPreview(part, settings, scene, dark, (height * .34f).coerceIn(156.dp, 300.dp))
            }
            SceneSelector(scene, { scene = it }, Modifier.fillMaxWidth().padding(top = 8.dp), wrap = true)
        }
    } else {
        DrawingSettingsPreview(part, settings, scene, systemDark)
        SceneSelector(scene, { scene = it }, Modifier.fillMaxWidth().padding(vertical = 10.dp))
    }
}

@Composable
private fun DrawingSettingsPreview(
    part: TrioSettingsPart?, settings: TrioSettings, scene: PreviewScene, dark: Boolean,
    height: Dp = 92.dp,
) {
    val a = TrioAppearance.of(settings)
    val shape = RoundedCornerShape(12.dp)
    if (part == TrioSettingsPart.Readouts) {
        DrawingReadoutSample(settings, dark, Modifier.fillMaxWidth().height(height))
        Text(stringResource(R.string.drawing_readout_sample_summary),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(vertical = 4.dp))
    } else {
        DrawingSmallPreview(settings, scene, dark,
            Modifier.fillMaxWidth().height(height).clip(shape),
            outType = part == TrioSettingsPart.Type && a.typeOutOfRing,
            // The cell follows what the signal actually is this frame: the stacked reading
            // only exists out of ring with its switch on. In every other case the glyph
            // itself is the right sample, so this stays false.
            outSignal = part == TrioSettingsPart.Mobile && a.stackedOut(),
        )
    }
}

/**
 * A live sample of the two performance readouts.
 *
 * <p>The sample always shows a value for every readout that is switched on, even when the
 * current preview scene has nothing to report - the power reading only exists while
 * charging, and the default scene is not charging, so keying the sample to the scene left
 * this cell permanently blank.
 *
 * <p>The numbers (`9.6W`, `32°C`) are fixed stand-ins: a sample of the type, not a claim
 * about the device.
 *
 * <p><b>One fixed size, and the text is always whole.</b> The sample is not a measurement of
 * the status bar - the status bar is live, so a size change is visible there the moment the
 * slider moves. What this cell has to do is show <em>which pieces</em> are in the strip and
 * <em>roughly how they sit together</em>, so it draws one legible size and lets the longest
 * line decide it. Deriving the size from `outTypeSize` was tried and rejected: it made this
 * cell disagree with the network-type cell next to it, and at the sizes that fit the height
 * the text ran past the width and was silently clipped - "9.6W" showed as "9.6".
 *
 * <p>The weight is the reading's own, because that one is worth previewing: it is the only
 * property that changes the shape of the text rather than just its size.
 */
@Composable
private fun DrawingReadoutSample(settings: TrioSettings, dark: Boolean, modifier: Modifier) {
    val a = TrioAppearance.of(settings)
    // With neither switch on there is nothing to report, but the cell still has to show
    // the type it sizes: one line, because the single-reading size is what the
    // "overall reading size" row acts on when only one reading exists.
    val readings = listOfNotNull(
        if (settings.perfPower) "9.6W" else null,
        if (settings.perfTemp) "32°C" else null,
    ).ifEmpty { listOf("32°C") }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier.clip(RoundedCornerShape(12.dp))
        .background(if (dark) Color(0xFF1C1B1F) else Color(0xFFF2F2F7)), contentAlignment = Alignment.Center) {
        // Fit the cell on both axes, measured rather than estimated: the widest line at a
        // trial size gives the width factor, and the number of lines gives the height one.
        // Whatever the longer constraint says wins, so nothing is ever clipped.
        val longest = readings.maxByOrNull { it.length }.orEmpty()
        val probe = if (longest.isEmpty()) {
            null
        } else {
            textMeasurer.measure(
                text = longest,
                style = TextStyle(
                    fontSize = 100.sp,
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight(a.perfTypeWeight()),
                ),
                maxLines = 1,
            )
        }
        // 100sp was the trial size, so a single glyph-run's width per unit of font size is
        // its measured width over 100. Margins keep the text clear of the rounded corners.
        val widthPerUnit = probe?.let { with(density) { it.size.width.toDp().value } / 100f } ?: 0f
        val byWidth = if (widthPerUnit > 0f) maxWidth.value * 0.86f / widthPerUnit else 0f
        val byHeight = maxHeight.value * 0.82f / (readings.size * 1.35f)
        val size = minOf(
            if (byWidth > 0f) byWidth else byHeight,
            byHeight,
        )
        Text(readings.joinToString("\n"), color = if (dark) Color.White else Color.Black,
            fontSize = with(density) { size.dp.toSp() },
            lineHeight = with(density) { (size * 1.3f).dp.toSp() },
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight(a.perfTypeWeight()), textAlign = TextAlign.Center)
    }
}

/**
 * The three out-of-ring pieces, each as a live sample.
 *
 * <p>A cell shows "hidden" only when the piece <em>cannot</em> be previewed at all - the
 * network type when it is set to draw inside the ring. A switch that is merely off is not
 * a reason to blank the cell: these samples exist so the size and weight rows have
 * something to act on, and a user who has just switched a reading off still needs to see
 * what it will look like before switching it back on. The two readouts already say so
 * themselves, in [DrawingReadoutSample]'s own empty state.
 */
/**
 * The three out-of-ring pieces, positioned the way the status bar actually lays them out.
 *
 * <p><b>The row runs left to right and the RIGHTmost tile is the one next to the battery.</b>
 * That is not a cosmetic choice: {@code layoutOutRingStrip} measures every slot from the
 * battery outwards, so the stored order's first entry is the piece nearest the battery and
 * therefore the rightmost one on screen in LTR. Drawing the list left to right in stored
 * order - which is what this card first did - showed the arrangement mirrored, so the arrows
 * moved a piece the opposite way from the tile the user pressed.
 *
 * <p>The stored array stays in "nearest the battery first" order, because that is what the
 * layout consumes. Only the <em>rendering</em> is reversed, and only here: making the storage
 * order screen order would push the mirror image into every other reader.
 *
 * <p><b>The tiles are ordered, and that is the control.</b> Showing the samples in the shipped
 * order would make the setting invisible: the user would move a piece, read "first", and still
 * be looking at the same three tiles.
 *
 * <p>Which piece survives a narrow row is separate and deliberately not offered here: that is
 * a judgement about what a reading is worth ([Prefs.OUT_PRIORITY]), not a preference.
 */
@Composable
private fun DrawingOutsideParts(
    settings: TrioSettings, scene: PreviewScene, dark: Boolean,
    onEdit: (TrioSettingsPart) -> Unit, onReorder: (IntArray) -> Unit,
) {
    val a = TrioAppearance.of(settings)
    val order = settings.outOrder
    // Screen order: outermost (furthest from the battery) on the left, nearest on the right.
    val onScreen = order.reversedArray()
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            onScreen.forEachIndexed { screenIndex, slot ->
                val part = trioSettingsPartFor(slot) ?: return@forEachIndexed
                // The stored index this tile occupies. Moving "towards the battery" means a
                // LOWER stored index, which is one step to the RIGHT on screen.
                val stored = order.size - 1 - screenIndex
                Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                    .clickable(role = Role.Button) { onEdit(part) }.padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    val previewable = when (part) {
                        // The type has exactly one reason to be unpaintable here: it is set to
                        // draw inside the ring, so there is no out-of-ring label to show.
                        TrioSettingsPart.Type -> a.typeOutOfRing
                        // Both of these can always be drawn as a sample.
                        else -> true
                    }
                    if (!previewable) {
                        Box(Modifier.fillMaxWidth().height(58.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.drawing_preview_hidden), style = MiuixTheme.textStyles.footnote2,
                                textAlign = TextAlign.Center)
                        }
                    } else if (part == TrioSettingsPart.Readouts) {
                        DrawingReadoutSample(settings, dark, Modifier.fillMaxWidth().height(58.dp))
                    } else {
                        DrawingSmallPreview(settings, scene, dark, Modifier.fillMaxWidth().height(58.dp),
                            outType = part == TrioSettingsPart.Type, outSignal = part == TrioSettingsPart.Mobile)
                    }
                    Text(stringResource(drawingPartLabel(part)), style = MiuixTheme.textStyles.footnote2,
                        textAlign = TextAlign.Center)
                    OutOrderArrows(
                        // Right = towards the battery, left = outwards, matching the tiles.
                        canMoveRight = stored > 0,
                        canMoveLeft = stored < order.size - 1,
                        onMoveRight = { onReorder(swapped(order, stored, stored - 1)) },
                        onMoveLeft = { onReorder(swapped(order, stored, stored + 1)) },
                    )
                }
            }
        }
        // Which end is the battery is the one thing a horizontal row cannot say by itself.
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.out_order_outwards),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = stringResource(R.string.out_order_battery),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** One tile's left/right pair, disabled at the ends rather than hidden. */
@Composable
private fun OutOrderArrows(
    canMoveRight: Boolean,
    canMoveLeft: Boolean,
    onMoveRight: () -> Unit,
    onMoveLeft: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OrderButton(
            icon = Lucide.ChevronLeft,
            modifier = Modifier.weight(1f),
            description = R.string.out_order_move_out,
            enabled = canMoveLeft,
        ) { onMoveLeft() }
        OrderButton(
            icon = Lucide.ChevronRight,
            modifier = Modifier.weight(1f),
            description = R.string.out_order_move_in,
            enabled = canMoveRight,
        ) { onMoveRight() }
    }
}

/** {@code order} with two entries exchanged; a copy, so the snapshot stays immutable. */
private fun swapped(order: IntArray, from: Int, to: Int): IntArray {
    val next = order.copyOf()
    if (from !in next.indices || to !in next.indices) return next
    val held = next[from]
    next[from] = next[to]
    next[to] = held
    return next
}

/** The tile a stored {@code OUT_SLOT_*} id stands for. */
private fun trioSettingsPartFor(slot: Int): TrioSettingsPart? = when (slot) {
    Prefs.OUT_SLOT_SIGNAL -> TrioSettingsPart.Mobile
    Prefs.OUT_SLOT_READOUTS -> TrioSettingsPart.Readouts
    Prefs.OUT_SLOT_TYPE -> TrioSettingsPart.Type
    else -> null
}

/** Explain the saved component using the same runtime frame as the visible glyph. */
@Composable
private fun PlacementFeedback(
    selection: ZoneSelection,
    appearance: TrioAppearance,
    scene: PreviewScene,
    sims: Int,
) {
    val actual = TrioZones.occupant(
        selection.zone, appearance, scene.level, scene.charging,
        scene.wifiLevel, PREVIEW_TYPE, sims,
    )
    if (actual == selection.part) return

    val messageRes = when {

        scene.charging && selection.part != TrioZones.Part.BOLT -> R.string.drawing_feedback_charging
        selection.part == TrioZones.Part.BOLT && !scene.charging -> R.string.drawing_feedback_bolt
        selection.part == TrioZones.Part.WIFI && scene.wifiLevel < 0 -> R.string.drawing_feedback_wifi
        else -> R.string.drawing_feedback_other
    }
    Text(
        text = stringResource(
            messageRes,
            stringResource(occupantLabelRes(selection.part)),
            stringResource(zoneLabelRes(selection.zone, appearance)),
            stringResource(occupantLabelRes(actual)),
        ),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(top = 10.dp),
    )
}

/**
 * Writes the switch combination already solved for the selected zone and component.
 *
 * <p>The combination is solved by [TrioZones.assign] against the real arbitration
 * rule, so nothing here decides which switches to move. That is deliberate: this
 * page asks for an outcome ("put the number in the middle") and the renderer decides
 * what that costs, which is the only arrangement that cannot drift.
 *
 * <p>Only the switches that differ are written, and they are written through the same
 * repository setters the rest of the screen uses - so the local commit, the push to
 * the hooked process and the broadcast all happen exactly once per changed switch.
 */
private fun applyZoneAssignment(
    next: TrioSettings,
    repository: SettingsRepository,
    settings: TrioSettings,
) {
    // The slot-driven arrangements write the whole layout in one transaction. The capsule
    // joined the ring here once its two dot rows became placements: its bands now come from
    // ringZones too, so pushing only the switches would leave the rows un-moveable - which is
    // the defect this path used to have, where the openings showed dots no setting could
    // change.
    if (TrioZones.hasSlots(next)) {
        repository.applyRingAssignment(next)
        return
    }
    if (next.showWifi != settings.showWifi) repository.setShowWifi(next.showWifi)
    if (next.showMobile != settings.showMobile) repository.setShowMobile(next.showMobile)
    if (next.showValue != settings.showValue) repository.setShowValue(next.showValue)
    if (next.showBolt != settings.showBolt) repository.setShowBolt(next.showBolt)
    if (next.dualSim != settings.dualSim) repository.setDualSim(next.dualSim)
    if (next.valueCentred != settings.valueCentred) {
        repository.setValueCentred(next.valueCentred)
    }
    if (next.mobileTypeMode != settings.mobileTypeMode) {
        repository.setMobileTypeMode(next.mobileTypeMode)
    }
}

/**
 * The list of pieces that can be put in one zone.
 *
 * <p>Every entry comes from [TrioZones.choices], which answers by asking the solver
 * whether each piece is placeable - so the menu and the solver cannot disagree. A
 * piece the zone cannot hold at all is still listed, greyed out with the reason,
 * rather than hidden: a missing entry leaves the user wondering whether they opened
 * the wrong list, where a disabled one tells them why.
 *
 * <p>"Nothing here" is the first entry, because emptying a zone is a normal thing to
 * want and burying it at the bottom would push it out of sight on a long list.
 */
@Composable
private fun ZonePickerDialog(
    zone: TrioZones.Zone,
    settings: TrioSettings,
    appearance: TrioAppearance,
    scene: PreviewScene,
    sims: Int,
    onChoose: (TrioZones.Part?) -> Unit,
    onEdit: (TrioZones.Part) -> Unit,
    onDismiss: () -> Unit,
) {
    // Asked of the frame the user is looking at, not of a fixed one: the title says
    // what is in the zone now, and the bolt only exists while charging - so a
    // hard-coded frame would have the title name a piece the user cannot see.
    val current = TrioZones.occupant(
        zone, appearance, scene.level, scene.charging,
        scene.wifiLevel, PREVIEW_TYPE, sims,
    )
    val solvable = TrioZones.placementChoices(zone, settings, sims)
    // This third's saved list, which is what "already here" and "elsewhere" are judged
    // against. Read from the appearance rather than from settings so it is the same list
    // the preview is drawing from.
    val chain = appearance.ringZones[zone.ordinal]
    val canEmpty = TrioZones.place(zone, null, settings, sims) != null

    // Taking a piece out of another third is the one tap here that is not reversible by
    // tapping again: the row it came from is left short, and the user may not have been
    // looking at that third at all. So that tap asks first, and the question names both
    // thirds. Everything else - placing a piece that is nowhere, promoting one already
    // in this list, emptying this list - stays a single tap, because it either changes
    // nothing elsewhere or is the thing the user opened the sheet to do.
    var confirmingMove by remember { mutableStateOf<ZoneMove?>(null) }

    // A bottom sheet, the same container the component settings open in. Picking what goes
    // in a zone and sizing it are two answers about one component, and they used to arrive
    // in two different shapes - a centred dialog for the first, a sheet for the second - which
    // made the long-press shortcut on a picker row feel like it left the screen it was on.
    // The title carries the zone and what is in it now, as before.
    // The gesture bar overlays the bottom of the window, so the last row has to clear it.
    // The component sheet measures the same inset the same way; forgetting it here put the
    // list flush against the screen edge, under the home indicator.
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    OverlayBottomSheet(
        show = true,
        title = stringResource(
            R.string.drawing_pick_title,
            stringResource(zoneLabelRes(zone, appearance)),
            stringResource(occupantLabelRes(current)),
        ),
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = bottomInset)) {
            // Same bounce as the component sheet: a bare verticalScroll has none, so the list
            // stopped dead at its ends instead of springing back.
            Column(modifier = Modifier.weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 4.dp)) {
                // Emptying first: it is a normal request, and putting it last would push
                // it off the bottom of a long list.
                PickerRow(
                    title = stringResource(R.string.drawing_occupant_none),
                    summary = stringResource(if (canEmpty) R.string.drawing_pick_none_summary else R.string.drawing_clock_fixed),
                    selected = current == null,
                    enabled = canEmpty,
                    onClick = { if (canEmpty) onChoose(null) },
                    onLongClick = null,
                )

                // placeableParts, not Part.entries: the aggregate meter is retired, so
                // listing it here would offer a piece that would immediately be reported
                // as un-placeable.
                TrioZones.placeableParts().forEach { part ->
                    val canPlace = solvable.contains(part)
                    val id = TrioZones.encodePart(part)
                    // Three questions, drawn differently:
                    //
                    //   current   - being drawn in this third right now;
                    //   inZone    - already in THIS third's list, just not the one winning;
                    //   elsewhere - placed in a DIFFERENT third. Tapping moves it here and
                    //               leaves that other third short, so the row says so first
                    //               and the tap is confirmed before it happens.
                    val inZone = chain.contains(id)
                    val elsewhere = if (inZone) null else TrioZones.Zone.entries.firstOrNull { z ->
                        z != zone && appearance.ringZones[z.ordinal].contains(id)
                    }
                    // A refusal has two shapes here, and they are different sentences. The
                    // ring's middle does not hold a signal row at all - a rule about the
                    // band, which no switch can change (see TrioZones.ringAccepts) - while
                    // anything else the solver cannot place is a frame that does not exist
                    // yet. Saying "the middle does not fit this component" for the first
                    // would leave the user hunting for a setting that would fix it.
                    val reason = when {
                        canPlace -> null
                        !TrioZones.accepts(zone, part, settings) -> stringResource(
                            R.string.drawing_pick_signal_in_centre,
                            stringResource(occupantLabelRes(part)),
                        )
                        else -> stringResource(
                            R.string.drawing_pick_impossible,
                            stringResource(zoneLabelRes(zone, appearance)),
                        )
                    }
                    // Only STATE, never what the component does. It used to fall through to
                    // the component description, so one column carried four different kinds
                    // of sentence - "showing now", "promote to first", "moving from below",
                    // and a paragraph about what Wi-Fi arcs are - and the reader had to work
                    // out which kind each line was before it meant anything.
                    // Only a REFUSAL gets a sentence. The rest of the states are already said
                    // twice - a word beside the title, a mark at the end - and adding a line
                    // under them made the list read as four kinds of message stacked.
                    val summary = reason
                    PickerRow(
                        title = stringResource(occupantLabelRes(part)),
                        summary = summary,
                        selected = current == part,
                        inZone = inZone,
                        elsewhere = elsewhere != null,
                        enabled = canPlace,
                        onClick = {
                            if (canPlace) {
                                if (elsewhere != null) {
                                    confirmingMove = ZoneMove(part, elsewhere)
                                } else {
                                    onChoose(part)
                                }
                            }
                        },
                        onLongClick = if (canPlace) {
                            { onEdit(part) }
                        } else {
                            null
                        },
                    )
                }

            }
            // No close button. This is a bottom sheet: it dismisses by swipe and by tapping
            // the scrim, and a full-width primary-coloured "Close" under a list of choices
            // reads as the thing to do rather than as the way out. The component sheet has
            // never had one either, and the two are the same kind of surface now.
        }
    }

    confirmingMove?.let { move ->
        OverlayDialog(
            show = true,
            title = stringResource(R.string.drawing_move_title),
            summary = stringResource(
                R.string.drawing_move_summary,
                stringResource(occupantLabelRes(move.part)),
                stringResource(zoneLabelRes(move.from, appearance)),
            ),
            onDismissRequest = { confirmingMove = null },
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextButton(
                    text = stringResource(R.string.cancel),
                    onClick = { confirmingMove = null },
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        confirmingMove = null
                        onChoose(move.part)
                    },
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.drawing_move_confirm))
                }
            }
        }
    }
}

/** A pending "take this piece out of another third" request, named well enough to ask about. */
private class ZoneMove(val part: TrioZones.Part, val from: TrioZones.Zone)

/** One entry in the picker. */
@Composable
private fun PickerRow(
    title: String,
    summary: String?,
    selected: Boolean,
    inZone: Boolean = false,
    elsewhere: Boolean = false,
    enabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val content = if (enabled) {
        MiuixTheme.colorScheme.onSurface
    } else {
        MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                when {
                    // Four states, four looks, because each answers a different question:
                    //
                    //   selected  - being drawn here now       (strong tint + check)
                    //   inZone    - already in this list       (quiet tint + tag)
                    //   elsewhere - placed in ANOTHER third    (faint tint + tag)
                    //   none      - not placed anywhere        (plain row)
                    //
                    // One highlight for "present" and "drawn" would claim every listed
                    // piece is on screen; no mark for "elsewhere" would hide that tapping
                    // it takes the piece away from another third.
                    selected -> MiuixTheme.colorScheme.primaryContainer
                    inZone -> MiuixTheme.colorScheme.surfaceContainerHigh
                    elsewhere -> MiuixTheme.colorScheme.surfaceContainer
                    else -> Color.Transparent
                },
            )
            .semantics { this.selected = selected }
            .combinedClickable(enabled = enabled, role = Role.RadioButton,
                onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.body1,
                    color = if (selected) MiuixTheme.colorScheme.onPrimaryContainer else content,
                )
                // A word rather than only a tint: this state has to survive a colour the
                // user cannot distinguish, and it decides whether a tap adds a second
                // entry, promotes the existing one, or MOVES the piece out of another
                // third. "已在环内" and "在别处" are deliberately different words.
                when {
                    inZone && !selected -> Text(
                        text = stringResource(R.string.drawing_pick_in_zone),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                    elsewhere -> Text(
                        text = stringResource(R.string.drawing_pick_elsewhere),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            // No second line. The state is already written beside the title as a word and
            // marked at the end of the row; a subtitle repeating it made one fact appear
            // three times, and when it repeated a REFUSAL it said the same sentence twice
            // in two different places.
            //
            // What is left is the one case a tag cannot carry: a frame that cannot hold the
            // piece at all, where the reason is not a state but an obstacle.
            if (summary != null) {
                Text(
                    text = summary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        when {
            // Three marks, not three tints: the end of the row has to say which kind of
            // "present" this is even for a reader who cannot tell the tints apart, and it
            // is the only cue for why tapping takes the piece AWAY from another third.
            //
            //   ✓  drawn here right now  - a check, the universal "this is it";
            //   lock  held by another third - the piece is taken, and tapping steals it;
            //   dot   in this third's list, just not the one winning - present, not taken.
            selected -> Icon(
                imageVector = Lucide.Check,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(18.dp),
            )
            inZone -> Icon(
                imageVector = Lucide.CircleDot,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            elsewhere -> Icon(
                imageVector = Lucide.Lock,
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** The page-tab handler's "remove this entry" delta; anything else moves by it. */
private const val REMOVE = 0

/** Order is persistent. Which entry is visible depends on the selected scene. */
@Composable
private fun PriorityPreferenceRow(
    index: Int,
    part: TrioZones.Part,
    lastIndex: Int,
    isDrawing: Boolean,
    onMove: (Int, Int) -> Unit,
    onRemove: () -> Unit,
    onEdit: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val accent = MiuixTheme.colorScheme.primary
        val secondary = MiuixTheme.colorScheme.onSurfaceVariantSummary
        Row(
            Modifier.weight(1f).clickable(role = Role.Button, onClick = onEdit)
                .heightIn(min = 62.dp).padding(vertical = 6.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(28.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (isDrawing) accent.copy(alpha = 0.12f)
                        else MiuixTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Text((index + 1).toString(), style = MiuixTheme.textStyles.footnote1,
                    color = if (isDrawing) accent else secondary)
            }
            Column {
                Text(stringResource(occupantLabelRes(part)), style = MiuixTheme.textStyles.body1)
                Text(
                    stringResource(if (isDrawing) R.string.drawing_priority_showing
                        else R.string.drawing_priority_fallback),
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (isDrawing) accent else secondary,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OrderButton(
                icon = Lucide.ChevronUp,
                description = R.string.drawing_priority_move_up,
                enabled = index > 0,
            ) { onMove(index, -1) }
            OrderButton(
                icon = Lucide.ChevronDown,
                description = R.string.drawing_priority_move_down,
                enabled = index < lastIndex,
            ) { onMove(index, 1) }
            OrderButton(
                icon = Lucide.X,
                description = R.string.drawing_priority_remove,
                enabled = true,
            ) { onRemove() }
        }
    }
}

/**
 * One of the three small controls beside a priority row.
 *
 * <p>Disabled rather than hidden at the ends of the list: a row that loses its up arrow at the
 * top would look like a different row, and the user is clicking by position.
 */
@Composable
private fun OrderButton(
    icon: ImageVector,
    description: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(44.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = stringResource(description),
            tint = if (enabled) MiuixTheme.colorScheme.onSurfaceVariantSummary
                else MiuixTheme.colorScheme.outline,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** The large glyph, with the three zones as touch targets and guides.
 *
 * <p>The zones are resolved by the <em>view</em>, because it is what knows the
 * transform the glyph is drawn with: the gestures here ask it for the third under
 * the finger rather than working one out from the touch coordinates. That is the
 * whole design of this composable - a second copy of the design-to-view mapping on
 * the Compose side is exactly how a hot spot ends up beside the piece it names.
 *
 * <p>The gestures are Compose's rather than a touch listener on the view, and that
 * is a deliberate correction: a listener returning true for `ACTION_DOWN` swallows
 * the event, so the page could not be scrolled by dragging over a glyph that fills
 * most of the screen. [detectTapGestures] instead gives up the moment the finger
 * moves past the touch slop, so a drag scrolls the list and a press that stays put
 * is a tap.
 *
 * <p>The handler reads its callbacks through [rememberUpdatedState] so the detector,
 * which is keyed on the settings rather than rebuilt per frame, always calls the
 * current lambda; one captured at composition would close over an older snapshot
 * and flip a switch based on what was on screen several edits ago.
 */
@Composable
private fun DrawingGlyph(
    settings: TrioSettings,
    scene: PreviewScene,
    dark: Boolean,
    pressed: TrioZones.Zone?,
    onPressChange: (TrioZones.Zone?) -> Unit,
    onPickZone: (TrioZones.Zone) -> Unit,
    onEditZone: (TrioZones.Zone) -> Unit,
    onEditBattery: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The theme's own accent, so the press highlight is the same colour as the rest of the
    // app's "selected" affordances and stays visible on both themes.
    val accent = MiuixTheme.colorScheme.primary.toArgb()
    val currentPress = rememberUpdatedState(onPressChange)
    val currentPick = rememberUpdatedState(onPickZone)
    val currentEdit = rememberUpdatedState(onEditZone)
    val currentBattery = rememberUpdatedState(onEditBattery)

    // The view the gestures interrogate. A plain holder rather than a MutableState:
    // it is written once, from `factory`, and read only later - when a finger
    // arrives - so there is nothing here that ought to trigger recomposition, and
    // writing state during the layout that creates the view would.
    val holder = remember { arrayOfNulls<TrioPreviewView>(1) }
    // Resolved against the view that is actually laid out, so a gesture arriving
    // before the first layout finds no zone instead of guessing one.
    val zoneAt: (Offset) -> TrioZones.Zone? = { offset ->
        holder[0]?.zoneAt(offset.x, offset.y)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .pointerInput(settings, scene) {
                detectTapGestures(
                    onPress = { offset ->
                        currentPress.value(if (holder[0]?.isBatteryRingAt(offset.x, offset.y) == true)
                            null else zoneAt(offset))
                        // Waits for the press to resolve, which is also what lets a
                        // drag cancel this detector and be handled as a scroll.
                        tryAwaitRelease()
                        currentPress.value(null)
                    },
                    onTap = { offset ->
                        if (holder[0]?.isBatteryRingAt(offset.x, offset.y) == true) currentBattery.value()
                        else zoneAt(offset)?.let { currentPick.value(it) }
                    },
                    onLongPress = { offset ->
                        if (holder[0]?.isBatteryRingAt(offset.x, offset.y) == true) currentBattery.value()
                        else zoneAt(offset)?.let { currentEdit.value(it) }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        AndroidView(
            // Fills the square Box above; the aspect ratio belongs to the Box so the
            // gesture detector covers exactly the area the glyph is drawn in.
            modifier = Modifier.fillMaxSize(),
            // Applied in the factory too: an AndroidView whose node never recomposes
            // keeps whatever its factory gave it, and a view left at its defaults draws
            // the shipped look rather than the user's. See applyPreviewState.
            factory = { context ->
                TrioPreviewView(context).also { view ->
                    holder[0] = view
                    applyPreviewState(view, settings, scene, dark, accent = accent,
                        highlight = pressed)
                }
            },
            update = { view ->
                applyPreviewState(view, settings, scene, dark, accent = accent,
                    highlight = pressed)
            },
        )
    }
}

/** The short name for a piece, for the zone rows and the picker. */
private fun occupantLabelRes(part: TrioZones.Part?): Int = when (part) {
    TrioZones.Part.WIFI -> R.string.drawing_occupant_wifi
    TrioZones.Part.MOBILE -> R.string.drawing_occupant_mobile
    TrioZones.Part.VALUE -> R.string.drawing_occupant_value
    TrioZones.Part.BOLT -> R.string.drawing_occupant_bolt
    TrioZones.Part.TYPE -> R.string.drawing_occupant_type
    TrioZones.Part.SIM_1 -> R.string.drawing_occupant_sim_1
    TrioZones.Part.SIM_2 -> R.string.drawing_occupant_sim_2
    TrioZones.Part.CLOCK -> R.string.drawing_occupant_clock
    null -> R.string.drawing_occupant_none
}

/**
 * The zone's own name, for the picker's title and its refusals.
 *
 * <p>One name set for every style: top, middle, bottom. The three arrangements differ in
 * their shape, not in the question the user is asking - "where on the icon does this go" -
 * so giving the capsule its own vocabulary ("top opening", "inside") said the same thing
 * less directly and implied a difference that does not exist.
 *
 * <p>The `appearance` parameter is kept because callers already have it to hand and a future
 * style that genuinely needs a different word should change it here rather than at six call
 * sites; nothing in this function reads it today.
 */
private fun zoneLabelRes(zone: TrioZones.Zone, a: TrioAppearance): Int = when (zone) {
    TrioZones.Zone.TOP -> R.string.drawing_hint_top
    // In the capsule the interior is two cells side by side, so its right half is
    // the RIGHT cell rather than a centre. The ring and the rectangle keep 涓儴: for
    // them the interior really is the middle, and a single cell.
    TrioZones.Zone.CENTRE -> if (a.capsule) R.string.drawing_hint_right
        else R.string.drawing_hint_centre
    TrioZones.Zone.BOTTOM -> R.string.drawing_hint_bottom
    TrioZones.Zone.LEFT -> R.string.drawing_hint_left
    TrioZones.Zone.MIDDLE -> R.string.drawing_hint_centre
}

private fun zonesFor(a: TrioAppearance) = placementZones(a.capsule)

/**
 * Says that the signal rows are drawn outside the ring, whatever this list holds.
 *
 * <p>Shown inside the order card rather than as a dialog: it is a standing explanation of why
 * nothing here is producing dots, not an event to acknowledge. A user who has just switched
 * the signal to 环外 (or who upgraded into that state) sees this instead of concluding the
 * module broke.
 */
@Composable
private fun SignalOutOfRingNotice() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Lucide.Info,
            contentDescription = null,
            tint = MiuixTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = stringResource(R.string.drawing_signal_out_of_ring_notice),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

/** One line saying what a piece is, for the picker. */
private fun partSummaryRes(part: TrioZones.Part): Int = when (part) {
    TrioZones.Part.WIFI -> R.string.show_wifi_summary
    TrioZones.Part.MOBILE -> R.string.show_mobile_summary
    TrioZones.Part.VALUE -> R.string.show_value_summary
    TrioZones.Part.BOLT -> R.string.show_bolt_summary
    TrioZones.Part.TYPE -> R.string.show_mobile_type_summary
    TrioZones.Part.SIM_1 -> R.string.show_sim_1_summary
    TrioZones.Part.SIM_2 -> R.string.show_sim_2_summary
    TrioZones.Part.CLOCK -> R.string.clock_size_summary
}

/**
 * The preview-state chips.
 *
 * <p>A horizontal strip rather than a dropdown: there are six, their labels are
 * short, and seeing the whole set is what tells the user that a charging frame is
 * reachable at all - which is the only way the bolt becomes tappable.
 */
@Composable
private fun SceneSelector(
    selected: PreviewScene,
    onSelect: (PreviewScene) -> Unit,
    modifier: Modifier = Modifier,
    wrap: Boolean = false,
) {
    if (wrap) {
        FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            PreviewScene.entries.forEach { entry ->
                SceneChip(stringResource(entry.labelRes), selected == entry) { onSelect(entry) }
            }
        }
        return
    }
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = selected.ordinal)
    LaunchedEffect(selected) {
        val visible = scroll.layoutInfo.visibleItemsInfo.firstOrNull { it.index == selected.ordinal }
        if (visible == null || visible.offset < 0 || visible.offset + visible.size > scroll.layoutInfo.viewportEndOffset) {
            scroll.scrollToItem(selected.ordinal)
        }
    }
    LazyRow(state = scroll, modifier = modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(PreviewScene.entries, key = { it.name }) { entry ->
            SceneChip(
                label = stringResource(entry.labelRes),
                selected = entry == selected,
                onClick = { onSelect(entry) },
            )
        }
    }
}

/** One state chip. */
@Composable
private fun ZoneSelector(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val measurer = rememberTextMeasurer()
    val style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Bold)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        // The contour uses equal slots. Avoid truncating a long zone name even when selected.
        val slot = (constraints.maxWidth - with(LocalDensity.current) { 8.dp.roundToPx() }) / labels.size
        val padding = with(LocalDensity.current) { 12.dp.roundToPx() }
        if (labels.all { measurer.measure(it, style).size.width + padding <= slot }) {
            TabRowWithContour(tabs = labels, selectedTabIndex = selected,
                onTabSelected = onSelect, modifier = Modifier.fillMaxWidth())
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                labels.forEachIndexed { index, label ->
                    SceneChip(label, index == selected) { onSelect(index) }
                }
            }
        }
    }
}

@Composable
private fun SceneChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) {
                    MiuixTheme.colorScheme.primary
                } else {
                    MiuixTheme.colorScheme.surfaceContainerHigh
                },
            )
            .semantics { this.selected = selected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 42.dp)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = if (selected) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
    }
}
