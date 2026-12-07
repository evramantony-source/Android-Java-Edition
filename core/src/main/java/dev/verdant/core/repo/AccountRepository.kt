package dev.verdant.core.repo

import dev.verdant.core.auth.LoginException
import dev.verdant.core.auth.MicrosoftAuth
import dev.verdant.core.auth.YggdrasilAuth
import dev.verdant.core.data.AccountDao
import dev.verdant.core.data.AccountEntity
import dev.verdant.core.data.AuthServerDao
import dev.verdant.core.data.AuthServerEntity
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.model.OfflineAccounts
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.security.SecretCipher
import dev.verdant.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * All accounts: offline (first-class, no network), Microsoft and authlib-injector.
 * Tokens are encrypted at rest; skins are copied into the launcher's skins folder.
 */
@Singleton
class AccountRepository @Inject constructor(
    private val dao: AccountDao,
    private val servers: AuthServerDao,
    private val cipher: SecretCipher,
    private val settings: SettingsRepository,
    private val paths: LauncherPaths,
    private val microsoft: MicrosoftAuth,
    private val yggdrasil: YggdrasilAuth,
) {
    @Serializable
    private data class Secrets(val accessToken: String, val refreshToken: String? = null, val clientToken: String? = null, val xuid: String? = null)

    private val json = Json { ignoreUnknownKeys = true }

    val accounts: Flow<List<Account>> = dao.observe().map { list -> list.map { it.toModel() } }

    /** The default account; falls back to the first account so there is always one when any exist. */
    val defaultAccount: Flow<Account?> = combine(accounts, settings.settings) { list, s ->
        list.firstOrNull { it.id == s.defaultAccountId } ?: list.firstOrNull()
    }

    val authServers: Flow<List<YggdrasilAuth.Server>> = servers.observe().map { l -> l.map { YggdrasilAuth.Server(it.apiRoot, it.name) } }

    val microsoftAvailable get() = microsoft.isConfigured

    suspend fun get(id: String): Account? = dao.get(id)?.toModel()

    suspend fun all(): List<Account> = dao.all().map { it.toModel() }

    /** Adds an offline account. The name must follow Minecraft's rules (3–16 of A–Z a–z 0–9 _). */
    suspend fun addOffline(name: String): Account {
        if (!OfflineAccounts.isValidName(name)) throw LoginException(
            "\"$name\" isn't a valid player name.", "Use 3–16 characters: letters, numbers and underscore.",
        )
        val account = OfflineAccounts.create(name)
        val existing = dao.get(account.id)
        if (existing != null) return existing.toModel()
        save(account)
        makeDefaultIfFirst(account)
        return account
    }

    /** Microsoft device-code sign-in. [onCode] shows the code and link to the user. */
    suspend fun addMicrosoft(onCode: suspend (MicrosoftAuth.DeviceCode) -> Unit): Account {
        val account = microsoft.login(onCode)
        save(account)
        makeDefaultIfFirst(account)
        return account
    }

    suspend fun resolveAuthServer(address: String): YggdrasilAuth.Server {
        val server = yggdrasil.resolve(address)
        servers.upsert(AuthServerEntity(server.apiRoot, server.name, System.currentTimeMillis()))
        return server
    }

    suspend fun removeAuthServer(apiRoot: String) = servers.delete(apiRoot)

    suspend fun addAuthlib(
        server: YggdrasilAuth.Server,
        username: String,
        password: String,
        choose: suspend (YggdrasilAuth.ProfileChoice) -> YggdrasilAuth.Profile?,
    ): Account {
        val account = yggdrasil.login(server, username, password, choose)
        save(account)
        makeDefaultIfFirst(account)
        return account
    }

    suspend fun remove(id: String) {
        val acc = dao.get(id) ?: return
        acc.skinPath?.let { File(it).delete() }
        acc.capePath?.let { File(it).delete() }
        dao.delete(id)
        settings.update { s -> if (s.defaultAccountId == id) s.copy(defaultAccountId = null) else s }
    }

    suspend fun setDefault(id: String) = settings.update { it.copy(defaultAccountId = id) }

    /**
     * Sets an offline account's local skin. Accepts a 64×64 or 64×32 PNG; [slim] picks the Alex model.
     * The skin is served to the game by the local skin server (authlib-injector).
     */
    suspend fun setSkin(id: String, png: InputStream, slim: Boolean) = withContext(Dispatchers.IO) {
        val acc = get(id) ?: return@withContext
        val bytes = png.use { it.readBytes() }
        val (w, h) = Skins.pngSize(bytes) ?: throw LoginException("That file isn't a PNG image.", "Pick a Minecraft skin PNG.")
        if (w != 64 || (h != 64 && h != 32)) throw LoginException("Skins must be 64×64 or 64×32 pixels (this one is ${w}×$h).", "Pick a Minecraft skin PNG.")
        paths.skins.mkdirs()
        val file = File(paths.skins, "${acc.id}.png")
        file.writeBytes(bytes)
        save(acc.copy(skinPath = file.absolutePath, slimModel = slim))
    }

    /**
     * Sets an offline account's local cape: a 64×32 PNG (or an HD multiple such as 128×64), or
     * the old 22×17 layout. Served to the game like the skin.
     */
    suspend fun setCape(id: String, png: InputStream) = withContext(Dispatchers.IO) {
        val acc = get(id) ?: return@withContext
        val bytes = png.use { it.readBytes() }
        val (w, h) = Skins.pngSize(bytes) ?: throw LoginException("That file isn't a PNG image.", "Pick a Minecraft cape PNG.")
        if (!Skins.isCapeSize(w, h)) throw LoginException("Capes must be 64×32 pixels, an HD multiple of that, or 22×17 (this one is ${w}×$h).", "Pick a Minecraft cape PNG.")
        paths.skins.mkdirs()
        val file = File(paths.skins, "${acc.id}-cape.png")
        file.writeBytes(bytes)
        save(acc.copy(capePath = file.absolutePath))
    }

    suspend fun clearCape(id: String) {
        val acc = get(id) ?: return
        acc.capePath?.let { File(it).delete() }
        save(acc.copy(capePath = null))
    }

    private val profiles = dev.verdant.core.auth.MinecraftProfileApi()

    private suspend fun microsoftAccount(id: String): Account {
        val acc = get(id) ?: throw LoginException("This account no longer exists.", null)
        if (acc.type != AccountType.MICROSOFT) throw LoginException("Only Microsoft accounts have a Minecraft profile.", null)
        return ensureFresh(acc, allowOffline = false)
    }

    /** The skins and capes of a Microsoft account. */
    suspend fun microsoftProfile(id: String) = profiles.profile(microsoftAccount(id).accessToken)

    /** Uploads a skin to a Microsoft account (64×64 or 64×32 PNG). */
    suspend fun uploadMicrosoftSkin(id: String, png: InputStream, slim: Boolean) = withContext(Dispatchers.IO) {
        val bytes = png.use { it.readBytes() }
        val (w, h) = Skins.pngSize(bytes) ?: throw LoginException("That file isn't a PNG image.", "Pick a Minecraft skin PNG.")
        if (w != 64 || (h != 64 && h != 32)) throw LoginException("Skins must be 64×64 or 64×32 pixels (this one is ${w}×$h).", "Pick a Minecraft skin PNG.")
        profiles.uploadSkin(microsoftAccount(id).accessToken, bytes, slim)
    }

    /**
     * Uploads a skin or cape ([type] "skin" / "cape") to an authlib-injector account's server.
     * The token is refreshed first when the server no longer accepts it.
     */
    suspend fun uploadAuthlibTexture(id: String, type: String, png: ByteArray, slim: Boolean) = withContext(Dispatchers.IO) {
        val acc = get(id) ?: throw LoginException("This account no longer exists.", null)
        if (acc.type != AccountType.AUTHLIB_INJECTOR) throw LoginException("Only authlib-injector accounts use a skin server.", null)
        val (w, h) = Skins.pngSize(png) ?: throw LoginException("That file isn't a PNG image.", null)
        if (type == "skin" && (w != 64 || (h != 64 && h != 32))) throw LoginException("Skins must be 64×64 or 64×32 pixels (this one is ${w}×$h).", null)
        if (type == "cape" && !Skins.isCapeSize(w, h)) throw LoginException("Capes must be 64×32 pixels or an HD multiple (this one is ${w}×$h).", null)
        yggdrasil.uploadTexture(ensureFresh(acc, allowOffline = false), type, png, slim)
    }

    /** Shows one of the account's capes, or hides it when [capeId] is null. */
    suspend fun setMicrosoftCape(id: String, capeId: String?) = profiles.setCape(microsoftAccount(id).accessToken, capeId)

    suspend fun clearSkin(id: String) {
        val acc = get(id) ?: return
        acc.skinPath?.let { File(it).delete() }
        save(acc.copy(skinPath = null, slimModel = false))
    }

    /**
     * Makes sure the account can launch: Microsoft tokens are renewed when they expire within
     * 10 minutes; authlib-injector tokens are validated and refreshed. Offline accounts return at once.
     * If [allowOffline] and the network is down, a still-unexpired token is used as is.
     */
    suspend fun ensureFresh(account: Account, allowOffline: Boolean = true): Account {
        if (account.needsRelogin) throw LoginException(
            "${account.username}'s saved sign-in can't be read on this device.", "Remove the account and sign in again.", sessionExpired = true,
        )
        return when (account.type) {
            AccountType.OFFLINE -> account
            AccountType.MICROSOFT -> {
                if (account.expiresAt > System.currentTimeMillis() + 10 * 60_000) return account
                try {
                    microsoft.refresh(account).also { save(it) }
                } catch (e: dev.verdant.core.net.NetworkException) {
                    if (allowOffline && account.expiresAt > System.currentTimeMillis()) account else throw e
                }
            }
            AccountType.AUTHLIB_INJECTOR -> {
                val valid = try { yggdrasil.validate(account) } catch (e: dev.verdant.core.net.NetworkException) { if (allowOffline) true else throw e }
                if (valid) account else yggdrasil.refresh(account).also { save(it) }
            }
        }
    }

    private suspend fun makeDefaultIfFirst(account: Account) {
        val s = settings.current()
        if (s.defaultAccountId == null || dao.get(s.defaultAccountId) == null) setDefault(account.id)
    }

    private suspend fun save(a: Account) {
        val secret = cipher.encrypt(json.encodeToString(Secrets.serializer(), Secrets(a.accessToken, a.refreshToken, a.clientToken, a.xuid)))
        val order = dao.get(a.id)?.sortIndex ?: (dao.all().maxOfOrNull { it.sortIndex } ?: -1) + 1
        dao.upsert(
            AccountEntity(
                id = a.id, type = a.type.name, username = a.username, uuid = a.uuid, secret = secret,
                authServerUrl = a.authServerUrl, authServerName = a.authServerName,
                skinPath = a.skinPath, capePath = a.capePath, slimModel = a.slimModel,
                expiresAt = a.expiresAt, createdAt = a.createdAt, sortIndex = order,
            )
        )
    }

    private fun AccountEntity.toModel(): Account {
        val type = runCatching { AccountType.valueOf(type) }.getOrDefault(AccountType.OFFLINE)
        val secrets = cipher.decrypt(secret)?.let { runCatching { json.decodeFromString(Secrets.serializer(), it) }.getOrNull() }
        return Account(
            id = id, type = type, username = username, uuid = uuid,
            accessToken = secrets?.accessToken ?: if (type == AccountType.OFFLINE) "0" else "",
            refreshToken = secrets?.refreshToken, clientToken = secrets?.clientToken, xuid = secrets?.xuid,
            authServerUrl = authServerUrl, authServerName = authServerName,
            skinPath = skinPath?.takeIf { File(it).isFile }, capePath = capePath?.takeIf { File(it).isFile },
            slimModel = slimModel, expiresAt = expiresAt, createdAt = createdAt,
        )
    }
}

/** Skin file checks. */
object Skins {
    /** Width and height from a PNG's IHDR chunk, or null if [bytes] isn't a PNG. */
    fun pngSize(bytes: ByteArray): Pair<Int, Int>? {
        val sig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        if (bytes.size < 24 || !bytes.copyOfRange(0, 8).contentEquals(sig)) return null
        fun int(at: Int) = ((bytes[at].toInt() and 0xff) shl 24) or ((bytes[at + 1].toInt() and 0xff) shl 16) or
            ((bytes[at + 2].toInt() and 0xff) shl 8) or (bytes[at + 3].toInt() and 0xff)
        return int(16) to int(20)
    }

    fun isCapeSize(w: Int, h: Int) = (w == 22 && h == 17) || (w >= 64 && w % 64 == 0 && h * 2 == w)
}
