package io.github.grapedjuice.ytmrs.player

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals

/** Which song playback goes on to when one is given up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AfterFailedTest {
    /** A queue of as many songs as [order] holds; with shuffle on they play in that order. */
    private class Queue(private val order: List<Int>) : Timeline() {
        override fun getWindowCount() = order.size
        override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int {
            val plays = if (shuffleModeEnabled) order else order.indices.toList()
            val at = plays.indexOf(windowIndex)
            return when {
                repeatMode == Player.REPEAT_MODE_ONE -> windowIndex
                at < plays.lastIndex -> plays[at + 1]
                repeatMode == Player.REPEAT_MODE_ALL -> plays.first()
                else -> C.INDEX_UNSET
            }
        }

        override fun getWindow(windowIndex: Int, window: Timeline.Window, defaultPositionProjectionUs: Long): Timeline.Window = error("not asked")
        override fun getPeriodCount() = order.size
        override fun getPeriod(periodIndex: Int, period: Timeline.Period, setIds: Boolean): Timeline.Period = error("not asked")
        override fun getIndexOfPeriod(uid: Any): Int = error("not asked")
        override fun getUidOfPeriod(periodIndex: Int): Any = error("not asked")
    }

    private fun player(shuffle: Boolean, repeat: Int = Player.REPEAT_MODE_OFF): Player {
        val queue = Queue(listOf(2, 0, 3, 1))
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Player::class.java)) { _, m, _ ->
            when (m.name) {
                "getCurrentTimeline" -> queue
                "getShuffleModeEnabled" -> shuffle
                "getRepeatMode" -> repeat
                else -> error(m.name)
            }
        } as Player
    }

    @Test
    fun theNextInTheListWithoutShuffle() {
        assertEquals(1, player(shuffle = false).afterFailed(0))
        assertEquals(C.INDEX_UNSET, player(shuffle = false).afterFailed(3))
    }

    @Test
    fun theNextInPlayOrderWithShuffle() {
        assertEquals(3, player(shuffle = true).afterFailed(0))
        // The last in the list is not the last to play.
        assertEquals(1, player(shuffle = true).afterFailed(3))
    }

    @Test
    fun nothingAfterTheLastInTheShuffleOrder() = assertEquals(C.INDEX_UNSET, player(shuffle = true).afterFailed(1))

    @Test
    fun repeatingOneStillGoesOn() {
        assertEquals(1, player(shuffle = false, repeat = Player.REPEAT_MODE_ONE).afterFailed(0))
        assertEquals(3, player(shuffle = true, repeat = Player.REPEAT_MODE_ONE).afterFailed(0))
    }

    @Test
    fun repeatingAllStopsAtTheEnd() {
        assertEquals(C.INDEX_UNSET, player(shuffle = false, repeat = Player.REPEAT_MODE_ALL).afterFailed(3))
        assertEquals(C.INDEX_UNSET, player(shuffle = true, repeat = Player.REPEAT_MODE_ALL).afterFailed(1))
    }
}
