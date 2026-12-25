package com.khalsatorrent.amazedlr.torrent

import android.os.Build
import com.khalsatorrent.amazedlr.core.AppLog
import com.khalsatorrent.amazedlr.stream.StreamRefused
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack

/** The connection to other people's torrents. It only runs while something needs it. */
internal object TorrentSession {
    @Volatile
    private var manager: SessionManager? = null
    private var users = 0

    @Synchronized
    fun acquire(): SessionManager {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) throw StreamRefused("Torrents need Android 9 or newer")
        val running = manager ?: try {
            SessionManager().also { session ->
                session.start(SessionParams(SettingsPack().connectionsLimit(120).uploadRateLimit(UPLOAD_LIMIT)))
                calmListener(session)
                AppLog.log { "torrent session started" }
            }
        } catch (e: LinkageError) {
            throw StreamRefused("Torrents do not work on this phone (${e.javaClass.simpleName})")
        }
        manager = running
        users++
        return running
    }

    /**
     * While a session stops, the library's listening thread can still reach for it and fails.
     * The thread is about to end anyway, so that must not take the whole app down.
     */
    private fun calmListener(session: SessionManager) {
        for (thread in Thread.getAllStackTraces().keys) {
            // One that has a handler of its own belongs to an earlier session.
            if (thread.name != "SessionManager-alertsLoop" || thread.uncaughtExceptionHandler !== thread.threadGroup) continue
            thread.setUncaughtExceptionHandler { failed, problem ->
                AppLog.log { "torrent listener ended: ${problem.javaClass.simpleName}" }
                if (manager === session) Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(failed, problem)
            }
        }
    }

    @Synchronized
    fun release() {
        if (--users > 0) return
        users = 0
        val last = manager ?: return
        manager = null
        Thread({ runCatching { last.stop() } }, "amaze-torrent-stop").start()
        AppLog.log { "torrent session stopped" }
    }

    /** Whoever downloads a torrent also gives parts of it to others; this keeps that small on mobile networks. */
    private const val UPLOAD_LIMIT = 200 * 1024
}
