package org.fossify.gallery.helpers

import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil

/**
 * Daily screen-time rules, ported from Car Explorer. Pure functions over [State], so KidsRulesTest
 * covers them; SimpleActivity drives them from a 1 s tick and Config persists the state.
 *
 * - One session of `sessionMinutes` per day, plus any bonus a parent adds.
 * - With `twoSessions`, a second full session opens `gapHours` after the first ran out.
 * - A new local date starts fresh.
 *
 * ponytail: the date and the gap use wall time, so changing the phone's clock gets around them.
 * Store an elapsedRealtime anchor if an older child learns the trick.
 */
object ScreenTime {
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val BADGE_FROM_MINUTES = 3

    data class Limits(
        val enabled: Boolean = true,
        val sessionMinutes: Int = 5,
        val twoSessions: Boolean = false,
        val gapHours: Int = 6,
    )

    data class State(
        val date: String = "",
        val usedMs: Long = 0,
        val session: Int = 1,
        val session1EndedAt: Long? = null,
        val bonusMs: Long = 0,
        val lastBadge: Int = 0,
    )

    sealed interface Status {
        data class Playing(val remainingMs: Long) : Status
        data class WaitUntil(val atMs: Long) : Status
        data object DoneToday : Status
    }

    private fun dateOf(now: Long, zone: ZoneId) =
        Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toString()

    private fun remaining(state: State, limits: Limits) =
        limits.sessionMinutes * MINUTE + state.bonusMs - state.usedMs

    private fun secondSessionAt(endedAt: Long, limits: Limits) = endedAt + limits.gapHours * HOUR

    /**
     * Bring the state up to `now`: reset on a new day, note when session 1 ran out, open session 2
     * after the gap. Call before [status] and after any change to the state or limits.
     */
    fun advance(state: State, limits: Limits, now: Long, zone: ZoneId): State {
        val today = dateOf(now, zone)
        val current = if (state.date == today) state else State(date = today)
        if (current.session != 1 || !limits.twoSessions) return current
        val endedAt = current.session1EndedAt
        return when {
            // A bonus or a higher limit reopened session 1.
            remaining(current, limits) > 0 -> current.copy(session1EndedAt = null)
            endedAt == null -> current.copy(session1EndedAt = now)
            now >= secondSessionAt(endedAt, limits) -> State(date = today, session = 2)
            else -> current
        }
    }

    /** What the child may do now. Expects a state already passed through [advance]. */
    fun status(state: State, limits: Limits): Status {
        if (!limits.enabled) return Status.Playing(Long.MAX_VALUE)
        val left = remaining(state, limits)
        val endedAt = state.session1EndedAt
        return when {
            left > 0 -> Status.Playing(left)
            state.session == 1 && limits.twoSessions && endedAt != null ->
                Status.WaitUntil(secondSessionAt(endedAt, limits))

            else -> Status.DoneToday
        }
    }

    /** Count viewing time. */
    fun use(state: State, elapsedMs: Long): State =
        state.copy(usedMs = state.usedMs + elapsedMs.coerceAtLeast(0))

    /** A parent added time: it extends the current session, and badges count down again. */
    fun addBonus(state: State, minutes: Int): State {
        return state.copy(
            bonusMs = state.bonusMs + minutes * MINUTE,
            session1EndedAt = null,
            lastBadge = 0
        )
    }

    /**
     * A parent set the time left in the current session, from 0 up to one full session. Any bonus is
     * folded in. Setting time during the wait reopens session 1, and the gap restarts when it runs out.
     */
    fun setRemaining(state: State, limits: Limits, minutes: Int): State {
        val left = minutes.coerceIn(0, limits.sessionMinutes)
        return state.copy(
            usedMs = (limits.sessionMinutes - left) * MINUTE,
            bonusMs = 0,
            lastBadge = 0,
            session1EndedAt = if (left > 0) null else state.session1EndedAt,
        )
    }

    /** Whole minutes left, rounded up, so "1 min" shows until the very end. */
    fun minutesLeft(remainingMs: Long): Int = ceil(remainingMs / MINUTE.toDouble()).toInt()

    /** The countdown digit (3, 2 or 1) to show now, or null when none is due. */
    fun badgeDue(state: State, remainingMs: Long): Int? {
        if (remainingMs <= 0 || remainingMs > BADGE_FROM_MINUTES * MINUTE) return null
        return minutesLeft(remainingMs).takeIf { it != state.lastBadge }
    }
}
