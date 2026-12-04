/*
 * Compatibility shim for code vendored from Zalith Launcher 2 (GPL-3.0).
 * Written for Verdant Launcher; replaces a Zalith app singleton so the
 * unmodified engine glue compiles without the Zalith app layer.
 */
package com.movtery.zalithlauncher.setting

import kotlinx.coroutines.flow.MutableStateFlow

class EngineSetting<T>(initial: T) {
    val flow = MutableStateFlow(initial)
    fun getValue(): T = flow.value
    fun put(value: T) { flow.value = value }
}

/** Only the control settings the vendored engine glue reads. The app pushes values in. */
object ControlSettings {
    val sdlAutoShowIme = EngineSetting(true)
}
