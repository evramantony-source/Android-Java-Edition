/*
 * Compatibility shim for code vendored from Zalith Launcher 2 (GPL-3.0).
 * Written for Verdant Launcher; replaces a Zalith app singleton so the
 * unmodified engine glue compiles without the Zalith app layer.
 */
package com.movtery.zalithlauncher

object BuildKeys {
    @Volatile var LAUNCHER_NAME: String = "Verdant Launcher"
    @Volatile var LAUNCHER_IDENTIFIER: String = "VerdantLauncher"
}
