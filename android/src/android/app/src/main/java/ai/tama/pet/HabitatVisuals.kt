package ai.tama.pet

import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.FullscreenExit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.onClick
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
    state: PetState, mood: AgentMood, pose: PipPose, scene: PipScene, front: Boolean,
    look: HabitatLook, pip: Boolean, floor: HabitatFloor, projection: PipProjection, modifier: Modifier,
    clips: PetClipSession?,
) {
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        if (pip) {
            PipFigure(state.progress.stage, pose, state.needs, PetWorldReactions.curiosity(state.curiosity, state.world?.trait),
                floor, projection, scene, front, Modifier.fillMaxSize(), clips = clips)
        } else if (look == HabitatLook.CURRENT) {
            // The profile keeps its existing pose/clip player. Do not apply the Pip rig to it.
            PipFigure(
                state.progress.stage, pose, state.needs, state.curiosity, floor, projection, scene, front,
                Modifier.fillMaxSize(), custom = { PetStageLook(state.progress.stage, mood) },
            )
        } else {
            Image(
                painterResource(look.preview(state.progress.stage)),
                contentDescription = stringResource(R.string.tama_pet_face_description),
                modifier = Modifier.fillMaxSize(.81f).clip(CircleShape), contentScale = ContentScale.Crop,
            )
        }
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
internal fun showsPip(look: HabitatLook): Boolean {
    if (look != HabitatLook.CURRENT) return look == HabitatLook.PIP
    val ownImage by AvatarStore.current.collectAsState()
    val ownEmoji by AvatarStore.emoji.collectAsState()
    val ownClip by OwnClip.current.collectAsState()
    val ownMoods by OwnClip.moods.collectAsState()
    return ownImage == null && ownEmoji == null && ownClip == null && ownMoods.isEmpty()
}

/** A separate strip above the room. Neither long labels nor the level can hide Pip's face. */
@Composable
internal fun HabitatSceneSummary(state: PetState, modifier: Modifier = Modifier) {
    val palette = habitatPalette
    val configuration = LocalConfiguration.current
    val locale = configuration.locales[0]
    val numbers = remember(locale) { NumberFormat.getIntegerInstance(locale) }
    val fraction = state.progress.levelFraction.coerceIn(0f, 1f)
    val next = PetLadder.nextLevelAt(state.progress.level)
    val xp = if (next == null) stringResource(R.string.tama_pet_xp, state.progress.xp)
        else stringResource(R.string.nm_habitat_xp, numbers.format(state.progress.xp), numbers.format(next))
    Surface(
        modifier = modifier, shape = RoundedCornerShape(16.dp), color = palette.card,
        border = BorderStroke(1.dp, palette.line),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(state.life.name, color = palette.ink, fontWeight = FontWeight.Black,
                    fontSize = 14.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.tama_pet_level, state.progress.level), color = palette.accent,
                    fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(xp, color = palette.muted, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold)
                Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(palette.wash)
                    .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f) },
                ) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(CircleShape).background(habitatTeal))
                }
            }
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
    clips: PetClipSession? = null,
) {
    val room = appearance.visibleRoom(photo != null)
    val floor = HabitatFloor.forRoom(room)
    val pip = showsPip(appearance.look)
    val invite = stringResource(R.string.nm_habitat_invite)
    val preview = clips?.standIn != null
    val walking = preview && scene.previewWalking
    fun visit(x: Float, y: Float): Boolean = if (preview && clips != null) scene.invitePreview(x, y, clips.controller)
        else scene.invite(x, y)
    val floorGesture = if (pip && (clips == null || preview) && front && pose.resting && !pose.tired) Modifier.pointerInput(scene, floor, clips) {
        detectTapGestures { point ->
            val w = size.width.coerceAtLeast(1).toFloat()
            val h = size.height.coerceAtLeast(1).toFloat()
            val x = point.x / w
            val y = point.y / h
            when {
                y >= .76f -> visit(x, y)
                floor.hitsLandmark(x, y, w / h) -> visit(floor.landmark, floor.back)
            }
        }
    }.semantics {
        onClick(invite) { visit(floor.landmark, floor.back) }
    } else Modifier
    BoxWithConstraints(modifier.testTag(if (expanded) "habitat_scene_expanded" else "habitat_scene")
        .clip(RoundedCornerShape(24.dp)).background(Color(0xFF1C3B39)).then(floorGesture)) {
        val actorSize = if (pip) minOf(maxHeight * .71f, maxWidth * .39f)
            else minOf(maxHeight * .84f, maxWidth * .43f)
        val density = LocalDensity.current
        val roomWidth = with(density) { maxWidth.toPx() }
        val roomHeight = with(density) { maxHeight.toPx() }
        val actorWidth = with(density) { if (pip) actorSize.roundToPx().toFloat() else actorSize.toPx() }
        val projection = remember(roomWidth, roomHeight, actorWidth) { PipProjection(roomWidth, roomHeight, actorWidth) }
        HabitatRoomArt(room, photo, revision, Modifier.matchParentSize())
        HabitatSceneLayers(appearance, room, Modifier.matchParentSize())
        if (clips == null || clips.standIn != null) {
            HabitatContact(scene, pip, front, actorWidth, Modifier.matchParentSize(), articulated = clips == null || walking)
        }
        HabitatPet(
            state, mood, pose, scene, front, appearance.look, pip, floor, projection,
            Modifier.align(Alignment.BottomCenter).size(actorSize).graphicsLayer {
                val location = if (pip) scene.blocking(observe = front) else null
                transformOrigin = TransformOrigin(.5f, 1f)
                scaleX = location?.scale ?: 1f
                scaleY = scaleX
                translationX = roomWidth * ((location?.x ?: .558f) - .5f)
                translationY = roomHeight * ((location?.y ?: .915f) - 1f)
                if (preview && !scene.previewWalking) translationY += actorWidth * scaleY * PIP_CARE_FLOOR_PAD
            },
            clips,
        )
        if (clips == null && !expanded && bath > 0) BathBubbles(bath, front && pose.resting, scene, pip, actorWidth, Modifier.matchParentSize())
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
        if (appearance.rug != HabitatRug.ORIGINAL) {
            val cloth = appearance.rug.swatch()
            drawOval(Color(0x55492F23), Offset(w * .314f, h * .78f), Size(w * .49f, h * .177f))
            drawOval(cloth, Offset(w * .305f, h * .77f), Size(w * .50f, h * .17f))
            drawOval(Color.White.copy(alpha = .46f), Offset(w * .329f, h * .793f), Size(w * .452f, h * .124f), style = Stroke(width = 1.6.dp.toPx()))
        }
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

/** Body occlusion plus individual sole shadows on the same projected plane as the rig. */
@Composable
private fun HabitatContact(
    scene: PipScene, pip: Boolean, front: Boolean, actorWidth: Float, modifier: Modifier, articulated: Boolean,
) {
    val soft = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(0f, 0f, 1f, intArrayOf(0xB023291B.toInt(), 0x70242919, 0x0023291B),
                floatArrayOf(0f, .53f, 1f), Shader.TileMode.CLAMP)
        }
    }
    val ring = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE } }
    Canvas(modifier) {
        val block = if (!pip) null else if (articulated) scene.contact(observe = front) else scene.blocking()
        val air = if (pip && front && articulated) scene.lift().coerceIn(0f, .12f) else 0f
        val x = size.width * (block?.x ?: .56f)
        val y = size.height * (block?.y ?: .92f)
        val radius = actorWidth * (.31f - air * .72f) * (block?.scale ?: 1f)
        drawIntoCanvas { draw ->
            val canvas = draw.nativeCanvas
            val saved = canvas.save()
            canvas.translate(x, y - actorWidth * .012f)
            canvas.scale(radius.coerceAtLeast(1f), (radius * .19f).coerceAtLeast(1f))
            soft.alpha = ((if (pip) 161f else 218f) * (1f - air * 4f)).toInt()
            canvas.drawCircle(0f, 0f, 1f, soft)
            canvas.restoreToCount(saved)
            if (block != null && articulated) {
                val projected = actorWidth * block.scale
                val walker = scene.walker()
                if (walker != null) for (i in walker.plants.indices) {
                    val lifted = (walker.lift(i) + air).coerceIn(0f, .14f)
                    val footRadius = projected * (scene.pawWidth(i) * .44f + lifted * .28f)
                    val shadow = canvas.save()
                    canvas.translate(x + walker.x(i) * projected, y + walker.y(i) * projected - .008f * projected)
                    canvas.scale(footRadius, footRadius * .30f)
                    soft.alpha = (204f * (1f - lifted * 6.3f)).toInt()
                    canvas.drawCircle(0f, 0f, 1f, soft)
                    canvas.restoreToCount(shadow)
                }
            }
            if (front && articulated && block != null && block.cueOpacity > .02f) {
                val cx = block.cueX * size.width
                val cy = block.cueY * size.height
                val rx = actorWidth * (.10f + .17f * (1f - block.cueOpacity))
                ring.color = when (block.cue) {
                    HabitatCue.PLACE -> 0xFFE5FFF3.toInt()
                    HabitatCue.TOUCH -> 0xFFFFE4AB.toInt()
                    HabitatCue.CARESS -> 0xFFFFC790.toInt()
                }
                ring.alpha = (215f * block.cueOpacity).toInt()
                ring.strokeWidth = 1.5.dp.toPx()
                canvas.drawOval(cx - rx, cy - rx * .28f, cx + rx, cy + rx * .28f, ring)
                if (block.cue == HabitatCue.CARESS) {
                    ring.alpha /= 2
                    canvas.drawOval(cx - rx * 1.42f, cy - rx * .42f, cx + rx * 1.42f, cy + rx * .42f, ring)
                }
            }
        }
    }
}

@Composable
private fun BathBubbles(trigger: Int, front: Boolean, scene: PipScene, pip: Boolean, actorWidth: Float, modifier: Modifier) {
    val drift = remember { Animatable(1f) }
    var handled by remember { mutableIntStateOf(0) }
    LaunchedEffect(trigger, front) {
        if (!front) {
            handled = trigger
            drift.snapTo(1f)
        } else if (handled != trigger) {
            handled = trigger
            drift.snapTo(0f)
            drift.animateTo(1f, tween(1450))
        }
    }
    Canvas(modifier) {
        val t = drift.value
        if (!front || t >= 1f) return@Canvas
        val block = if (pip) scene.blocking() else null
        val baseX = (block?.x ?: .558f) * size.width
        val baseY = (block?.y ?: .915f) * size.height
        val alpha = (1f - t) * .86f
        repeat(10) { i ->
            val x = baseX + actorWidth * ((i % 5) - 2) * .18f
            val y = baseY - actorWidth * (.18f + i * .041f + t * .52f)
            val radius = (4 + (i * 3) % 11).dp.toPx()
            drawCircle(Color(0xFF9FE9F7).copy(alpha = alpha * .4f), radius, Offset(x, y))
            drawCircle(Color.White.copy(alpha = alpha), radius, Offset(x, y), style = Stroke(width = 1.dp.toPx()))
        }
    }
}
