package me.rerere.ai.provider

import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

/**
 * Represents a single API key entry in a provider's key pool.
 *
 * Note: 这里写的是明文 `key`，加密发生在 app 层的落盘边界 ——
 * `SettingsStore` 的 `PROVIDERS` / `KEY_POOLS` 两个字段用 `SecretFields` 的
 * `sealKeyPools` / `unsealKeyPools`（Android Keystore AES-GCM，`SecretCipher`）加解密，
 * 所以 DataStore 文件里看到的是 `v1:` 开头的密文，内存里是明文。
 * ai 模块因此不需要知道加密这件事，也不需要 Android 依赖。
 */
@Serializable
data class ApiKeyEntry(
    val id: Uuid = Uuid.random(),
    val name: String = "",
    val enabled: Boolean = true,
    val exportable: Boolean = true,
    val key: String = "",
)

/**
 * Routing strategy for selecting keys within a provider's key pool.
 */
@Serializable
enum class KeyPoolStrategy {
    /**
     * Stays on the currently working key continuously. Only switches to another key
     * when the current one fails, avoiding returning to errored keys unless all options are exhausted.
     * (Default strategy)
     */
    STICKY_UNTIL_FAILURE,

    /**
     * Always attempts keys in priority order (first in list).
     * If higher-priority keys fail or rate-limit, fails over to lower keys.
     * Returns to primary key once cooldown expires.
     */
    PRIORITY_FAILOVER,

    /**
     * Cycles across available healthy keys on each request to distribute volume
     * and avoid hitting rate limits.
     */
    ROUND_ROBIN,
}

/**
 * Configuration for a provider's key pool routing behavior.
 */
@Serializable
data class KeyPoolConfig(
    val strategy: KeyPoolStrategy = KeyPoolStrategy.STICKY_UNTIL_FAILURE,
)


