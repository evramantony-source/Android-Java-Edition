/*
 * Compatibility shim for code vendored from Zalith Launcher 2 (GPL-3.0).
 * Written for Verdant Launcher; replaces a Zalith app singleton so the
 * unmodified engine glue compiles without the Zalith app layer.
 */
package com.movtery.zalithlauncher.context

import android.content.Context

/** Current foreground context (the game Activity while a game runs, else the Application). */
@Volatile
lateinit var GlobalContext: Context
