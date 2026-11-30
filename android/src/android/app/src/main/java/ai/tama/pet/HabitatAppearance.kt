package ai.tama.pet

internal enum class HabitatRoom { ATELIER, BEACH, FALLS, LAB, NIGHT, PHOTO }
internal enum class HabitatRug { ORIGINAL, MINT, PLUM }
internal enum class HabitatMonitor { OCEAN, VIOLET, AMBER }
internal enum class HabitatLook { CURRENT, PIP, MOSS, TIDE, DUSK, COPPER }
internal enum class HabitatDecoration { NONE, LIGHTS, LEAVES }

/** Room preferences are cosmetic. They do not belong to the Pet's needs, XP or life clock. */
internal data class HabitatAppearance(
    val room: HabitatRoom = HabitatRoom.ATELIER,
    val rug: HabitatRug = HabitatRug.ORIGINAL,
    val monitor: HabitatMonitor = HabitatMonitor.OCEAN,
    val decoration: HabitatDecoration = HabitatDecoration.NONE,
    val look: HabitatLook = HabitatLook.CURRENT,
) {
    fun visibleRoom(hasPhoto: Boolean): HabitatRoom =
        if (room == HabitatRoom.PHOTO && !hasPhoto) HabitatRoom.ATELIER else room

    fun restoreRoom(): HabitatAppearance = copy(room = HabitatRoom.ATELIER)
}
