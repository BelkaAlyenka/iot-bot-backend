package io.github.belkaalyenka.video

import io.github.belkaalyenka.config.AppConfig
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

class ClipTooLargeException(message: String) : Exception(message)
class EmptyClipException(message: String) : Exception(message)

@Serializable
data class SavedClip(
    val name: String,
    val device: String,
    val sizeBytes: Long,
    val durationSec: Double?,
    val savedAt: Long,
    val contentType: String
)

@Serializable
data class ClipsResponse(val clips: List<SavedClip>, val usageBytes: Long, val budgetBytes: Long)

object ClipStorage {

    private val logger = LoggerFactory.getLogger(ClipStorage::class.java)
    private val dir: Path = Path.of(AppConfig.clipDir)
    private val clips = CopyOnWriteArrayList<SavedClip>()
    private val safeName = Regex("[A-Za-z0-9._-]{1,80}")

    val allowedExtensions = setOf("mp4", "webm", "avi", "mjpeg", "mjpg", "jpg", "jpeg")

    init {
        runCatching {
            Files.createDirectories(dir)
            Files.list(dir).use { stream ->
                stream.filter { Files.isRegularFile(it) }
                    .filter { it.fileName.toString().substringAfterLast('.', "").lowercase() in allowedExtensions }
                    .forEach { p ->
                        val n = p.fileName.toString()
                        clips.add(
                            SavedClip(
                                n, "unknown", Files.size(p), null,
                                Files.getLastModifiedTime(p).toMillis(), contentTypeOf(n)
                            )
                        )
                    }
            }
            clips.sortByDescending { it.savedAt }
            if (clips.isNotEmpty()) logger.info("🎞 Клипов восстановлено с диска: ${clips.size}")
        }.onFailure { logger.warn("⚠️ Папка клипов недоступна: ${it.message}") }
    }

    fun all(): List<SavedClip> = clips.toList()

    fun usage(): Long = clips.sumOf { it.sizeBytes }

    fun file(name: String): Path? {
        if (!safeName.matches(name) || name.contains("..")) return null
        if (name.substringAfterLast('.', "").lowercase() !in allowedExtensions) return null
        val p = dir.resolve(name).normalize()
        return if (p.startsWith(dir) && Files.exists(p)) p else null
    }

    /** Пишем потоком: память O(64 КБ) независимо от размера клипа. */
    suspend fun saveStreaming(
        device: String,
        rawName: String?,
        durationSec: Double?,
        channel: ByteReadChannel,
        maxBytes: Long
    ): SavedClip = withContext(Dispatchers.IO) {
        val name = uniqueName(rawName)
        Files.createDirectories(dir)
        val target = dir.resolve(name)
        val buf = ByteArray(64 * 1024)
        var total = 0L

        try {
            Files.newOutputStream(target).use { out ->
                while (true) {
                    val read = channel.readAvailable(buf, 0, buf.size)
                    if (read == -1) break
                    if (read == 0) continue
                    total += read
                    if (total > maxBytes) {
                        throw ClipTooLargeException("Клип превышает лимит $maxBytes Б")
                    }
                    out.write(buf, 0, read)
                }
            }
            if (total == 0L) throw EmptyClipException("Пустой клип")
        } catch (e: Exception) {
            runCatching { Files.deleteIfExists(target) }
            runCatching { channel.cancel(null) }
            throw e
        }

        val clip = SavedClip(name, device, total, durationSec, System.currentTimeMillis(), contentTypeOf(name))
        clips.add(0, clip)
        evictIfNeeded()
        logger.info("🎞 Клип сохранён потоком: $name ($total Б) от $device")
        clip
    }

    fun delete(name: String): Boolean {
        val clip = clips.firstOrNull { it.name == name } ?: return false
        clips.remove(clip)
        runCatching { Files.deleteIfExists(dir.resolve(name)) }
        logger.info("🗑 Клип удалён: $name")
        return true
    }

    private fun evictIfNeeded() {
        while (usage() > AppConfig.clipBudgetBytes && clips.size > 1) {
            val oldest = clips.minByOrNull { it.savedAt } ?: break
            logger.warn("♻️ Бюджет хранилища превышен — удаляю ${oldest.name}")
            delete(oldest.name)
        }
    }

    private fun uniqueName(raw: String?): String {
        val base = raw?.trim()?.takeIf { safeName.matches(it) && !it.contains("..") }
            ?: "clip_${System.currentTimeMillis()}.mjpeg"
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val ext = if (dot > 0) base.substring(dot) else ".mjpeg"
        var candidate = base
        var i = 1
        while (clips.any { it.name == candidate } || Files.exists(dir.resolve(candidate))) {
            candidate = "${stem}_$i$ext"; i++
        }
        return candidate
    }

    private fun contentTypeOf(name: String): String =
        when (name.substringAfterLast('.', "").lowercase()) {
            "mp4" -> "video/mp4"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mjpeg", "mjpg" -> "video/x-motion-jpeg"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "application/octet-stream"
        }
}
