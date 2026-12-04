/*
 * Zalith Launcher 2 bridge/ZLNativeInvoker.kt (GPL-3.0), rewritten for Verdant Launcher:
 * same class name and static method signatures (they are called from libpojavexec), but
 * the behaviour is delegated to callbacks the engine installs.
 */
package com.movtery.zalithlauncher.bridge

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Process
import androidx.annotation.Keep
import androidx.core.net.toUri
import com.movtery.zalithlauncher.BuildKeys
import com.movtery.zalithlauncher.context.GlobalContext
import com.movtery.zalithlauncher.utils.logging.Logger

@Keep
object ZLNativeInvoker {
    /** Called on JVM exit before the game process is killed. */
    @JvmStatic @Volatile var onExitCallback: ((code: Int, isSignal: Boolean) -> Unit)? = null
    /** Called when the game asks to open a link or folder. */
    @JvmStatic @Volatile var onOpenLink: ((String) -> Unit)? = null

    private fun activity(): Activity? = runCatching { GlobalContext as? Activity }.getOrNull()

    @Keep @JvmStatic
    fun openLink(link: String) {
        Logger.info("ZLNativeInvoker", "open link: $link")
        onOpenLink?.let { it(link); return }
        activity()?.runOnUiThread {
            runCatching {
                activity()?.startActivity(Intent(Intent.ACTION_VIEW, link.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { Logger.warning("ZLNativeInvoker", "Cannot open $link", it) }
        }
    }

    @Keep @JvmStatic
    fun querySystemClipboard() {
        val a = activity() ?: run { ZLBridge.clipboardReceived(null, null); return }
        a.runOnUiThread {
            val text = (a.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.primaryClip
                ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
            if (text == null) ZLBridge.clipboardReceived(null, null) else ZLBridge.clipboardReceived(text.toString(), "plain")
        }
    }

    @Keep @JvmStatic
    fun putClipboardData(data: String, mimeType: String) {
        val a = activity() ?: return
        a.runOnUiThread {
            val clip = when (mimeType) {
                "text/plain" -> ClipData.newPlainText(BuildKeys.LAUNCHER_IDENTIFIER, data)
                "text/html" -> ClipData.newHtmlText(BuildKeys.LAUNCHER_IDENTIFIER, data, data)
                else -> null
            }
            clip?.let { (a.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(it) }
        }
    }

    @Keep @JvmStatic
    fun jvmExit(exitCode: Int, isSignal: Boolean) {
        runCatching { onExitCallback?.invoke(exitCode, isSignal) }
        onExitCallback = null
        // Same as upstream: the JVM cannot be restarted in-process, so the game process ends.
        Process.killProcess(Process.myPid())
    }
}
