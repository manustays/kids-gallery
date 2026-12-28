package org.fossify.gallery

import org.fossify.gallery.extensions.isWhitelisted
import org.fossify.gallery.helpers.ScreenTime
import org.fossify.gallery.helpers.ScreenTime.Limits
import org.fossify.gallery.helpers.ScreenTime.State
import org.fossify.gallery.helpers.ScreenTime.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Screen-time and whitelist rules: the parts of the app that guard the child. */
class KidsRulesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val minute = 60_000L
    private val hour = 60 * minute
    private val once = Limits(sessionMinutes = 30, gapHours = 6)
    private val twice = once.copy(twoSessions = true)
    private val nine = at(9, 9)

    private fun at(day: Int, h: Int) =
        ZonedDateTime.of(2026, 11, day, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun advance(state: State, limits: Limits, now: Long) =
        ScreenTime.advance(state, limits, now, zone)

    private fun play(state: State, limits: Limits, now: Long, ms: Long) =
        advance(ScreenTime.use(advance(state, limits, now), ms), limits, now)

    @Test
    fun oneSessionADay() {
        val state = play(State(), once, nine, 29 * minute)
        assertEquals(Status.Playing(minute), ScreenTime.status(state, once))
        val done = play(state, once, nine, minute)
        assertEquals(Status.DoneToday, ScreenTime.status(done, once))
        assertNull("no second session to wait for", done.session1EndedAt)
    }

    @Test
    fun secondSessionOpensAfterTheGap() {
        val spent = play(State(), twice, nine, 30 * minute)
        assertEquals(nine, spent.session1EndedAt)
        val before = advance(spent, twice, nine + 6 * hour - 1)
        assertEquals(Status.WaitUntil(nine + 6 * hour), ScreenTime.status(before, twice))
        val after = advance(spent, twice, nine + 6 * hour)
        assertEquals(2, after.session)
        assertEquals(Status.Playing(30 * minute), ScreenTime.status(after, twice))
        val second = play(after, twice, nine + 7 * hour, 30 * minute)
        assertEquals(Status.DoneToday, ScreenTime.status(second, twice))
    }

    @Test
    fun bonusDuringWaitReopensSessionOneAndDelaysGap() {
        val spent = play(State(), twice, nine, 30 * minute)
        val bonus = advance(ScreenTime.addBonus(spent, 10), twice, nine + hour)
        assertEquals(1, bonus.session)
        assertEquals(Status.Playing(10 * minute), ScreenTime.status(bonus, twice))
        val spentAgain = play(bonus, twice, nine + hour, 10 * minute)
        assertEquals(nine + hour, spentAgain.session1EndedAt)
        assertEquals(1, advance(spentAgain, twice, nine + 6 * hour).session)
    }

    @Test
    fun parentSetsTimeLeft() {
        val half = play(State(), once, nine, 10 * minute)
        val set = ScreenTime.setRemaining(ScreenTime.addBonus(half, 15), once, 5)
        assertEquals("bonus folded in", Status.Playing(5 * minute), ScreenTime.status(set, once))
        val capped = ScreenTime.setRemaining(half, once, 999)
        assertEquals("one full session at most", Status.Playing(30 * minute), ScreenTime.status(capped, once))
        val none = ScreenTime.setRemaining(half, once, 0)
        assertEquals(Status.DoneToday, ScreenTime.status(none, once))

        val waiting = play(State(), twice, nine, 30 * minute)
        val reopened = advance(ScreenTime.setRemaining(waiting, twice, 12), twice, nine + hour)
        assertEquals(Status.Playing(12 * minute), ScreenTime.status(reopened, twice))
        assertEquals(1, reopened.session)
        assertEquals("rounded up", 3, ScreenTime.minutesLeft(2 * minute + 1))
    }

    @Test
    fun newDayResets() {
        val done = play(State(), once, nine, 30 * minute)
        val tomorrow = advance(done, once, at(10, 8))
        assertEquals(Status.Playing(30 * minute), ScreenTime.status(tomorrow, once))
    }

    @Test
    fun disabledIsUnlimited() {
        val off = once.copy(enabled = false)
        assertTrue(ScreenTime.status(State(usedMs = 99 * hour), off) is Status.Playing)
    }

    @Test
    fun badgesOncePerMinute() {
        assertNull(ScreenTime.badgeDue(State(), 3 * minute + 1))
        assertEquals(3, ScreenTime.badgeDue(State(), 3 * minute))
        assertNull(ScreenTime.badgeDue(State(lastBadge = 3), 2 * minute + 1))
        assertEquals(2, ScreenTime.badgeDue(State(lastBadge = 3), 2 * minute))
        assertEquals(1, ScreenTime.badgeDue(State(lastBadge = 2), 1))
    }

    @Test
    fun onlyTickedFoldersShow() {
        val folders = setOf("/storage/emulated/0/DCIM/Zoo")
        assertTrue("/storage/emulated/0/DCIM/Zoo".isWhitelisted(folders))
        assertTrue("case doesn't matter", "/storage/emulated/0/dcim/zoo".isWhitelisted(folders))
        assertFalse("subfolder", "/storage/emulated/0/DCIM/Zoo/Private".isWhitelisted(folders))
        assertFalse("parent", "/storage/emulated/0/DCIM".isWhitelisted(folders))
        assertFalse("same start", "/storage/emulated/0/DCIM/Zoo2".isWhitelisted(folders))
        assertFalse("nothing ticked", "/storage/emulated/0/DCIM/Zoo".isWhitelisted(emptySet()))
        assertFalse("favorites, recycle bin", "favorites".isWhitelisted(folders))
    }
}
