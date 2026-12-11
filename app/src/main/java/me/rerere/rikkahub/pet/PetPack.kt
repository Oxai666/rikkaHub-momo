package me.rerere.rikkahub.pet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.InputStream

@Serializable
data class PetSize(
    val w: Int = 0,
    val h: Int = 0,
)

@Serializable
data class PetRect(
    val x: Float = 0f,
    val y: Float = 0f,
    val w: Float = 0f,
    val h: Float = 0f,
) {
    val isEmpty: Boolean get() = w <= 0f || h <= 0f
}

@Serializable
data class PetFrame(
    val i: Int = 0,
    val ms: Int = 100,
)

@Serializable
data class PetAnimation(
    val sheet: String = "",
    @SerialName("frameW") val frameWidth: Int = 0,
    @SerialName("frameH") val frameHeight: Int = 0,
    val cols: Int = 1,
    val loop: Boolean = true,
    val box: PetRect? = null,
    val frames: List<PetFrame> = emptyList(),
)

@Serializable
data class PetPack(
    val schema: Int = 1,
    val id: String = "",
    val name: String = "",
    val author: String = "",
    val license: String = "",
    val source: String = "",
    val pixelArt: Boolean = false,
    val scale: Float = 1f,
    val canvas: PetSize = PetSize(),
    val anchor: PetRect? = null,
    val contentBox: PetRect? = null,
    val animations: Map<String, PetAnimation> = emptyMap(),
)

/**
 * 素材包只从 assets/pets 读取；不复制到 files，避免同一份几十 MB 的贴图存两遍。
 * 以后加导入功能时，只需在这里增加一个 files 目录即可。
 */
class PetPackRepository(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Volatile
    private var cachedPacks: List<PetPack>? = null

    fun packs(): List<PetPack> {
        cachedPacks?.let { return it }
        val result = runCatching {
            context.assets.list("pets").orEmpty()
                .sorted()
                .mapNotNull { dir -> load(dir) }
                .sortedBy { it.name }
        }.getOrDefault(emptyList())
        cachedPacks = result
        return result
    }

    fun pack(id: String?): PetPack? {
        val all = packs()
        if (!id.isNullOrBlank()) {
            all.firstOrNull { it.id == id }?.let { return it }
        }
        return all.firstOrNull { it.id == DEFAULT_PACK_ID } ?: all.firstOrNull()
    }

    private companion object {
        const val DEFAULT_PACK_ID = "user-longniang"
    }

    fun openSheet(pack: PetPack, animation: PetAnimation): InputStream? =
        runCatching { context.assets.open("pets/${pack.id}/${animation.sheet}") }.getOrNull()

    fun decodeSheet(pack: PetPack, animation: PetAnimation): Bitmap? {
        if (animation.sheet.isBlank()) return null
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return openSheet(pack, animation)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun load(dir: String): PetPack? = runCatching {
        val text = context.assets.open("pets/$dir/pack.json").bufferedReader().use { it.readText() }
        json.decodeFromString<PetPack>(text).let { pack ->
            if (pack.animations.isEmpty()) null else pack.copy(id = pack.id.ifBlank { dir })
        }
    }.getOrNull()
}
