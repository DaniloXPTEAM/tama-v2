package ai.tama.diagnostics

/** Local label lookup for the diagnostic preview, never part of its clipboard or chat. */
internal class LocalEligibility private constructor(
    val report: DiagnosticReport.Eligibility,
    val labels: List<Pair<Int, String>>,
) {
    companion object {
        fun capture(
            required: Set<DiagnosticReport.Requirement>,
            count: Int,
            selectedIndex: Int?,
            label: (Int) -> String,
            row: (Int) -> DiagnosticReport.EligibilityRow,
        ): LocalEligibility {
            val limit = DiagnosticReport.MAX_ELIGIBILITY_ROWS
            val indexes = (0 until minOf(count, limit)).toMutableList()
            if (selectedIndex != null && selectedIndex in limit until count) indexes[indexes.lastIndex] = selectedIndex
            return LocalEligibility(
                DiagnosticReport.Eligibility(required.toSet(), count, selectedIndex?.plus(1),
                    indexes.map { row(it).copy(slot = it + 1) }),
                indexes.map { index -> (index + 1) to label(index).take(160).filterNot(Char::isISOControl) },
            )
        }
    }
}
