package ai.tama.pet

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.openminis.app.R
import io.github.nanomuse.avatar.AvatarStore
import io.github.nanomuse.avatar.OwnClip
import io.github.nanomuse.pet.PetBackdrop
import io.github.nanomuse.pet.PetLadder
import io.github.nanomuse.pet.PetStage
import io.github.nanomuse.pet.PetStageLook
import io.github.nanomuse.pet.PetState
import io.github.nanomuse.ui.avatar.AgentMood
import io.github.nanomuse.ui.home.MuseTones
import java.io.File
import java.text.NumberFormat

internal data class HabitatPalette(
    val sky: Color,
    val ground: Color,
    val card: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val accent: Color,
    val wash: Color,
)

private val habitatDay = HabitatPalette(
    Color(0xFFD8EFEE), Color(0xFFF9EFD6), Color(0xFFFFFDF6), Color(0xFF16252D),
    Color(0xFF4D625F), Color(0xFFE2DFD0), Color(0xFF00636A), Color(0xFFDDF0EC),
)
private val habitatNight = HabitatPalette(
    Color(0xFF122F32), Color(0xFF262318), Color(0xFF202E2E), Color(0xFFF1F3E9),
    Color(0xFFB8C9C5), Color(0xFF3D504D), Color(0xFF87DAD3), Color(0xFF294744),
)
internal val habitatPalette: HabitatPalette
    @Composable get() = if (MuseTones.isDark) habitatNight else habitatDay
internal val habitatTeal = Brush.horizontalGradient(listOf(Color(0xFF00848A), Color(0xFF00565E)))

internal fun HabitatRoom.titleRes(): Int = when (this) {
    HabitatRoom.ATELIER -> R.string.nm_habitat_atelier
    HabitatRoom.BEACH -> R.string.nm_habitat_beach
    HabitatRoom.FALLS -> R.string.nm_habitat_falls
    HabitatRoom.LAB -> R.string.nm_habitat_lab
    HabitatRoom.NIGHT -> R.string.nm_habitat_night
    HabitatRoom.PHOTO -> R.string.nm_habitat_my_photo
}

private fun HabitatRoom.drawable(thumbnail: Boolean): Int = when (this) {
    HabitatRoom.ATELIER, HabitatRoom.PHOTO -> if (thumbnail) R.drawable.tama_habitat_thumb_atelier else R.drawable.tama_habitat_atelier
    HabitatRoom.BEACH -> if (thumbnail) R.drawable.tama_habitat_thumb_praia else R.drawable.tama_habitat_praia
    HabitatRoom.FALLS -> if (thumbnail) R.drawable.tama_habitat_thumb_cascata else R.drawable.tama_habitat_cascata
    HabitatRoom.LAB -> if (thumbnail) R.drawable.tama_habitat_thumb_laboratorio else R.drawable.tama_habitat_laboratorio
    HabitatRoom.NIGHT -> if (thumbnail) R.drawable.tama_habitat_thumb_noite else R.drawable.tama_habitat_noite
}

@Composable
internal fun HabitatRoomArt(room: HabitatRoom, photo: File?, revision: Int, modifier: Modifier, thumbnail: Boolean = false) {
    val fallback = painterResource(room.drawable(thumbnail))
    if (room == HabitatRoom.PHOTO && photo != null) {
        val context = LocalContext.current
        key(revision) {
            val request = remember(photo, context, revision, thumbnail) {
                ImageRequest.Builder(context).data(photo)
                    .memoryCacheKey("habitat-background:${photo.lastModified()}:$revision:$thumbnail")
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                placeholder = fallback,
                error = fallback,
                contentScale = ContentScale.Crop,
                modifier = modifier,
            )
        }
    } else {
        Image(fallback, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
    }
}

internal fun HabitatMonitor.glow(): Color = when (this) {
    HabitatMonitor.OCEAN -> Color(0xFF67E0EF)
    HabitatMonitor.VIOLET -> Color(0xFFC6A4FF)
    HabitatMonitor.AMBER -> Color(0xFFFFC066)
}

internal fun HabitatRug.swatch(): Color = when (this) {
    HabitatRug.ORIGINAL -> Color(0xFFE7C99D)
    HabitatRug.MINT -> Color(0xFF73BCAA)
    HabitatRug.PLUM -> Color(0xFFB692CE)
}

internal fun PetStage.habitatDrawable(): Int = when (this) {
    PetStage.AWAKENING -> R.drawable.tama_habitat_pet_awakening
    PetStage.DISCOVERY -> R.drawable.tama_habitat_pet_discovery
    PetStage.LEARNING -> R.drawable.tama_habitat_pet_learning
    PetStage.COMPANION -> R.drawable.tama_habitat_pet_companion
    PetStage.EXPLORER -> R.drawable.tama_habitat_pet_explorer
    PetStage.EVOLVED -> R.drawable.tama_habitat_pet_evolved
}

@Composable
private fun HabitatPet(
    state: PetState, mood: AgentMood, pose: PipPose, scene: PipScene, front: Boolean, modifier: Modifier,
) {
    val ownImage by AvatarStore.current.collectAsState()
    val ownEmoji by AvatarStore.emoji.collectAsState()
    val ownClip by OwnClip.current.collectAsState()
    val ownMoods by OwnClip.moods.collectAsState()
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        val custom: (@Composable () -> Unit)? =
            if (ownImage != null || ownEmoji != null || ownClip != null || ownMoods.isNotEmpty()) {
                { PetStageLook(state.progress.stage, mood) }
            } else null
        PipFigure(
            stage = state.progress.stage, pose = pose, bond = state.needs.bond, curiosity = state.curiosity,
            scene = scene, front = front, modifier = Modifier.fillMaxSize(), custom = custom,
        )
        state.outfit.accessory?.let { accessory ->
            val halo = when (state.outfit.backdrop) {
                PetBackdrop.DAWN -> Color(0xFFF5E9FF)
                PetBackdrop.MOSS -> Color(0xFFE6F3D8)
                PetBackdrop.DUSK -> Color(0xFFEEE8FF)
                PetBackdrop.TIDE -> Color(0xFFDCFAFF)
                PetBackdrop.NONE -> Color(0xFFFFF5E0)
            }
            Box(
                Modifier.align(Alignment.BottomEnd).size(30.dp).clip(CircleShape).background(halo),
                contentAlignment = Alignment.Center,
            ) { Text(accessory, fontSize = 16.sp) }
        }
    }
}

@Composable
internal fun HabitatHero(
    state: PetState,
    mood: AgentMood,
    pose: PipPose,
    scene: PipScene,
    appearance: HabitatAppearance,
    photo: File?,
    revision: Int,
    bath: Int,
    expanded: Boolean,
    front: Boolean,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0]
    val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val fraction = state.progress.levelFraction.coerceIn(0f, 1f)
    val next = PetLadder.nextLevelAt(state.progress.level)
    val xp = if (next == null) stringResource(R.string.tama_pet_xp, state.progress.xp)
        else stringResource(R.string.nm_habitat_xp, numbers.format(state.progress.xp), numbers.format(next))
    val room = appearance.visibleRoom(photo != null)
    BoxWithConstraints(modifier.testTag(if (expanded) "habitat_scene_expanded" else "habitat_scene")
        .clip(RoundedCornerShape(24.dp)).background(Color(0xFF1C3B39))) {
        HabitatRoomArt(room, photo, revision, Modifier.matchParentSize())
        HabitatSceneLayers(appearance, room, Modifier.matchParentSize())
        HabitatPet(
            state, mood, pose, scene, front,
            Modifier.align(Alignment.BottomCenter)
                .offset(x = maxWidth * .058f)
                .padding(bottom = maxHeight * .085f)
                .size(minOf(maxHeight * .84f, maxWidth * .43f)),
        )
        if (bath > 0) BathBubbles(bath, Modifier.matchParentSize())
        Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
            0f to Color(0xCD102723), .27f to Color(0x8B102723), .56f to Color.Transparent,
        )))
        Column(
            Modifier.align(Alignment.CenterStart).fillMaxWidth(.4f).padding(start = 15.dp, end = 3.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                state.life.name, color = Color.White, fontWeight = FontWeight.Black,
                fontSize = if (expanded) 26.sp else 21.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(R.string.tama_pet_level, state.progress.level), color = Color(0xFF352300),
                fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(CircleShape).background(Color(0xFFF4C36A)).padding(horizontal = 9.dp, vertical = 3.dp),
            )
            Box(
                Modifier.fillMaxWidth(.9f).height(8.dp).clip(CircleShape).background(Color.White.copy(alpha = .3f))
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) },
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(CircleShape).background(
                    Brush.horizontalGradient(listOf(Color(0xFFD7AAFF), Color(0xFF9855DB))),
                ))
            }
            Text(xp, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(
            onClick = onExpand,
            modifier = Modifier.align(Alignment.TopEnd).padding(7.dp).size(48.dp),
        ) {
            Box(Modifier.size(35.dp).clip(CircleShape).background(Color(0xF5FFFDF6)), contentAlignment = Alignment.Center) {
                Icon(
                    if (expanded) Icons.Outlined.FullscreenExit else Icons.Outlined.Fullscreen,
                    contentDescription = stringResource(if (expanded) R.string.nm_habitat_shrink else R.string.nm_habitat_expand),
                    tint = Color(0xFF152E30), modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun HabitatSceneLayers(appearance: HabitatAppearance, room: HabitatRoom, modifier: Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val shadow = Size(w * .30f, h * .13f)
        val shadowAt = Offset(w * .408f, h * .86f)
        if (appearance.rug != HabitatRug.ORIGINAL) {
            val cloth = appearance.rug.swatch()
            drawOval(Color(0x55492F23), Offset(w * .314f, h * .78f), Size(w * .49f, h * .177f))
            drawOval(cloth, Offset(w * .305f, h * .77f), Size(w * .50f, h * .17f))
            drawOval(Color.White.copy(alpha = .46f), Offset(w * .329f, h * .793f), Size(w * .452f, h * .124f), style = Stroke(width = 1.6.dp.toPx()))
        }
        drawOval(
            Brush.radialGradient(listOf(Color(0x6640220D), Color.Transparent), center = shadowAt + Offset(shadow.width / 2f, shadow.height / 2f), radius = shadow.width / 2f),
            topLeft = shadowAt, size = shadow,
        )
        if (room == HabitatRoom.ATELIER || room == HabitatRoom.LAB) {
            val monitor = Offset(w * .81f, h * .49f)
            drawCircle(Brush.radialGradient(listOf(appearance.monitor.glow().copy(alpha = .44f), Color.Transparent), monitor, h * .36f), radius = h * .36f, center = monitor)
        }
        when (appearance.decoration) {
            HabitatDecoration.NONE -> Unit
            HabitatDecoration.LIGHTS -> repeat(10) { i ->
                val spot = Offset(w * (.08f + i * .092f), h * (.12f + if (i % 2 == 0) .028f else 0f))
                drawCircle(Color(0x28FFCB63), 7.dp.toPx(), spot)
                drawCircle(Color(0xFFFFD88D), 2.4.dp.toPx(), spot)
            }
            HabitatDecoration.LEAVES -> repeat(5) { i ->
                val x = w * (.84f + i * .032f)
                val y = h * (.15f + (i % 3) * .092f)
                drawOval(Color(0xB594CD70), Offset(x, y), Size(w * .059f, h * .086f))
                drawOval(Color(0xD04E994F), Offset(x - w * .032f, y + h * .041f), Size(w * .056f, h * .071f))
            }
        }
    }
}

@Composable
private fun BathBubbles(trigger: Int, modifier: Modifier) {
    val drift = remember { Animatable(1f) }
    LaunchedEffect(trigger) {
        drift.snapTo(0f)
        drift.animateTo(1f, tween(1450))
    }
    Canvas(modifier) {
        val t = drift.value
        val alpha = (1f - t) * .86f
        repeat(10) { i ->
            val x = size.width * (.43f + (i % 5) * .067f)
            val y = size.height * (.79f - i * .026f - t * .50f)
            val radius = (4 + (i * 3) % 11).dp.toPx()
            drawCircle(Color(0xFF9FE9F7).copy(alpha = alpha * .4f), radius, Offset(x, y))
            drawCircle(Color.White.copy(alpha = alpha), radius, Offset(x, y), style = Stroke(width = 1.dp.toPx()))
        }
    }
}
