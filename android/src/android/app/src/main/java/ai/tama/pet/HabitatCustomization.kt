package ai.tama.pet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Chair
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Eco
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import java.io.File

internal enum class HabitatTab(val title: Int, val icon: ImageVector) {
    ROOM(R.string.nm_habitat_environment, Icons.Outlined.Eco),
    FURNITURE(R.string.nm_habitat_furniture, Icons.Outlined.Chair),
    EQUIPMENT(R.string.nm_habitat_equipment, Icons.Outlined.DesktopWindows),
    DECOR(R.string.nm_habitat_decor, Icons.Outlined.AutoAwesome),
}

@Composable
internal fun HabitatTabs(selected: HabitatTab, onSelect: (HabitatTab) -> Unit) {
    val palette = habitatPalette
    Surface(shape = RoundedCornerShape(20.dp), color = palette.card, border = BorderStroke(1.dp, palette.line)) {
        Row(
            Modifier.fillMaxWidth().selectableGroup().padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for (tab in HabitatTab.entries) {
                val active = selected == tab
                val foreground = if (active) Color.White else palette.ink
                Column(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(17.dp))
                        .then(if (active) Modifier.background(habitatTeal) else Modifier)
                        .selectable(selected = active, onClick = { onSelect(tab) }, role = Role.Tab)
                        .heightIn(min = 46.dp).padding(horizontal = 2.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(tab.icon, contentDescription = null, tint = foreground, modifier = Modifier.size(17.dp))
                    Text(
                        stringResource(tab.title), color = foreground, fontSize = 10.sp, lineHeight = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun HabitatCard(content: @Composable () -> Unit) {
    val palette = habitatPalette
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = palette.card, contentColor = palette.ink, border = BorderStroke(1.dp, palette.line),
        shadowElevation = 2.dp,
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
internal fun HabitatHeading(icon: ImageVector, title: Int, subtitle: Int? = null) {
    val palette = habitatPalette
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(palette.wash), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = palette.accent, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), color = palette.ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.ExtraBold)
            subtitle?.let { Text(stringResource(it), color = palette.muted, fontSize = 12.sp, lineHeight = 15.sp) }
        }
    }
}

@Composable
internal fun HabitatRoomSettings(
    room: HabitatRoom,
    photo: File?,
    revision: Int,
    importing: Boolean,
    onRoom: (HabitatRoom) -> Unit,
    onChoose: () -> Unit,
    onRestore: () -> Unit,
) {
    val palette = habitatPalette
    HabitatCard {
        HabitatHeading(Icons.Outlined.Image, R.string.nm_habitat_background, R.string.nm_habitat_background_hint)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tile = maxOf(50.dp, (maxWidth - 24.dp) / 5)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (option in HabitatRoom.entries) {
                    if (option == HabitatRoom.PHOTO && photo == null) continue
                    val label = stringResource(option.titleRes())
                    val selected = room == option
                    val shape = RoundedCornerShape(11.dp)
                    Surface(
                        modifier = Modifier.width(tile).height(55.dp).clip(shape)
                            .selectable(selected = selected, enabled = !importing, role = Role.RadioButton) { onRoom(option) }
                            .semantics { contentDescription = label },
                        shape = shape, color = palette.wash,
                        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) palette.accent else palette.line),
                    ) {
                        Box(Modifier.padding(if (selected) 3.dp else 1.dp).clip(RoundedCornerShape(8.dp))) {
                            HabitatRoomArt(option, photo, revision, Modifier.matchParentSize(), thumbnail = true)
                            if (selected) {
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(3.dp).size(19.dp).clip(CircleShape).background(palette.card),
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Outlined.Check, contentDescription = null, tint = palette.accent, modifier = Modifier.size(13.dp)) }
                            }
                        }
                    }
                }
            }
        }
        Text(stringResource(room.titleRes()), color = palette.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HabitatAction(
                if (importing) R.string.nm_habitat_importing else R.string.nm_habitat_choose_image,
                Icons.Outlined.Image, onChoose, Modifier.weight(1.15f), enabled = !importing, emphasized = true,
            )
            HabitatAction(R.string.nm_habitat_reset, Icons.Outlined.RestartAlt, onRestore, Modifier.weight(1f), enabled = !importing && room != HabitatRoom.ATELIER)
        }
    }
}

@Composable
internal fun HabitatRugChoices(current: HabitatRug, onSelect: (HabitatRug) -> Unit) {
    HabitatChoices(HabitatRug.entries, current, onSelect, label = {
        when (it) {
            HabitatRug.ORIGINAL -> R.string.nm_habitat_original
            HabitatRug.MINT -> R.string.nm_habitat_mint
            HabitatRug.PLUM -> R.string.nm_habitat_plum
        }
    }, swatch = { it.swatch() })
}

@Composable
internal fun HabitatMonitorChoices(current: HabitatMonitor, onSelect: (HabitatMonitor) -> Unit) {
    HabitatChoices(HabitatMonitor.entries, current, onSelect, label = {
        when (it) {
            HabitatMonitor.OCEAN -> R.string.nm_habitat_ocean
            HabitatMonitor.VIOLET -> R.string.nm_habitat_plum
            HabitatMonitor.AMBER -> R.string.nm_habitat_amber
        }
    }, swatch = { it.glow() })
}

@Composable
internal fun HabitatDecorChoices(current: HabitatDecoration, onSelect: (HabitatDecoration) -> Unit) {
    val neutral = habitatPalette.line
    HabitatChoices(HabitatDecoration.entries, current, onSelect, label = {
        when (it) {
            HabitatDecoration.NONE -> R.string.nm_habitat_original
            HabitatDecoration.LIGHTS -> R.string.nm_habitat_lights
            HabitatDecoration.LEAVES -> R.string.nm_habitat_leaves
        }
    }, swatch = {
        when (it) {
            HabitatDecoration.NONE -> neutral
            HabitatDecoration.LIGHTS -> Color(0xFFF7C478)
            HabitatDecoration.LEAVES -> Color(0xFF84B975)
        }
    })
}

@Composable
private fun <T> HabitatChoices(choices: List<T>, current: T, onSelect: (T) -> Unit, label: (T) -> Int, swatch: (T) -> Color) {
    val palette = habitatPalette
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (option in choices) {
            val active = current == option
            val shape = RoundedCornerShape(14.dp)
            Surface(
                modifier = Modifier.weight(1f).clip(shape)
                    .selectable(active, role = Role.RadioButton, onClick = { onSelect(option) }),
                shape = shape, color = if (active) palette.wash else palette.card,
                border = BorderStroke(1.dp, if (active) palette.accent else palette.line),
            ) {
                Column(
                    Modifier.heightIn(min = 65.dp).padding(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
                ) {
                    Box(Modifier.size(24.dp).clip(CircleShape).background(swatch(option)), contentAlignment = Alignment.Center) {
                        if (active) Icon(Icons.Outlined.Check, contentDescription = null, tint = Color(0xFF193634), modifier = Modifier.size(15.dp))
                    }
                    Text(stringResource(label(option)), color = palette.ink, textAlign = TextAlign.Center, fontSize = 11.sp, lineHeight = 14.sp)
                }
            }
        }
    }
}

@Composable
internal fun HabitatAction(
    label: Int,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    arrow: Boolean = false,
) {
    val palette = habitatPalette
    val color = if (!enabled) palette.muted else if (emphasized) palette.accent else palette.ink
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 46.dp),
        shape = RoundedCornerShape(11.dp), color = if (emphasized) palette.wash else palette.card,
        border = BorderStroke(1.dp, if (enabled && emphasized) palette.accent else palette.line),
    ) {
        Row(
            Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp, if (arrow) Alignment.Start else Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
            Text(
                stringResource(label), fontSize = 12.sp, lineHeight = 15.sp, color = color, fontWeight = FontWeight.SemiBold,
                modifier = if (arrow) Modifier.weight(1f) else Modifier,
            )
            if (arrow) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun HabitatWorkspaceCard(theme: HabitatMonitor, onTheme: () -> Unit, onApps: () -> Unit, onFurniture: () -> Unit) {
    HabitatCard {
        HabitatHeading(Icons.Outlined.DesktopWindows, R.string.nm_habitat_workspace, R.string.nm_habitat_workspace_hint)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 275.dp || LocalDensity.current.fontScale > 1.25f) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    HabitatDeskPreview(theme, Modifier.fillMaxWidth().height(122.dp))
                    WorkspaceLinks(onTheme, onApps, onFurniture, Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    HabitatDeskPreview(theme, Modifier.weight(1f).height(146.dp))
                    WorkspaceLinks(onTheme, onApps, onFurniture, Modifier.weight(1.23f))
                }
            }
        }
    }
}

@Composable
private fun HabitatDeskPreview(theme: HabitatMonitor, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(13.dp))) {
        Image(painterResource(R.drawable.tama_habitat_desk), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        androidx.compose.foundation.Canvas(Modifier.matchParentSize()) {
            val point = Offset(size.width * .46f, size.height * .46f)
            drawCircle(Brush.radialGradient(listOf(theme.glow().copy(alpha = .64f), Color.Transparent), point, size.minDimension * .52f), center = point, radius = size.minDimension * .52f)
        }
    }
}

@Composable
private fun WorkspaceLinks(onTheme: () -> Unit, onApps: () -> Unit, onFurniture: () -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HabitatAction(R.string.nm_habitat_computer_theme, Icons.Outlined.DesktopWindows, onTheme, Modifier.fillMaxWidth(), arrow = true)
        HabitatAction(R.string.nm_habitat_apps, Icons.Outlined.Apps, onApps, Modifier.fillMaxWidth(), arrow = true)
        HabitatAction(R.string.nm_habitat_desk, Icons.Outlined.Chair, onFurniture, Modifier.fillMaxWidth(), arrow = true)
    }
}
