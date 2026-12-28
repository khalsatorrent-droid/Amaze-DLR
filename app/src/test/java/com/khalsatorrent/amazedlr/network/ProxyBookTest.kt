package com.khalsatorrent.amazedlr.network

import com.khalsatorrent.amazedlr.core.ProxyCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyBookTest {
    private var time = 1_000_000L
    private val book = ProxyBook { time }
    private fun proxy(name: String) = ProxyCandidate("http://$name:80", "http", name, 80)
    private fun minutes(count: Int) { time += count * 60_000L }

    @Test
    fun fastProxiesComeFirst_withTheSpeedTheyReallyDeliver() {
        book.worked(proxy("a"), 2.0)
        book.worked(proxy("b"), 5.0)
        assertEquals(listOf("b", "a"), book.candidates("x").map { it.host })
        repeat(6) { book.worked(proxy("b"), 1.0) }
        assertEquals(listOf("a", "b"), book.candidates("x").map { it.host })
    }

    @Test
    fun aRefusedProxyRestsOnlyForThatServer() {
        book.worked(proxy("a"), 2.0)
        book.refused(proxy("a").url, "x")
        assertTrue(book.candidates("x").isEmpty())
        assertEquals(1, book.candidates("y").size)
        minutes(21)
        assertEquals(1, book.candidates("x").size)
    }

    @Test
    fun withoutANetworkNothingIsDeclaredDead() {
        book.dead(proxy("a").url)
        assertFalse(book.rests(proxy("a").url, "x"))
        book.answered()
        assertTrue(book.rests(proxy("a").url, "x"))
        minutes(31)
        assertFalse(book.rests(proxy("a").url, "x"))
    }

    @Test
    fun aProxyIsHandedOutOnce_andForgottenAfterADay() {
        book.worked(proxy("a"), 2.0)
        assertTrue(book.reserve(proxy("a").url))
        assertFalse(book.reserve(proxy("a").url))
        assertTrue(book.candidates("x").isEmpty())
        book.release(proxy("a").url)
        assertEquals(1, book.candidates("x").size)
        minutes(24 * 60 + 1)
        assertTrue(book.candidates("x").isEmpty() && book.snapshot().isEmpty())
    }

    @Test
    fun proxiesThatLastComeBeforeFasterOnes() {
        book.worked(proxy("lasting"), 2.0)
        repeat(3) { minutes(4); book.alive(proxy("lasting").url) }
        book.worked(proxy("fast"), 4.0)
        assertEquals(listOf("lasting", "fast"), book.candidates("x").map { it.host })
        book.broke(proxy("lasting").url)
        minutes(6)
        assertEquals("known, but its good record is gone", listOf("fast", "lasting"), book.candidates("x").map { it.host })
        assertEquals(listOf("fast"), book.working().map { it.host })
    }

    @Test
    fun aGoodProxyIsForgottenOnlyAfterFailingAgainAndAgain() {
        fun fails() { book.dead(proxy("a").url); book.answered() }
        book.worked(proxy("a"), 2.0)
        fails()
        assertTrue("not again right away", book.candidates("x").isEmpty())
        assertEquals("but still known", 1, book.snapshot().size)
        minutes(6)
        assertEquals(1, book.candidates("x").size)
        fails()
        book.worked(proxy("a"), 2.0) // it was only busy
        repeat(2) { fails(); minutes(6) }
        assertEquals(1, book.candidates("x").size)
        fails()
        minutes(31)
        assertTrue(book.candidates("x").isEmpty() && book.snapshot().isEmpty())
    }
}
