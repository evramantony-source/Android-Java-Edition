package dev.verdant.engine.launch

import dev.verdant.core.model.Account

/**
 * Local Yggdrasil server serving an offline account's skin through authlib-injector
 * (Zalith's OfflineYggdrasilServer). Phase 2 fills this in; with no skin file nothing is
 * injected and vanilla Steve/Alex is used.
 */
object OfflineSkinServer {
    @Volatile var portProvider: ((Account) -> Int?)? = null

    fun agentArgs(account: Account): List<String>? {
        if (!account.isOffline || account.skinPath == null) return null
        val port = portProvider?.invoke(account) ?: return null
        return listOf(
            "-javaagent:${dev.verdant.engine.internal.EnginePaths.authlibInjector.absolutePath}=http://localhost:$port",
            "-Dauthlibinjector.side=client"
        )
    }
}
