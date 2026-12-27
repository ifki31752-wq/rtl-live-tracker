package mv.rtltracker.core

import java.time.LocalTime

/**
 * RTL's ETA feed lists, for each vehicle, a time for every stop around the loop. Only the
 * first entry (the stop immediately ahead of the bus) behaves like a countdown; later ones
 * are cumulative offsets that ignore other buses. So only that first entry is shown.
 */
object Arrivals {
    fun parse(text: String): Eta? {
        val t = text.trim().lowercase()
        if ("entering the station" in t) return Eta(0, EtaKind.ARRIVING)
        Regex("""^send in (\d+)\s*min""").find(t)?.let { return Eta(it.groupValues[1].toInt(), EtaKind.DISPATCH) }
        Regex("""^(\d+)\s*min""").find(t)?.let { return Eta(it.groupValues[1].toInt(), EtaKind.DUE) }
        return null
    }

    /** Longer "next stop" figures do not behave like countdowns, so they are not shown. */
    private const val MAX_MINUTES = 15

    /** At most one row per vehicle: its nearest stop, and only if it is soon. */
    fun reliable(rows: List<EtaRow>): List<Pair<EtaRow, Eta>> =
        rows.mapNotNull { row -> parse(row.text)?.let { row to it } }
            .groupBy { it.first.vehicle }
            .values
            .map { ladder -> ladder.minWith(compareBy({ it.second.minutes }, { it.first.stopOrder })) }
            .filter { it.second.minutes <= MAX_MINUTES }

    fun label(eta: Eta): String = when (eta.kind) {
        EtaKind.ARRIVING -> "Arriving now"
        EtaKind.DISPATCH -> "Departs in ${eta.minutes} min"
        EtaKind.DUE -> "${eta.minutes.coerceAtLeast(1)} min"
    }

    /** Next scheduled departures after [now], both in Malé local time. */
    fun upcoming(departures: List<String>, now: LocalTime, limit: Int = 3): List<String> =
        departures.mapNotNull { runCatching { LocalTime.parse(it) }.getOrNull() }
            .filter { !it.isBefore(now) }
            .sorted()
            .distinct()
            .take(limit)
            .map { "%02d:%02d".format(it.hour, it.minute) }
}
