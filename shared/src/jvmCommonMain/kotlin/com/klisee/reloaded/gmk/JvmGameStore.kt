package com.klisee.reloaded.gmk

import java.io.File

class FilePickedFile(val file: File) : PickedFile {
    override val name: String get() = file.name
    override fun readBytes(): ByteArray = file.readBytes()
}

fun PickedFile.requireJvmFile(): File =
    (this as? FilePickedFile)?.file ?: error(tr("Archivo no válido en JVM: $name", "Invalid file on JVM: $name", "Arquivo inválido na JVM: $name"))

class JvmGameStore(private val delegate: GameRepository) : GameStore {
    override fun status(): GameStatus = when (val status = delegate.status()) {
        GameRepository.Status.Missing -> GameStatus.Missing
        is GameRepository.Status.Ready -> GameStatus.Ready(
            status.exe,
            status.version,
            status.installedAt,
            status.sizeBytes,
        )
    }

    override fun prepare() = delegate.prepare()

    override suspend fun importZip(
        file: PickedFile,
        onProgress: ((Int) -> Unit)?,
        onLog: ((String) -> Unit)?,
    ): Result<Unit> = delegate.importZip(
        file.requireJvmFile(),
        onProgress = onProgress ?: {},
        onLog = onLog ?: {},
    )

    override suspend fun deleteGame(): Result<Unit> = runCatching { delegate.deleteGame() }

    override fun saveSlots(): List<SaveSlot> = delegate.saveSlots().map {
        SaveSlot(it.index, it.name, it.seen, it.caught, it.place, it.spriteId, it.pkmnId)
    }

    override fun slotArt(slot: SaveSlot): SlotArt {
        val art = delegate.slotArt(slot.spriteId, slot.pkmnId)
        return SlotArt(art.portraitPath, art.pkmnPath, delegate.partyArt(slot.index), delegate.bigArt(slot.index))
    }

    override fun lastSlot(): Int? = delegate.lastSlot()
    override fun zibelanMode(): Boolean = delegate.zibelanMode()
    override fun skinOf(slot: Int): Int? = delegate.skinOf(slot)
    override fun pendingSkin(slot: Int): Int? = delegate.pendingSkin(slot)
    override fun skinAvailable(skin: Int): Boolean = delegate.skinAvailable(skin)
    override fun requestSkin(slot: Int, skin: Int) = delegate.requestSkin(slot, skin)
    override fun toolAvailable(): Boolean = delegate.toolAvailable()
    override fun requestTool() = delegate.requestTool()
    override fun skinPreview(skin: Int): String? = delegate.skinPreview(skin)
    override fun setZibelanMode(on: Boolean) = delegate.setZibelanMode(on)
    override fun zibelanCheck(): Int = delegate.zibelanCheck()

    override fun importSlot(file: PickedFile, index: Int): Result<Int> =
        delegate.importSlot(file.requireJvmFile(), index)

    override fun deleteSlot(index: Int): Result<Unit> = delegate.deleteSlot(index)

    override fun exportSlot(index: Int): Result<PickedFile> =
        delegate.exportSlot(index).map(::FilePickedFile)

    override fun exportSaves(): Result<PickedFile> =
        delegate.exportSaves().map(::FilePickedFile)

    override fun importSaves(file: PickedFile): Result<Int> =
        delegate.importSaves(file.requireJvmFile())

    override fun modsEnabled(): Boolean = delegate.modsEnabled()

    override fun mods(): List<ModEntry> = delegate.mods().map {
        ModEntry(it.id, it.name, it.version, it.author, it.description, it.enabled, it.nameEn, it.descriptionEn, it.namePt, it.descriptionPt)
    }

    override fun setModsEnabled(enabled: Boolean) = delegate.setModsEnabled(enabled)
    override fun contentModsEnabled(): Boolean = delegate.contentModsEnabled()
    override fun setContentModsEnabled(enabled: Boolean) = delegate.setContentModsEnabled(enabled)

    override fun setModEnabled(entry: ModEntry, enabled: Boolean): List<ModEntry> {
        val current = delegate.mods().firstOrNull { it.id == entry.id } ?: return emptyList()
        return delegate.setModEnabled(current, enabled).map {
            ModEntry(it.id, it.name, it.version, it.author, it.description, false, it.nameEn, it.descriptionEn, it.namePt, it.descriptionPt)
        }
    }

    override fun deleteMod(entry: ModEntry): Result<Unit> = delegate.deleteMod(entry.id)

    override fun importMod(file: PickedFile): Result<String> =
        delegate.importMod(file.requireJvmFile())

    override fun gameExeForExport(): Pair<String, ByteArray>? =
        delegate.gameExe()?.let { it.name to it.readBytes() }

    override fun isContentMod(entry: ModEntry): Boolean =
        delegate.isContentMod(java.io.File(delegate.gameDir, "mods/${entry.id}"))

    override fun savesMode(): String = runCatching { delegate.njSyncSaves() }.getOrDefault("original")

    override fun bringOriginalSaves(): Result<Int> = delegate.njBringOriginal()

    override fun logText(): String =
        runCatching { delegate.logFile.readText() }.getOrDefault(tr("No pude leer los logs.", "Couldn't read the logs.", "Não consegui ler os logs."))
}


actual suspend fun latestBlogPost(): Result<BlogPost?> =
    Blog.latest().map { post ->
        BlogPost(
            title = post.title,
            published = post.published,
            summary = post.summary,
            postUrl = post.postUrl,
            images = post.images,
            version = post.version,
            links = post.links.map { BlogLink(it.label, it.url) },
            publishedMillis = post.published?.let {
                runCatching { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(it)?.time }.getOrNull()
            },
        )
    }

actual suspend fun checkForUpdate(installed: String, abis: List<String>): Result<UpdateRelease?> =
    Update.check(installed, abis).map { release ->
        release?.let { UpdateRelease(it.version, it.pageUrl) }
    }

actual fun formatDate(millis: Long): String =
    java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(millis))

actual fun readLog(repo: GameStore): String {
    val logcat = runCatching {
        val process = ProcessBuilder("logcat", "-d", "-v", "brief", "-t", "60000")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        output.lineSequence()
            .filter { line -> line.contains("gm8emulator") && !line.contains("[overlay]") && !line.contains("[snd]") }
            .toList().takeLast(2500).joinToString("\n").trim()
    }.getOrNull()
    val kept = runCatching { repo.logText().takeLast(32_000) }.getOrNull()
    if (!logcat.isNullOrEmpty()) {
        return if (kept.isNullOrBlank()) logcat else tr("$logcat\n\n--- de antes de reiniciar ---\n$kept", "$logcat\n\n--- from before the restart ---\n$kept", "$logcat\n\n--- de antes da reinicialização ---\n$kept")
    }
    return kept?.takeLast(64_000)?.ifBlank { tr("Todavía no hay logs. Juega una vez para generarlos.", "No logs yet. Play once to generate them.", "Ainda não há logs. Jogue uma vez para gerá-los.") }
        ?: tr("No pude leer los logs.", "Couldn't read the logs.", "Não consegui ler os logs.")
}

