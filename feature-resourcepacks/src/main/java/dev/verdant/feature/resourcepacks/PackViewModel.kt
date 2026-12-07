package dev.verdant.feature.resourcepacks

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.packs.Lang
import dev.verdant.core.packs.PackFormat
import dev.verdant.core.packs.PackInstaller
import dev.verdant.core.packs.PackProject
import dev.verdant.core.packs.PackStore
import dev.verdant.core.packs.SoundAsset
import dev.verdant.core.packs.SoundIndex
import dev.verdant.core.packs.VanillaJar
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.studio.PixelImage
import dev.verdant.studio.Png
import dev.verdant.studio.TexRect
import dev.verdant.studio.TextureEditor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import javax.inject.Inject

data class Msg(@StringRes val id: Int, val args: List<Any> = emptyList(), val text: String? = null)

/** An installed vanilla version the pack creator can start from (its jar is on the device). */
data class BaseVersion(val id: String, val format: PackFormat?)

/** The texture open in the editor. */
data class OpenTexture(val path: String, val frames: Int, val frameHeight: Int, val meta: String?, val changed: Boolean)

data class PackUi(
    val busy: Boolean = false,
    val message: Msg? = null,
    val projects: List<PackProject.Meta> = emptyList(),
    val versions: List<BaseVersion>? = null,
    val current: PackProject.Meta? = null,
    /** The base version's jar is missing (deleted since the pack was made). */
    val jarMissing: Boolean = false,
    val textures: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val changedTextures: Set<String> = emptySet(),
    val sounds: List<SoundAsset> = emptyList(),
    val changedSounds: Set<String> = emptySet(),
    val languages: List<String> = emptyList(),
    val lang: String = "en_us",
    val legacyLang: Boolean = false,
    val baseStrings: Map<String, String> = emptyMap(),
    val packStrings: Map<String, String> = emptyMap(),
    val itemModels: List<String> = emptyList(),
    val canMakeModels: Boolean = false,
    val texture: OpenTexture? = null,
    val frame: Int = 0,
    val revision: Int = 0,
    val instances: List<Instance> = emptyList(),
)

@HiltViewModel
class PackViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: LauncherPaths,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val store = PackStore(File(paths.root, "resourcepack-projects"))
    private var project: PackProject? = null
    private var jar: VanillaJar? = null
    val editor = TextureEditor(PixelImage(16, 16))

    private val _ui = MutableStateFlow(PackUi())
    val ui: StateFlow<PackUi> = _ui.asStateFlow()
    val instanceList: StateFlow<List<Instance>> = instances.instances.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init { refreshProjects() }

    fun dismissMessage() = _ui.update { it.copy(message = null) }
    fun changed() = _ui.update { it.copy(revision = it.revision + 1) }

    private fun refreshProjects() = viewModelScope.launch(Dispatchers.IO) { _ui.update { it.copy(projects = store.all().map { p -> p.meta }) } }

    /** Installed vanilla versions with a client jar, each with its pack format read from the jar. */
    fun loadVersions() = run {
        val list = paths.versions.listFiles().orEmpty().filter { d ->
            val json = File(d, "${d.name}.json")
            File(d, "${d.name}.jar").isFile && json.isFile &&
                runCatching { "inheritsFrom" !in Json.parseToJsonElement(json.readText()).jsonObject }.getOrDefault(false)
        }.sortedByDescending { it.lastModified() }.map { d ->
            BaseVersion(d.name, runCatching { java.util.zip.ZipFile(File(d, "${d.name}.jar")).use { PackFormat.fromJar(it) } }.getOrNull())
        }
        _ui.update { it.copy(versions = list) }
    }

    fun create(name: String, description: String, version: BaseVersion, icon: ByteArray?) = run {
        val format = version.format ?: return@run say(Msg(R.string.packs_no_format, listOf(version.id)))
        val p = store.create(name, description, version.id, format)
        icon?.let { setIconOn(p, it) }
        refreshProjects()
        openNow(p)
    }

    fun open(id: String) = run { store.get(id)?.let { openNow(it) } }

    fun closeProject() {
        jar?.close(); jar = null; project = null
        _ui.update { it.copy(current = null, texture = null, textures = emptyList(), sounds = emptyList()) }
        refreshProjects()
    }

    fun delete(id: String) = run { if (project?.meta?.id == id) withContext(Dispatchers.Main) { closeProject() }; store.delete(id); refreshProjects() }

    private suspend fun openNow(p: PackProject) {
        jar?.close()
        project = p
        val m = p.meta
        val jarFile = paths.clientJar(m.versionId)
        val j = if (jarFile.isFile) runCatching { VanillaJar(jarFile) }.getOrNull() else null
        jar = j
        val english = j?.english()
        val langs = (listOf(english?.code ?: "en_us") + SoundIndexLangs.codes(paths.assets, paths.versionJson(m.versionId), english?.legacy == true)).distinct()
        _ui.update {
            it.copy(
                current = m, jarMissing = j == null,
                textures = j?.textures.orEmpty(), categories = j?.categories.orEmpty(),
                sounds = SoundIndex.sounds(paths.assets, paths.versionJson(m.versionId)),
                languages = langs, legacyLang = english?.legacy ?: !p.format.flattened,
                canMakeModels = j?.itemModelParent(false) != null,
            )
        }
        refreshPack()
        loadLang(english?.code ?: "en_us")
    }

    private fun refreshPack() {
        val p = project ?: return
        _ui.update { it.copy(current = p.meta, changedTextures = p.changedTextures().toSet(), changedSounds = p.changedSounds().toSet(), itemModels = p.itemModels()) }
    }

    // Pack details --------------------------------------------------------------------------------
    fun updateDetails(name: String, description: String) = run {
        val p = project ?: return@run
        p.writeMeta(p.meta.copy(name = name.trim().ifEmpty { p.meta.name }.take(48), description = description.take(200), updatedAt = System.currentTimeMillis()))
        refreshPack()
    }

    fun setIcon(bytes: ByteArray) = run { project?.let { setIconOn(it, bytes); refreshPack() } }

    /** Pack icons are square PNGs; any picture is cropped to a square and scaled to 128×128. */
    private fun setIconOn(p: PackProject, bytes: ByteArray) {
        val src = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return say(Msg(R.string.packs_not_image))
        val side = minOf(src.width, src.height)
        val sq = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = android.graphics.Bitmap.createScaledBitmap(sq, 128, 128, side < 128)
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        p.setIcon(out.toByteArray())
    }

    fun icon(meta: PackProject.Meta): File = File(File(paths.root, "resourcepack-projects/${meta.id}"), "pack/pack.png")

    // Textures ------------------------------------------------------------------------------------
    /** PNG bytes of [path]: the pack's version if changed, else the game's. */
    fun textureBytes(path: String): ByteArray? = project?.texture(path) ?: jar?.texture(path)

    fun openTexture(path: String) = run {
        val p = project ?: return@run
        val bytes = textureBytes(path) ?: return@run
        val img = Png.decode(bytes) ?: return@run say(Msg(R.string.packs_not_image))
        val meta = if (p.texture(path) != null) File(p.textureFile(path).path + ".mcmeta").takeIf { it.isFile }?.readText() else jar?.textureMeta(path)
        val animated = meta?.contains("\"animation\"") == true
        val fh = if (animated && img.height > img.width && img.height % img.width == 0) img.width else img.height
        withContext(Dispatchers.Main) {
            editor.load(img)
            editor.frame = if (img.height / fh > 1) TexRect(0, 0, img.width, fh) else null
            _ui.update { it.copy(texture = OpenTexture(path, img.height / fh, fh, meta, p.texture(path) != null), frame = 0) }
            changed()
        }
    }

    fun setFrame(i: Int) {
        val t = _ui.value.texture ?: return
        editor.frame = TexRect(0, i * t.frameHeight, editor.image.width, t.frameHeight)
        _ui.update { it.copy(frame = i) }; changed()
    }

    fun closeTexture() = _ui.update { it.copy(texture = null) }

    fun saveTexture() = run {
        val p = project ?: return@run
        val t = _ui.value.texture ?: return@run
        p.saveTexture(t.path, Png.encode(editor.image), t.meta)
        refreshPack()
        _ui.update { it.copy(texture = t.copy(changed = true)) }
        say(Msg(R.string.packs_texture_saved, listOf(t.path.substringAfterLast('/'))))
    }

    fun revertTexture(path: String) = run {
        project?.revertTexture(path); refreshPack()
        if (_ui.value.texture?.path == path) withContext(Dispatchers.Main) { _ui.update { it.copy(texture = null) } }
    }

    /** Replaces the open texture with a picture of the same size (an imported PNG). */
    fun importTexture(bytes: ByteArray) {
        val img = Png.decode(bytes) ?: return say(Msg(R.string.packs_not_image))
        if (img.width != editor.image.width || img.height != editor.image.height) return say(Msg(R.string.packs_wrong_size, listOf(editor.image.width, editor.image.height)))
        editor.replace(img); changed()
    }

    // Sounds --------------------------------------------------------------------------------------
    /** The file to play for [s]: the pack's replacement or the downloaded vanilla sound. */
    fun soundFile(s: SoundAsset): File? = project?.soundFile(s.path)?.takeIf { it.isFile } ?: s.file(paths.assets).takeIf { it.isFile }

    fun replaceSound(path: String, bytes: ByteArray) = run {
        val p = project ?: return@run
        if (runCatching { p.replaceSound(path, bytes) }.isFailure) return@run say(Msg(R.string.packs_not_ogg))
        refreshPack(); say(Msg(R.string.packs_sound_replaced, listOf(path.substringAfterLast('/'))))
    }

    fun revertSound(path: String) = run { project?.revertSound(path); refreshPack() }

    // Languages -----------------------------------------------------------------------------------
    fun loadLang(code: String) = run {
        val p = project ?: return@run
        val legacy = _ui.value.legacyLang
        val english = jar?.english()
        val base = if (code == english?.code) english.entries
            else SoundIndexLangs.read(paths.assets, paths.versionJson(p.meta.versionId), code, legacy) ?: english?.entries.orEmpty()
        _ui.update { it.copy(lang = code, baseStrings = base, packStrings = p.lang(code, legacy).entries) }
    }

    fun setString(key: String, value: String?) = run {
        val p = project ?: return@run
        val u = _ui.value
        val next = u.packStrings.toMutableMap().apply { if (value == null || value == u.baseStrings[key]) remove(key) else put(key, value) }
        p.saveLang(Lang(u.lang, u.legacyLang, next))
        _ui.update { it.copy(packStrings = next) }
    }

    // Item models ---------------------------------------------------------------------------------
    fun saveItemModel(item: String, handheld: Boolean, texture: String) = run {
        val p = project ?: return@run
        val parent = jar?.itemModelParent(handheld) ?: return@run say(Msg(R.string.packs_models_unsupported))
        runCatching { p.saveItemModel(item.trim().lowercase(), parent, texture.removeSuffix(".png")) }.onFailure { return@run say(Msg(R.string.packs_model_bad_name)) }
        refreshPack(); say(Msg(R.string.packs_model_saved, listOf(item)))
    }

    fun deleteItemModel(item: String) = run { project?.deleteItemModel(item); refreshPack() }

    /** Item names the game has models for, to choose from. */
    fun vanillaItems(): List<String> = jar?.itemModels.orEmpty()

    // Export, install, test -----------------------------------------------------------------------
    /** Builds the zip in the cache folder (for sharing or saving). */
    suspend fun exportZip(): File? = withContext(Dispatchers.IO) {
        val p = project ?: return@withContext null
        File(context.cacheDir, "packs").apply { deleteRecursively() }.let { File(it, p.zipName()) }.also { p.export(it) }
    }

    fun installTo(instance: Instance, enable: Boolean) = run {
        val p = project ?: return@run
        val zip = exportZip() ?: return@run
        val dir = instances.gameDirFor(instance, settings.current().game)
        PackInstaller.install(dir, zip, p.format, enable)
        say(Msg(if (enable) R.string.packs_installed_on else R.string.packs_installed, listOf(instance.name)))
    }

    /**
     * Prepares the test instance for this pack's version ("Pack test <version>", its own game
     * folder) with the pack installed and turned on, then hands its id to [onReady] to launch.
     */
    fun prepareTest(onReady: (String) -> Unit) = run {
        val p = project ?: return@run
        val v = p.meta.versionId
        val id = "pack-test-" + v.lowercase().replace(Regex("[^a-z0-9._-]"), "-")
        var inst = instances.create("Pack test $v", v, v, LoaderType.VANILLA, null, id = id)
        if (inst.settings.versionIsolation != true) inst = instances.update(inst.id) { it.copy(settings = it.settings.copy(versionIsolation = true)) } ?: inst
        val zip = exportZip() ?: return@run
        PackInstaller.install(instances.gameDirFor(inst, settings.current().game), zip, p.format, enable = true)
        withContext(Dispatchers.Main) { onReady(inst.id) }
    }

    private fun say(m: Msg) = _ui.update { it.copy(message = m) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            _ui.update { it.copy(busy = true) }
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                say(Msg(R.string.packs_error, text = e.message ?: e.toString()))
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    override fun onCleared() { jar?.close() }
}

/** Other languages come from the version's asset index (downloaded with the game). */
internal object SoundIndexLangs {
    private fun objects(assets: File, versionJson: File) = runCatching {
        val id = Json.parseToJsonElement(versionJson.readText()).jsonObject["assetIndex"]!!.jsonObject["id"]!!.jsonPrimitive.content
        Json.parseToJsonElement(File(assets, "indexes/$id.json").readText()).jsonObject["objects"]!!.jsonObject
    }.getOrNull()

    fun codes(assets: File, versionJson: File, legacy: Boolean): List<String> {
        val ext = if (legacy) ".lang" else ".json"
        return objects(assets, versionJson)?.keys.orEmpty().filter { it.startsWith("minecraft/lang/") && it.endsWith(ext) }
            .map { it.removePrefix("minecraft/lang/").removeSuffix(ext) }.sorted()
    }

    fun read(assets: File, versionJson: File, code: String, legacy: Boolean): Map<String, String>? {
        val ext = if (legacy) ".lang" else ".json"
        val hash = objects(assets, versionJson)?.get("minecraft/lang/$code$ext")?.jsonObject?.get("hash")?.jsonPrimitive?.content ?: return null
        val f = File(assets, "objects/${hash.take(2)}/$hash").takeIf { it.isFile } ?: return null
        return if (legacy) Lang.parseLegacy(f.readText()) else Lang.parseJson(f.readText())
    }
}
