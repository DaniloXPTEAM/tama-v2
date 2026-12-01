// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pet.HabitatAppearance
import ai.tama.pet.HabitatLook
import ai.tama.pet.HabitatPreferences
import ai.tama.pet.HabitatRoom
import ai.tama.pet.HabitatRug
import ai.tama.pricing.ModelCostGuard
import android.content.Context
import android.graphics.BitmapFactory
import androidx.core.content.pm.PackageInfoCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.MinisApp
import com.openminis.app.agent.SoulStore
import com.openminis.app.data.model.ContentPart
import com.openminis.app.data.model.contentPartJson
import com.openminis.app.data.storage.MediaStore
import io.github.nanomuse.avatar.AvatarStore
import io.github.nanomuse.pet.PetCareAction
import io.github.nanomuse.pet.PetStore
import io.github.nanomuse.ui.avatar.AvatarSize
import io.github.nanomuse.ui.onboarding.FirstRunSetup
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Only synthetic state, through the app APIs, in the isolated upgrade guest. */
@RunWith(AndroidJUnit4::class)
class PocoUpgradeInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = context.applicationContext as MinisApp
    private val prefs get() = context.getSharedPreferences("poco-upgrade-fixture", Context.MODE_PRIVATE)
    private val image get() = ReferenceEmulatorEvidence.portrait(ReferenceEmulatorEvidence.redShirt)
    private val title = "Synthetic upgrade chat"
    private val caption = "Local photo before the upgrade"
    private val reply = "History stays in the same conversation"
    private val xp = 37L
    private val profile = "Synthetic POCO profile"
    private val room = HabitatAppearance(room = HabitatRoom.NIGHT, rug = HabitatRug.PLUM, look = HabitatLook.PIP)

    private suspend fun ready(version: Long) {
        requireIsolatedEmulator()
        assertEquals("true", InstrumentationRegistry.getArguments().getString("tama_poco_fenced"))
        assertEquals("ai.tama.assistant.tamav2test", context.packageName)
        @Suppress("DEPRECATION")
        assertEquals(version, PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)))
        assertFalse(ModelCostGuard.permits())
        withTimeout(45_000) { while (!app.subsystemsReady()) delay(50) }
    }

    private fun part(value: String) = JSONObject().put("type", "text").put("value", value)

    @Test fun qualificationBootstrap() = runBlocking {
        ready(532)
        assertFalse(FirstRunSetup.isDone(context))
        assertTrue(app.providerRepository.config.value.instances.isEmpty())
    }

    @Test fun seedOldVersion() = runBlocking {
        ready(531)
        assertFalse(FirstRunSetup.isDone(context))
        val chats = app.chatRepository
        val sid = chats.createSession("", title = title, memoryEnabled = false).id
        val media = MediaStore(context).saveMedia(image, "image/png", sid, "synthetic.png")
        val ref = JSONObject().put("id", media.id).put("relativePath", media.relativePath)
            .put("mimeType", media.mimeType).put("originalFileName", media.originalFileName)
        chats.appendMessage(sid, "user", JSONArray().put(part(caption))
            .put(JSONObject().put("type", "mediaRef").put("value", ref)).toString())
        chats.appendMessage(sid, "assistant", JSONArray().put(part(reply)).toString())
        FirstRunSetup.markDone(context)
        FirstRunSetup.markHandsGuideSeen(context)
        AvatarSize.save(context, AvatarSize.LARGE)
        val soul = checkNotNull(SoulStore.load(context))
        SoulStore.save(context, soul.copy(metadata = soul.metadata.copy(name = profile)))
        // A synthetic PNG, not a cloud avatar or a real person's photo.
        AvatarStore.baseFile().writeBytes(image)
        AvatarStore.reload()
        assertTrue(AvatarStore.current.value != null)
        HabitatPreferences.write(context, room)
        val cared = PetStore.care(context, PetCareAction.FEED)
        assertTrue(cared.memory.careCount > 0)
        assertEquals(PetCareAction.FEED, cared.memory.lastCare)
        PetStore.restore(context, xp)
        assertTrue(prefs.edit().putString("session", sid).putInt("careCount", cared.memory.careCount)
            .putLong("fedAt", cared.life.lastFedAt).putLong("generation", cared.life.generation).commit())
    }

    @Test fun readUpgradedVersion() = runBlocking {
        ready(532)
        val sid = checkNotNull(prefs.getString("session", null))
        val chats = app.chatRepository
        assertEquals(title, chats.getSession(sid)?.title)
        val rows = chats.loadMessages(sid)
        assertEquals(listOf("user", "assistant"), rows.map { it.role })
        val serializer = ListSerializer(ContentPart.serializer())
        val original = contentPartJson.decodeFromString(serializer, rows.first().partsJson)
        assertEquals(2, original.size)
        assertEquals(ContentPart.Text(caption), original.first())
        assertEquals(listOf(ContentPart.Text(reply)), contentPartJson.decodeFromString(serializer, rows.last().partsJson))
        val ref = (original.last() as ContentPart.Media).value
        assertEquals("image/png", ref.mimeType)
        val saved = MediaStore(context).mediaBaseDir.resolve(ref.relativePath)
        assertArrayEquals(image, saved.readBytes())
        val png = checkNotNull(BitmapFactory.decodeFile(saved.absolutePath))
        try {
            assertTrue(png.width > 0 && png.height > 0)
        } finally {
            png.recycle()
        }
        assertTrue(FirstRunSetup.isDone(context))
        assertTrue(FirstRunSetup.handsGuideSeen(context))
        assertEquals(AvatarSize.LARGE, AvatarSize.current(context))
        assertEquals(profile, SoulStore.load(context)?.metadata?.name)
        assertArrayEquals(image, AvatarStore.baseFile().readBytes())
        assertTrue(AvatarStore.current.value != null)
        assertEquals(room, HabitatPreferences.read(context))
        PetStore.load(context)
        val state = PetStore.state.value
        assertEquals(xp, state.progress.xp)
        assertEquals(PetCareAction.FEED, state.memory.lastCare)
        assertEquals(prefs.getInt("careCount", -1), state.memory.careCount)
        assertEquals(prefs.getLong("fedAt", -1L), state.life.lastFedAt)
        assertEquals(prefs.getLong("generation", -1L), state.life.generation)
    }
}
