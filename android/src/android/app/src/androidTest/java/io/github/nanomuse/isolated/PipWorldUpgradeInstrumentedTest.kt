package io.github.nanomuse.isolated

import ai.tama.pet.HabitatAppearance
import ai.tama.pet.HabitatLook
import ai.tama.pet.HabitatPreferences
import ai.tama.pet.HabitatRoom
import ai.tama.pet.HabitatRug
import android.content.Context
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.MinisApp
import com.openminis.app.agent.SoulFile
import com.openminis.app.agent.SoulMetadata
import com.openminis.app.agent.SoulStore
import io.github.nanomuse.pet.PetDecay
import io.github.nanomuse.pet.PetLadder
import io.github.nanomuse.pet.PetStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** One fresh, fenced guest. Both methods deliberately use APIs present in the pinned legacy APK. */
@RunWith(AndroidJUnit4::class)
class PipWorldUpgradeInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target = instrumentation.targetContext
    private val pet get() = target.getSharedPreferences("minis_settings", Context.MODE_PRIVATE)
    private val witness get() = target.getSharedPreferences("tama_f1_upgrade_witness", Context.MODE_PRIVATE)
    private val room = HabitatAppearance(room = HabitatRoom.FALLS, rug = HabitatRug.PLUM, look = HabitatLook.TIDE)
    private val profile = SoulFile(SoulMetadata.DEFAULT.copy(name = "Aurora de ensaio"), "Perfil sintético de atualização.")
    private val xp = PetLadder.levelStart(35) + 19L
    private val nowHour = PetDecay.HOUR_MS
    private val title = "Synthetic F1 upgrade"
    private val userParts = """[{"type":"text","value":"Memória sintética antes da atualização."}]"""
    private val assistantParts = """[{"type":"text","value":"Resposta sintética, sem rede."}]"""

    @Before fun isolate() {
        requireIsolatedEmulator()
        assertEquals("ai.tama.assistant.tamav2test", target.packageName)
        assertEquals("true", InstrumentationRegistry.getArguments().getString("tama_upgrade_fixture"))
    }

    private fun installTime() = target.packageManager.getPackageInfo(target.packageName, 0)

    @Test fun saveOnTheLegacyApk() = runBlocking {
        assertTrue(witness.all.isEmpty())
        assertFalse(pet.contains("tama.pet.world"))
        val now = System.currentTimeMillis()
        val app = target.applicationContext as MinisApp
        withTimeout(60_000L) { while (!app.subsystemsReady()) delay(200L) }
        val repository = app.chatRepository
        val chat = repository.createSession("synthetic-local", title = title, memoryEnabled = false)
        val user = repository.appendMessage(chat.id, "user", userParts)
        val assistant = repository.appendMessage(chat.id, "assistant", assistantParts)
        assertEquals(listOf(user.id, assistant.id), repository.loadMessages(chat.id).map { it.id })
        SoulStore.save(target, profile)
        HabitatPreferences.write(target, room)
        assertTrue(target.getSharedPreferences("tama_test_habitat", Context.MODE_PRIVATE).edit()
            .putBoolean("upgrade_fixture", true).commit())

        // Have the old engine archive a generation on a long absence. Then prepare a living,
        // advanced pet on that same install, not a fresh pet created by the upgraded APK.
        assertTrue(pet.edit().putLong("tama.pet.xp", 755L)
            .putLong("tama.pet.generation_v1", 3L)
            .putLong("tama.pet.born_at_v1", now - 200 * nowHour)
            .putLong("tama.pet.last_fed_v1", now - 150 * nowHour)
            .putLong("tama.pet.last_seen", now - 150 * nowHour).commit())
        PetStore.forgetForTests()
        PetStore.load(target, now)
        assertEquals(755L, PetStore.state.value.archives.single().progress.xp)
        assertEquals(4L, PetStore.state.value.life.generation)
        assertTrue(pet.edit().putLong("tama.pet.xp", xp).putInt("tama.pet.satiety", 67)
            .putInt("tama.pet.energy", 75).putInt("tama.pet.bond", 91)
            .putString("tama.pet.outfit", "acorn").putInt("tama.pet.care_count", 17).commit())
        checkPet(now)
        assertFalse(pet.contains("tama.pet.world"))
        assertTrue(witness.edit().putLong("at", now).putInt("uid", Process.myUid()).putInt("pid", Process.myPid())
            .putLong("installed", installTime().firstInstallTime).putLong("updated", installTime().lastUpdateTime)
            .putString("chat", chat.id).putString("user_message", user.id).putString("assistant_message", assistant.id)
            .putString("archive", pet.getString("tama.pet.archives_v1", null)).commit())
    }

    @Test fun readAfterSameSignerReplacement() = runBlocking {
        val now = witness.getLong("at", 0L)
        assertTrue(now > 0L)
        assertEquals(witness.getInt("uid", -1), Process.myUid())
        assertNotEquals(witness.getInt("pid", -1), Process.myPid())
        assertEquals(witness.getLong("installed", -1L), installTime().firstInstallTime)
        assertTrue(installTime().lastUpdateTime > witness.getLong("updated", Long.MAX_VALUE))
        assertFalse("The upgraded pet must start from the original record", pet.contains("tama.pet.world"))
        checkPet(now)
        val metadata = checkNotNull(pet.getString("tama.pet.world", null))
        val fields = metadata.split('|')
        assertEquals(listOf("4", "", "PIP_DRAGON"), fields.subList(2, 5))
        assertEquals(witness.getString("archive", null), pet.getString("tama.pet.archives_v1", null))
        checkPet(now)
        assertEquals(metadata, pet.getString("tama.pet.world", null))
        val app = target.applicationContext as MinisApp
        withTimeout(60_000L) { while (!app.subsystemsReady()) delay(200L) }
        val chat = checkNotNull(witness.getString("chat", null))
        assertEquals(title, app.chatRepository.getSession(chat)?.title)
        val messages = app.chatRepository.loadMessages(chat)
        assertEquals(listOf(witness.getString("user_message", null), witness.getString("assistant_message", null)),
            messages.map { it.id })
        assertEquals(listOf("user", "assistant"), messages.map { it.role })
        assertEquals(listOf(userParts, assistantParts), messages.map { it.partsJson })
    }

    private fun checkPet(now: Long) {
        PetStore.forgetForTests()
        PetStore.load(target, now)
        val state = PetStore.state.value
        assertEquals(profile.metadata.name, state.life.name)
        assertEquals(4L, state.life.generation)
        assertEquals(now, state.life.bornAt)
        assertEquals(now, state.life.lastFedAt)
        assertFalse(state.life.grieving)
        assertEquals(xp, state.progress.xp)
        assertEquals(67, state.needs.satiety)
        assertEquals(75, state.needs.energy)
        assertEquals(91, state.needs.bond)
        assertEquals("acorn", state.outfit.id)
        assertEquals(17, state.memory.careCount)
        assertEquals(3L, state.archives.single().life.generation)
        assertEquals(755L, state.archives.single().progress.xp)
        val savedProfile = checkNotNull(SoulStore.load(target))
        assertEquals(profile.metadata, savedProfile.metadata)
        assertEquals(profile.body.trimEnd(), savedProfile.body.trimEnd())
        assertEquals(room, HabitatPreferences.read(target))
    }
}
