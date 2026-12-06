package me.rerere.ai.util

import kotlin.uuid.Uuid
import me.rerere.ai.provider.ApiKeyEntry
import me.rerere.ai.provider.KeyPoolStrategy

/**
 * provider 的「密钥池」钩子。
 *
 * 为什么要这一层：密钥池的数据（名字、顺序、策略）存在 app 模块的 Settings 里，
 * 而 provider 在 ai 模块 —— ai 不能反向依赖 app。所以这里留一个 lookup 钩子，
 * 由 app 在启动时注入「providerId → 该 provider 的密钥列表」。
 *
 * 未注入或池为空时，[KeyRoulette] 会回退到原来的 `apiKey` 字符串行为，
 * 老配置与单 key 用户完全不受影响。
 */
object KeyPoolRegistry {

    /** providerId（Uuid 的字符串形式）→ 该 provider 的密钥池；返回 null 表示没配池。 */
    @Volatile
    var lookup: ((providerId: String) -> List<ApiKeyEntry>?)? = null

    /** 路由策略；未注入时用默认（粘住当前可用的 key）。 */
    @Volatile
    var strategyOf: ((providerId: String) -> KeyPoolStrategy)? = null

    fun poolOf(providerId: String): List<ApiKeyEntry>? {
        val all = lookup?.invoke(providerId) ?: return null
        if (all.isEmpty()) return null
        // 池已配置但可能一个都没启用：返回空列表，调用方必须报错而不是回退旧 apiKey
        return all.filter { it.enabled && it.key.isNotBlank() }
    }

    fun strategyFor(providerId: String): KeyPoolStrategy =
        strategyOf?.invoke(providerId) ?: KeyPoolStrategy.STICKY_UNTIL_FAILURE
}

/**
 * 按策略从池里挑一个 key。
 *
 * - [KeyPoolStrategy.STICKY_UNTIL_FAILURE]：粘住上次用的那个；上次失效（被禁用/被删）才换下一个。
 * - [KeyPoolStrategy.PRIORITY_FAILOVER]：轮询 —— 每次请求往后挪一格，循环轮转。
 * - [KeyPoolStrategy.ROUND_ROBIN]：随机 —— 每次从可用密钥里随机挑一个。
 *
 * 这里不记录健康状态与冷却（那需要跨进程持久化与失败上报）；
 * 只按「列表顺序 + 轮转指针」做选择，够用且行为可预测。
 */
internal object KeyPoolPicker {

    /** providerId → 轮转指针 */
    private val cursors = HashMap<String, Int>()

    @Synchronized
    fun pick(pool: List<ApiKeyEntry>, providerId: String, strategy: KeyPoolStrategy): ApiKeyEntry {
        if (pool.size == 1) return pool.first()
        return when (strategy) {
            // 粘住当前这个，只有它被删/被禁用（池变了）才会换
            KeyPoolStrategy.STICKY_UNTIL_FAILURE -> {
                val cursor = cursors[providerId] ?: 0
                pool.getOrNull(cursor % pool.size) ?: pool.first()
            }

            // 轮询：每次往后挪一格，循环轮转
            KeyPoolStrategy.PRIORITY_FAILOVER -> {
                val next = ((cursors[providerId] ?: 0) + 1) % pool.size
                cursors[providerId] = next
                pool[next]
            }

            // 随机
            KeyPoolStrategy.ROUND_ROBIN -> pool.random()
        }
    }

    /** 用户改了池内容后重置指针，避免指向已删除的条目。 */
    @Synchronized
    fun forget(providerId: String) {
        cursors.remove(providerId)
    }
}

/** 供 app 层在池变更时调用，重置轮转指针。 */
fun resetKeyPoolCursor(providerId: String) = KeyPoolPicker.forget(providerId)
