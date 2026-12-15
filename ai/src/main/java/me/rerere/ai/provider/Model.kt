package me.rerere.ai.provider

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

@Serializable
data class Model(
    val modelId: String = "",
    val displayName: String = "",
    val id: Uuid = Uuid.random(),
    val type: ModelType = ModelType.CHAT,
    val customHeaders: List<CustomHeader> = emptyList(),
    val customBodies: List<CustomBody> = emptyList(),
    val inputModalities: List<Modality> = listOf(Modality.TEXT),
    val outputModalities: List<Modality> = listOf(Modality.TEXT),
    val abilities: List<ModelAbility> = emptyList(),
    val tools: Set<BuiltInTools> = emptySet(),
    val providerOverwrite: ProviderSetting? = null,
    // 上下文窗口大小(token)
    val contextLength: Int = 1_000_000,
    // 自定义价格（每百万 token），统计页按它算钱
    val price: ModelPrice = ModelPrice(),
)

/**
 * 模型的自定义价格，单位是「每百万 token」，货币由用户自己统一。
 *
 * 五项全 0 表示没设价格，统计页不显示这个模型的金额。
 * 缓存写入目前没有单独记 token（只有 cachedTokens = 缓存读取），所以 [cacheWrite] 先存着不用。
 */
@Serializable
data class ModelPrice(
    val input: Double = 0.0,
    val inputCache: Double = 0.0,
    val output: Double = 0.0,
    val cacheWrite: Double = 0.0,
    val cacheRead: Double = 0.0,
) {
    val isEmpty: Boolean
        get() = input == 0.0 && inputCache == 0.0 && output == 0.0 && cacheWrite == 0.0 && cacheRead == 0.0

    /** promptTokens 含 cachedTokens；缓存读取优先用 [cacheRead]，没填就用 [inputCache]。 */
    fun costOf(promptTokens: Long, cachedTokens: Long, completionTokens: Long): Double {
        val cacheReadTokens = cachedTokens.coerceIn(0L, promptTokens.coerceAtLeast(0L))
        val missTokens = (promptTokens - cacheReadTokens).coerceAtLeast(0L)
        val readPrice = if (cacheRead > 0.0) cacheRead else inputCache
        return (missTokens * input + cacheReadTokens * readPrice + completionTokens * output) / 1_000_000.0
    }
}

/**
 * 按空格分隔的关键词筛选模型：忽略大小写，每个关键词都要命中模型 ID 或显示名称的一部分，
 * 关键词之间不要求顺序。没有关键词时返回原列表。
 */
fun List<Model>.filterByKeywords(query: String): List<Model> {
    val keywords = query.split(" ").filter { it.isNotBlank() }
    if (keywords.isEmpty()) return this
    return filter { model ->
        keywords.all { keyword ->
            model.modelId.contains(keyword, ignoreCase = true) ||
                model.displayName.contains(keyword, ignoreCase = true)
        }
    }
}

@Serializable
enum class ModelType {
    CHAT,
    IMAGE,
    EMBEDDING,
}

@Serializable
enum class Modality {
    TEXT,
    IMAGE,
}

@Serializable
enum class ModelAbility {
    TOOL,
    REASONING,
}

// 模型(提供商)提供的内置工具选项
@Serializable
sealed class BuiltInTools {
    // https://ai.google.dev/gemini-api/docs/google-search?hl=zh-cn
    @Serializable
    @SerialName("search")
    data object Search : BuiltInTools()

    // https://ai.google.dev/gemini-api/docs/url-context?hl=zh-cn
    @Serializable
    @SerialName("url_context")
    data object UrlContext : BuiltInTools()

    @Serializable
    @SerialName("image_generation")
    data object ImageGeneration : BuiltInTools()
}
