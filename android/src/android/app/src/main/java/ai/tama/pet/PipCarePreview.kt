// SPDX-License-Identifier: GPL-3.0-or-later
package ai.tama.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.openminis.app.BuildConfig
import io.github.nanomuse.pet.PetStage
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal const val PIP_CARE_FLOOR_PAD = 8f / 320f // The transparent bottom margin in the artwork.

/** Artwork compatibility, not a policy for selecting or persisting a biological age. */
internal fun matchesPipCareArt(stage: PetStage, species: PetWorldSpecies?, growth: PetGrowthStage?): Boolean =
    stage == PetStage.AWAKENING && (species == null || species == PetWorldSpecies.PIP_DRAGON) &&
        (growth == null || growth == PetGrowthStage.HATCHLING)

internal class PipCarePreview(val media: Map<PetClip, PetAnimatedAsset>, val standIn: Bitmap)

private val requiredCareArt = setOf("idle.webp", "eat.webp", "bath.webp", "neutral.webp", "gait.webp", "gait.json", "bath-exit.webp")

/** Only dedicated Test builds have this pack; default Test and Normal keep their existing rig. */
@Composable
internal fun rememberPipCarePreview(context: Context, compatible: Boolean): PipCarePreview? {
    if (!compatible || !(BuildConfig.TAMA_HABITAT_CARE_PREVIEW || BuildConfig.TAMA_POCO_EVALUATION)) return null
    val assets = context.assets
    val preview by produceState<PipCarePreview?>(null, assets) {
        value = withContext(Dispatchers.IO) {
            val root = "pet/pip-care"
            try {
                if (!assets.list(root)?.toSet().orEmpty().containsAll(requiredCareArt)) {
                    return@withContext null
                }
                val poster = assets.open("$root/neutral.webp").use { BitmapFactory.decodeStream(it) }
                    ?.takeIf { it.width == 320 && it.height == 320 && it.hasAlpha() }
                    ?: return@withContext null
                val idle = PetAnimatedAsset(assets, "$root/idle.webp", 6_300L)
                PipCarePreview(mapOf(
                    PetClip.IDLE to idle,
                    PetClip.SIT to idle,
                    PetClip.EAT to PetAnimatedAsset(assets, "$root/eat.webp", 5_830L),
                    PetClip.BATH to PetAnimatedAsset(assets, "$root/bath.webp", PipBathExit.BODY_MS, bathExit = true),
                ), poster)
            } catch (_: IOException) {
                null // The normal Habitat rig stays available if the optional pack is missing.
            }
        }
    }
    return preview
}
