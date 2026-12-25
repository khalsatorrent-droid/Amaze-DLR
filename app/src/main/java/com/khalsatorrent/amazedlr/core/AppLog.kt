package com.khalsatorrent.amazedlr.core

/**
 * The diagnostic log. Lines go nowhere until storage installs a [sink], and stop when the
 * user switches the log off.
 *
 * Never log a full link or a file name: links often contain private tokens, and people
 * share this log to get help. Host names, sizes, speeds and proxy addresses are fine.
 */
object AppLog {
    @Volatile
    var sink: ((String) -> Unit)? = null

    inline fun log(message: () -> String) {
        sink?.invoke(message())
    }
}
