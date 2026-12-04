/*
 * Compatibility shim for code vendored from Zalith Launcher 2 (GPL-3.0).
 * Written for Verdant Launcher; replaces a Zalith app singleton so the
 * unmodified engine glue compiles without the Zalith app layer.
 */
package com.movtery.zalithlauncher.utils.logging

import android.util.Log

object Logger {
    /** Optional sink so the app can mirror engine logs into its own log files. */
    @Volatile
    var sink: ((level: Int, tag: String, msg: String, t: Throwable?) -> Unit)? = null

    private fun log(level: Int, tag: String, msg: String, t: Throwable?) {
        if (t != null) Log.println(level, tag, msg + "\n" + Log.getStackTraceString(t)) else Log.println(level, tag, msg)
        sink?.invoke(level, tag, msg, t)
    }

    fun error(tag: String, msg: String, t: Throwable? = null) = log(Log.ERROR, tag, msg, t)
    fun warning(tag: String, msg: String, t: Throwable? = null) = log(Log.WARN, tag, msg, t)
    fun info(tag: String, msg: String, t: Throwable? = null) = log(Log.INFO, tag, msg, t)
    fun debug(tag: String, msg: String, t: Throwable? = null) = log(Log.DEBUG, tag, msg, t)
}
