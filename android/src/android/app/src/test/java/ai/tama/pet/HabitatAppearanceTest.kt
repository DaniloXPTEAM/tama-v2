package ai.tama.pet

import org.junit.Assert.assertEquals
import org.junit.Test

class HabitatAppearanceTest {
    @Test fun missingPhotoFallsBackButDoesNotOverwriteTheChoice() {
        val selected = HabitatAppearance(room = HabitatRoom.PHOTO)
        assertEquals(HabitatRoom.ATELIER, selected.visibleRoom(hasPhoto = false))
        assertEquals(HabitatRoom.PHOTO, selected.visibleRoom(hasPhoto = true))
    }

    @Test fun restoreOnlyChangesTheRoom() {
        val customized = HabitatAppearance(
            HabitatRoom.NIGHT, HabitatRug.PLUM, HabitatMonitor.AMBER, HabitatDecoration.LEAVES, HabitatLook.DUSK,
        )
        val restored = customized.restoreRoom()
        assertEquals(customized.copy(room = HabitatRoom.ATELIER), restored)
        assertEquals(HabitatRoom.NIGHT, customized.room)
    }

    @Test fun standardRoomsDoNotDependOnThePhoto() {
        for (room in HabitatRoom.entries.filterNot { it == HabitatRoom.PHOTO }) {
            val look = HabitatAppearance(room = room)
            assertEquals(room, look.visibleRoom(hasPhoto = false))
            assertEquals(room, look.visibleRoom(hasPhoto = true))
        }
    }
}
