// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.isolated

import ai.tama.pricing.ModelCostGuard
import android.content.Context
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ContentPart
import com.openminis.app.data.model.contentPartJson
import com.openminis.app.data.storage.MediaStore
import io.github.nanomuse.pet.PetStore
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

    private suspend fun ready(version: Long) {
        requireIsolatedEmulator()
        assertEquals("true", InstrumentationRegistry.getArguments().getString("tama_poco_fenced"))
        assertEquals("ai.tama.assistant.tamav2test", context.packageName)
        @Suppress("DEPRECATION")
        assertEquals(version, context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode)
        assertFalse(ModelCostGuard.permits())
        withTimeout(45_000) { while (!app.subsystemsReady()) delay(50) }
    }

    private fun part(value: String) = JSONObject().put("type", "text").put("value", value)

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
        // Persist an actual Habitat value alongside the Room rows and private image.
        PetStore.restore(context, xp)
        assertTrue(prefs.edit().putString("session", sid).commit())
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
        PetStore.load(context)
        assertEquals(xp, PetStore.state.value.progress.xp)
    }
}
