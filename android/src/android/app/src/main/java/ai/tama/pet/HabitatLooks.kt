package ai.tama.pet

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import io.github.nanomuse.pet.PetStage

internal fun HabitatLook.preview(stage: PetStage): Int = when (this) {
    HabitatLook.CURRENT -> R.drawable.nm_avatar_idle
    HabitatLook.PIP -> stage.habitatDrawable()
    HabitatLook.MOSS -> R.drawable.nm_preset_moss_courier
    HabitatLook.TIDE -> R.drawable.nm_preset_tide_tinker
    HabitatLook.DUSK -> R.drawable.nm_preset_dusk_moth
    HabitatLook.COPPER -> R.drawable.nm_preset_copper_acorn
}

private fun HabitatLook.label(): Int = when (this) {
    HabitatLook.CURRENT -> R.string.nm_habitat_follow_profile
    HabitatLook.PIP -> R.string.nm_habitat_original_pip
    HabitatLook.MOSS -> R.string.nm_avatar_preset_moss_name
    HabitatLook.TIDE -> R.string.nm_avatar_preset_tide_name
    HabitatLook.DUSK -> R.string.nm_avatar_preset_dusk_name
    HabitatLook.COPPER -> R.string.nm_avatar_preset_copper_name
}

/** No adoption, sync, generation, or deletes. Select only the room's presentation. */
@Composable
internal fun HabitatLooks(stage: PetStage, selected: HabitatLook, onSelect: (HabitatLook) -> Unit) {
    val palette = habitatPalette
    Text(stringResource(R.string.nm_habitat_looks_hint), color = palette.muted, fontSize = 13.sp, lineHeight = 18.sp)
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val columns = if (maxWidth < 350.dp || LocalDensity.current.fontScale > 1.25f) 2 else 3
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in HabitatLook.entries.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (look in row) {
                        val active = look == selected
                        Surface(
                            modifier = Modifier.weight(1f).selectable(active, role = Role.RadioButton, onClick = { onSelect(look) }),
                            shape = RoundedCornerShape(16.dp), color = if (active) palette.wash else palette.card,
                            border = BorderStroke(if (active) 2.dp else 1.dp, if (active) palette.accent else palette.line),
                        ) {
                            Column(Modifier.padding(7.dp)) {
                                Image(
                                    painterResource(look.preview(stage)), contentDescription = null,
                                    contentScale = if (look == HabitatLook.PIP) ContentScale.Fit else ContentScale.Crop,
                                    modifier = Modifier.fillMaxWidth().aspectRatio(1.25f),
                                )
                                Text(stringResource(look.label()), Modifier.padding(3.dp), color = palette.ink,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, fontSize = 12.sp, lineHeight = 15.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
