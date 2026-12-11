package me.rerere.rikkahub.pet

enum class PetMood { IDLE, WORKING, DONE, ERROR, TAP, DRAG, SLEEPING }

/** 不同素材包的动画命名不统一，这里做名称映射而不是要求作者改名。 */
fun PetPack.animationFor(mood: PetMood, tapRound: Int = 0): String? {
    val keys = animations.keys
    fun first(vararg names: String): String? =
        names.firstOrNull { name -> keys.any { it.equals(name, ignoreCase = true) } }
            ?.let { name -> keys.first { it.equals(name, ignoreCase = true) } }

    return when (mood) {
        PetMood.IDLE -> first("idle", "idle-wait", "roam", "roam-left", "simple")
            ?: keys.firstOrNull()

        PetMood.WORKING -> first(
            "working", "works", "thinking", "overtime", "deadline", "busy", "ultrathink"
        ) ?: first("idle", "idle-wait")

        PetMood.DONE -> first(
            "done-cheerful", "celebrate-starry", "offwork", "passed_long", "lgtm", "praise",
            "joy", "hello", "wave"
        ) ?: first("idle", "idle-wait")

        PetMood.ERROR -> first("error-frightened", "error", "fail", "bug", "notfound", "overflow")
            ?: first("idle", "idle-wait")

        PetMood.DRAG -> first(
            "drag", "react-drag", "carry-throw-start", "carry-throw-loop", "tickle-shy",
            "startle", "attention", "annoyed"
        ) ?: first("idle", "idle-wait")

        PetMood.TAP -> {
            val taps = listOf("tapleft", "tapright", "poke-wave", "tickle-shy", "tickle", "tapdesk", "praise", "wave", "joy", "hello", "coffee", "cherry", "duck", "lgtm")
                .mapNotNull { name -> keys.firstOrNull { it.equals(name, ignoreCase = true) } }
                .distinct()
            taps.getOrNull(tapRound % taps.size.coerceAtLeast(1))
                ?: first("attention", "idle")
        }

        PetMood.SLEEPING -> first("sleep-loop", "sleeping", "sleep", "sleep-enter")
            ?: first("idle", "idle-wait")
    }
}
