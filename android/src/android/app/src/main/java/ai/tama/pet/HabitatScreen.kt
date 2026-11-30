package ai.tama.pet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Chair
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Pets
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Shower
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.Upgrade
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.openminis.app.R
import io.github.nanomuse.pet.LevelCard
import io.github.nanomuse.pet.NeedsCard
import io.github.nanomuse.pet.PetActivitiesCard
import io.github.nanomuse.pet.PetArchiveCard
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetFeedingNotice
import io.github.nanomuse.pet.PetGamesCard
import io.github.nanomuse.pet.PetLifeRules
import io.github.nanomuse.pet.PetLive
import io.github.nanomuse.pet.PetMemorial
import io.github.nanomuse.pet.PetMissionsCard
import io.github.nanomuse.pet.PetState
import io.github.nanomuse.pet.PetStore
import io.github.nanomuse.pet.PetStreak
import io.github.nanomuse.pet.WardrobeRow
import io.github.nanomuse.ui.avatar.AgentMood
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class HabitatPanel(val title: Int) {
    STATUS(R.string.nm_habitat_status),
    EVOLUTION(R.string.nm_habitat_evolution),
    APPS(R.string.nm_habitat_apps),
    ARCHIVES(R.string.nm_pet_archives),
    WARDROBE(R.string.tama_pet_wardrobe),
    LOOKS(R.string.nm_habitat_ready_looks),
    THEME(R.string.nm_habitat_computer_theme),
    FURNITURE(R.string.nm_habitat_desk),
}

private enum class HabitatCare(val title: Int, val icon: ImageVector, val tint: Color, val wash: Color) {
    FEED(R.string.tama_pet_action_feed, Icons.Outlined.Restaurant, Color(0xFF985626), Color(0xFFFFE9BD)),
    BATH(R.string.nm_habitat_hygiene, Icons.Outlined.Shower, Color(0xFF067396), Color(0xFFDDF5FD)),
    PLAY(R.string.tama_pet_action_play, Icons.Outlined.SportsEsports, Color(0xFF3D526F), Color(0xFFE7EDF7)),
    REST(R.string.tama_pet_action_rest, Icons.Outlined.Bedtime, Color(0xFF7340A0), Color(0xFFF0E3FF)),
    EVOLVE(R.string.nm_habitat_evolve, Icons.Outlined.Upgrade, Color(0xFF8E5607), Color(0xFFFFE9AE)),
}

internal enum class PipIncubationBeat { WAITING, NOTICE, READY, HATCHING }

internal typealias PipIncubationActor = @Composable (poster: @Composable () -> Unit) -> Unit

// The preview supplies its source art and controls only in instrumentation, not the installed Test UI.
internal val LocalPipIncubation = staticCompositionLocalOf<
    (@Composable (PipIncubationBeat, () -> Unit, () -> Unit, PipIncubationActor?) -> Unit)?
> { null }

@Composable
private fun HabitatEggActor(
    egg: PetClipSession,
    beat: PipIncubationBeat,
    front: Boolean,
    finished: () -> Unit,
    poster: @Composable () -> Unit,
) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    var visible by remember(egg) { mutableStateOf(false) }
    PetClipActor(
        egg, PetClip.EGG_IDLE,
        active = visible && front && lifecycle.isAtLeast(Lifecycle.State.RESUMED),
        vary = beat == PipIncubationBeat.WAITING || beat == PipIncubationBeat.NOTICE,
        modifier = Modifier.fillMaxSize().onGloballyPositioned {
            val bounds = it.boundsInWindow()
            visible = bounds.width > 1f && bounds.height > 1f
        },
        onHatchFinished = finished, poster = poster,
    )
}

/** Bespoke presentation in Android Test; the caller owns the existing life and visibility loop. */
@Composable
internal fun HabitatScreen(
    state: PetState,
    now: Long,
    presence: PetLive.Presence,
    mood: AgentMood,
    moodLabel: Int,
    scene: PipScene,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val palette = habitatPalette
    var appearance by remember(app) { mutableStateOf(HabitatPreferences.read(app)) }
    val photoFile = remember(app) { HabitatPreferences.photo(app) }
    var hasPhoto by remember(photoFile) { mutableStateOf(photoFile.isFile) }
    var revision by remember { mutableIntStateOf(0) }
    var importing by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(HabitatTab.ROOM) }
    var panel by rememberSaveable(state.life.generation) { mutableStateOf<HabitatPanel?>(null) }
    var expanded by rememberSaveable(state.life.generation) { mutableStateOf(false) }
    var bath by remember(state.life.generation) { mutableIntStateOf(0) }
    val pose = PipPose.from(state.needs, state.aloneHours, presence)
    val photo = photoFile.takeIf { hasPhoto }
    val pip = showsPip(appearance.look)
    val sceneRatio = if (LocalDensity.current.fontScale > 1.25f) 1.52f else 1.86f
    val timing = PetStore.rehearsal(context)?.worldTiming
    val incubation = if (timing != null) LocalPipIncubation.current else null
    val creature = state.world
    var playingBirth by remember(creature?.id) { mutableStateOf(false) }
    val showCare = state.allowsCare && !playingBirth
    val catalog = LocalPipClipLibrary.current
    val canUseClips = pip && showCare && nativePetAnimationAvailable()
    val preview = rememberPipCarePreview(app, canUseClips && catalog == null &&
        matchesPipCareArt(state.progress.stage, creature?.species, creature?.stage))
    val fixtureMedia = if (canUseClips) creature?.stage?.let {
        catalog?.get(PetClipCatalogKey(creature.species, it))
    } else null
    val clips = remember(state.life.generation, creature?.id, creature?.stage, fixtureMedia, preview) {
        preview?.let { PetClipSession(it.media, it.standIn) } ?: fixtureMedia?.takeIf { it.isNotEmpty() }?.let { PetClipSession(it) }
    }
    // The same egg session stays mounted across the committed EGG -> HATCHLING transition.
    val eggMedia = if (incubation != null && nativePetAnimationAvailable()) creature?.let {
        catalog?.get(PetClipCatalogKey(it.species, PetGrowthStage.EGG))
    } else null
    val eggClips = remember(creature?.id, eggMedia) {
        eggMedia?.takeIf { PetClip.EGG_IDLE in it && PetClip.EGG_HATCH in it }?.let { PetClipSession(it) }
    }
    val feedingMs = timing?.deathAt(state.life.lastFedAt)?.let { (it - now).coerceAtLeast(0) }

    fun save(next: HabitatAppearance) {
        HabitatPreferences.write(app, next)
        appearance = next
    }

    fun feedback(label: Int) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(context.getString(label))
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && !importing) {
            importing = true
            scope.launch {
                try {
                    if (withContext(Dispatchers.IO) { HabitatPreferences.importPhoto(app, uri) }) {
                        hasPhoto = true
                        ++revision
                        if (!PetStore.state.value.life.grieving) save(appearance.copy(room = HabitatRoom.PHOTO))
                    } else {
                        feedback(R.string.nm_habitat_photo_error)
                    }
                } finally {
                    importing = false
                }
            }
        }
    }

    fun offerClip(clip: PetClip) {
        val session = clips ?: return
        if (session.standIn != null) scene.offerPreviewCare(clip, session.controller) else session.controller.offer(clip)
    }

    fun care(action: PetCareAction) {
        val receipt = PetStore.performCare(context, action, expectedGeneration = state.life.generation)
        if (receipt.accepted) {
            offerClip(when (action) {
                PetCareAction.FEED -> PetClip.EAT
                PetCareAction.REST -> PetClip.SIT
                PetCareAction.PLAY -> PetClip.PLAY
            })
            feedback(R.string.nm_habitat_care_done)
        }
    }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(palette.sky, palette.card, palette.ground)))) {
        HabitatHeaderArt(Modifier.fillMaxWidth().height(154.dp).align(Alignment.TopCenter))
        Scaffold(containerColor = Color.Transparent, snackbarHost = { SnackbarHost(snackbar) }) { insets ->
            Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 650.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 22.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HabitatHeader(onBack, showCare, state.archives.isNotEmpty()) { panel = it }
                    HabitatTitle(onLooks = { panel = HabitatPanel.LOOKS }, showLooks = showCare)
                    if (state.life.grieving) {
                        PetMemorial(state.life, now, state.life.deathAt?.let { timing?.memorialEndsAt(it) })
                    } else if (!showCare) {
                        if (incubation != null && creature != null) {
                            val beat = when {
                                playingBirth -> PipIncubationBeat.HATCHING
                                creature.readyToHatch(now) -> PipIncubationBeat.READY
                                creature.awaitingBirthNotice(now) -> PipIncubationBeat.NOTICE
                                else -> PipIncubationBeat.WAITING
                            }
                            Box(Modifier.fillMaxWidth().aspectRatio(sceneRatio).clip(RoundedCornerShape(24.dp))) {
                                HabitatRoomArt(appearance.visibleRoom(hasPhoto), photo, revision, Modifier.matchParentSize())
                                val actor: PipIncubationActor? = if (eggClips == null) null else { poster ->
                                    HabitatEggActor(eggClips, beat, panel == null, { playingBirth = false }, poster)
                                }
                                incubation(beat, {
                                    // Persist the birth first, even if motion is disabled or the decoder fails.
                                    if (beat == PipIncubationBeat.READY && PetStore.hatch(context, creature.id)) {
                                        playingBirth = eggClips?.controller?.afterHatchCommitted() ?: true
                                    }
                                }, { playingBirth = false }, actor)
                            }
                            PetArchiveCard(state.archives)
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            HabitatSceneSummary(state, Modifier.fillMaxWidth())
                            HabitatHero(
                                state, mood, pose, scene, appearance, photo, revision, bath,
                                expanded = false, front = !expanded && panel == null, clips = clips,
                                onExpand = { expanded = true }, modifier = Modifier.fillMaxWidth().aspectRatio(sceneRatio),
                            )
                        }
                        if (pip && clips == null) Text(
                            stringResource(R.string.nm_habitat_room_gesture), fontSize = 11.sp,
                            color = palette.muted, lineHeight = 14.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                        )
                        HabitatCareRow { action ->
                            when (action) {
                                HabitatCare.FEED -> care(PetCareAction.FEED)
                                HabitatCare.BATH -> if (!pose.resting) {
                                    feedback(R.string.nm_habitat_bath_unavailable)
                                } else when (PetStore.wash(context, state.life.generation)) {
                                    PetStore.BathResult.WASHED -> {
                                        if (clips != null) offerClip(PetClip.BATH) else {
                                            scene.bathe()
                                            ++bath
                                        }
                                        feedback(R.string.nm_habitat_bath_done)
                                    }
                                    PetStore.BathResult.ALREADY_CLEAN -> feedback(R.string.nm_habitat_bath_already_clean)
                                    PetStore.BathResult.UNAVAILABLE -> feedback(R.string.nm_habitat_bath_unavailable)
                                    PetStore.BathResult.SAVE_FAILED -> feedback(R.string.nm_habitat_bath_save_failed)
                                }
                                HabitatCare.PLAY -> care(PetCareAction.PLAY)
                                HabitatCare.REST -> care(PetCareAction.REST)
                                HabitatCare.EVOLVE -> panel = HabitatPanel.EVOLUTION
                            }
                        }
                        HabitatStatus(feedingMs ?: PetLifeRules.untilDeath(state.life, now), moodLabel) { panel = HabitatPanel.STATUS }
                        HabitatTabs(tab) { tab = it }
                        when (tab) {
                            HabitatTab.ROOM -> HabitatRoomSettings(
                                room = appearance.visibleRoom(hasPhoto), photo = photo, revision = revision, importing = importing,
                                onRoom = { save(appearance.copy(room = it)) },
                                onChoose = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                onRestore = { save(appearance.restoreRoom()) },
                            )
                            HabitatTab.FURNITURE -> HabitatCard {
                                HabitatHeading(Icons.Outlined.Chair, R.string.nm_habitat_rug, R.string.nm_habitat_rug_hint)
                                HabitatRugChoices(appearance.rug) { save(appearance.copy(rug = it)) }
                            }
                            HabitatTab.EQUIPMENT -> HabitatCard {
                                HabitatHeading(Icons.Outlined.DesktopWindows, R.string.nm_habitat_computer_theme, R.string.nm_habitat_computer_hint)
                                HabitatMonitorChoices(appearance.monitor) { save(appearance.copy(monitor = it)) }
                            }
                            HabitatTab.DECOR -> HabitatCard {
                                HabitatHeading(Icons.Outlined.AutoAwesome, R.string.nm_habitat_decor, R.string.nm_habitat_decor_hint)
                                HabitatDecorChoices(appearance.decoration) { save(appearance.copy(decoration = it)) }
                                HabitatAction(R.string.tama_pet_wardrobe, Icons.Outlined.Pets, { panel = HabitatPanel.WARDROBE }, Modifier.fillMaxWidth(), arrow = true)
                            }
                        }
                        HabitatWorkspaceCard(
                            theme = appearance.monitor,
                            onTheme = { panel = HabitatPanel.THEME },
                            onApps = { panel = HabitatPanel.APPS },
                            onFurniture = { panel = HabitatPanel.FURNITURE },
                        )
                    }
                }
            }
        }
    }

    // A transition into the memorial immediately removes all care and customization controls.
    if (showCare) {
        if (expanded) {
            Dialog(onDismissRequest = { expanded = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                BoxWithConstraints(Modifier.widthIn(max = 940.dp).padding(8.dp)) {
                    val ratio = if (maxWidth > maxHeight) 2.34f else 1.56f
                    val summarySpace = if (LocalDensity.current.fontScale > 1.25f) 100.dp else 62.dp
                    val width = minOf(maxWidth, (maxHeight - summarySpace).coerceAtLeast(1.dp) * ratio)
                    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HabitatSceneSummary(state, Modifier.fillMaxWidth())
                        HabitatHero(
                            state, mood, pose, scene, appearance, photo, revision, bath,
                            expanded = true, front = panel == null, clips = clips,
                            onExpand = { expanded = false }, modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
                        )
                    }
                }
            }
        }
        panel?.let { selected ->
            HabitatDetails(selected.title, { panel = null }) {
                when (selected) {
                    HabitatPanel.STATUS -> {
                        PetFeedingNotice(state.life, now, remainingMs = feedingMs)
                        NeedsCard(state.needs)
                        state.world?.let { creature ->
                            HabitatPetDetails(state.life.name, creature, now) { name ->
                                PetStore.rename(context, creature.id, name)
                            }
                        }
                        val today = PetStreak.dayOf(now)
                        val days = PetStreak.shownOn(state.streak, today)
                        Text(stringResource(R.string.tama_pet_days_known, state.memory.daysKnown(today)), color = palette.muted, fontSize = 13.sp)
                        if (days > 0) Text(pluralStringResource(R.plurals.tama_pet_streak, days, days), color = palette.muted, fontSize = 13.sp)
                    }
                    HabitatPanel.EVOLUTION -> {
                        LevelCard(state.progress)
                        PetMissionsCard(state.daily)
                        Text(stringResource(R.string.nm_pet_xp_rules), color = palette.muted, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                    HabitatPanel.APPS -> {
                        PetActivitiesCard(state)
                        PetGamesCard(state.life.generation)
                    }
                    HabitatPanel.ARCHIVES -> PetArchiveCard(state.archives)
                    HabitatPanel.WARDROBE -> WardrobeRow(state) { PetStore.wear(context, it, expectedGeneration = state.life.generation) }
                    HabitatPanel.LOOKS -> HabitatLooks(state.progress.stage, appearance.look) {
                        save(appearance.copy(look = it))
                        panel = null
                    }
                    HabitatPanel.THEME -> {
                        Text(stringResource(R.string.nm_habitat_computer_hint), color = palette.muted, fontSize = 13.sp)
                        HabitatMonitorChoices(appearance.monitor) { save(appearance.copy(monitor = it)) }
                    }
                    HabitatPanel.FURNITURE -> {
                        HabitatHeading(Icons.Outlined.Chair, R.string.nm_habitat_rug, R.string.nm_habitat_rug_hint)
                        HabitatRugChoices(appearance.rug) { save(appearance.copy(rug = it)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun HabitatHeader(onBack: () -> Unit, showMenu: Boolean, showArchives: Boolean, onPanel: (HabitatPanel) -> Unit) {
    val palette = habitatPalette
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().heightIn(min = 59.dp)) {
        Surface(shape = CircleShape, color = palette.card, shadowElevation = 3.dp, modifier = Modifier.align(Alignment.CenterStart)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.nm_back), tint = palette.ink) }
        }
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(palette.card.copy(alpha = .65f)), contentAlignment = Alignment.Center) {
                Image(painterResource(R.drawable.tama_habitat_pet_awakening), contentDescription = null, modifier = Modifier.size(32.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("TAMA AI", fontSize = 16.sp, fontWeight = FontWeight.Black, color = palette.ink)
                Icon(Icons.Outlined.Pets, contentDescription = null, tint = Color(0xFFA56623), modifier = Modifier.size(16.dp))
            }
        }
        if (showMenu) {
            Box(Modifier.align(Alignment.CenterEnd)) {
                Surface(shape = CircleShape, color = palette.card, shadowElevation = 3.dp) {
                    IconButton(onClick = { open = true }) { Icon(Icons.Outlined.MoreHoriz, stringResource(R.string.nm_more), tint = palette.ink) }
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    val entries = listOf(HabitatPanel.STATUS, HabitatPanel.EVOLUTION, HabitatPanel.APPS, HabitatPanel.ARCHIVES)
                    entries.filter { it != HabitatPanel.ARCHIVES || showArchives }.forEach {
                        DropdownMenuItem(text = { Text(stringResource(it.title)) }, onClick = { open = false; onPanel(it) })
                    }
                }
            }
        }
    }
}

@Composable
private fun HabitatTitle(onLooks: () -> Unit, showLooks: Boolean) {
    val palette = habitatPalette
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(45.dp).clip(RoundedCornerShape(14.dp)).background(palette.wash), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.Home, contentDescription = null, tint = palette.accent, modifier = Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.nm_habitat_title), fontWeight = FontWeight.Black, fontSize = 27.sp, lineHeight = 30.sp, color = palette.ink)
            Text(stringResource(R.string.nm_habitat_intro), color = palette.muted, fontSize = 12.sp, lineHeight = 15.sp)
        }
        if (showLooks) TextButton(onClick = onLooks) {
            Text(stringResource(R.string.nm_avatar_title), color = palette.accent, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HabitatHeaderArt(modifier: Modifier) {
    val accent = habitatPalette.accent
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        listOf(.80f to .54f, .48f to .44f, .24f to .34f).forEachIndexed { i, (opacity, end) ->
            val shape = Path().apply {
                moveTo(0f, 0f)
                lineTo(w * end, 0f)
                cubicTo(w * end * .82f, h * .53f, w * .16f, h * (.44f + .13f * i), 0f, h * (.53f + .12f * i))
                close()
            }
            drawPath(shape, accent.copy(alpha = opacity))
        }
        repeat(4) { i ->
            val x = w * (.93f + .021f * i)
            val y = h * (.65f + .075f * i)
            val leaf = Path().apply {
                moveTo(x, y)
                quadraticTo(x - 17.dp.toPx(), y - 17.dp.toPx(), x - 27.dp.toPx(), y - 6.dp.toPx())
                quadraticTo(x - 19.dp.toPx(), y + 9.dp.toPx(), x, y)
                close()
            }
            drawPath(leaf, Color(0xFF77A656).copy(alpha = .43f + i * .08f))
        }
    }
}

@Composable
private fun HabitatCareRow(onCare: (HabitatCare) -> Unit) {
    val palette = habitatPalette
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 316.dp || LocalDensity.current.fontScale > 1.22f) 3 else 5
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            HabitatCare.entries.chunked(columns).forEach { group ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    group.forEach { action ->
                        Surface(
                            onClick = { onCare(action) }, modifier = Modifier.weight(1f), color = palette.card,
                            shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, palette.line), shadowElevation = 2.dp,
                        ) {
                            Column(
                                Modifier.heightIn(min = 67.dp).padding(horizontal = 2.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(action.wash), contentAlignment = Alignment.Center) {
                                    Icon(action.icon, contentDescription = null, tint = action.tint, modifier = Modifier.size(21.dp))
                                }
                                Text(stringResource(action.title), color = palette.ink, fontWeight = FontWeight.Bold,
                                    fontSize = 10.5.sp, lineHeight = 13.sp, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun HabitatPetDetails(name: String, creature: PetWorldCreature, now: Long, rename: (String) -> Boolean) {
    var edit by rememberSaveable(creature.id, name) { mutableStateOf(name) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val percent = remember(locale) { java.text.NumberFormat.getPercentInstance(locale) }
    val hygiene = creature.cleanliness(now)
    Text("${stringResource(R.string.nm_habitat_hygiene)} · ${percent.format(hygiene / 100.0)}")
    OutlinedTextField(
        value = edit, onValueChange = { if (it.length <= 64) edit = it },
        modifier = Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(stringResource(R.string.nm_profile_edit_name)) },
    )
    TextButton(
        onClick = { if (rename(edit)) edit = edit.trim() },
        enabled = PetWorldLifecycle.validName(edit)?.let { it != name } == true,
    ) { Text(stringResource(R.string.nm_save)) }
}

@Composable
private fun HabitatStatus(remaining: Long, moodLabel: Int, onClick: () -> Unit) {
    val palette = habitatPalette
    val hours = (remaining / 3_600_000L + if (remaining % 3_600_000L > 0) 1 else 0).coerceAtMost(72L)
    Surface(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(13.dp),
        color = palette.wash, contentColor = palette.accent, border = BorderStroke(1.dp, palette.line)) {
        Row(Modifier.heightIn(min = 42.dp).padding(horizontal = 9.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(stringResource(moodLabel), fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.nm_pet_feed_remaining, hours), fontSize = 10.sp, lineHeight = 13.sp,
                color = palette.ink, textAlign = TextAlign.End, modifier = Modifier.weight(1.18f))
        }
    }
}

@Composable
private fun HabitatDetails(title: Int, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val palette = habitatPalette
    val context = LocalContext.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                modifier = Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(16.dp).heightIn(max = maxHeight * .82f),
                shape = RoundedCornerShape(24.dp), color = palette.card, contentColor = palette.ink,
                border = BorderStroke(1.dp, palette.line), shadowElevation = 4.dp,
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(title), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                        IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, stringResource(R.string.nm_back), tint = palette.ink) }
                    }
                    CompositionLocalProvider(LocalContext provides context) { content() }
                }
            }
        }
    }
}
