package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.root.RootShell

/**
 * 以 root 身份跑 shell 命令。
 *
 * 和 `shizuku_exec` 的区别：那个拿到的是 shell UID（等同 `adb shell`，不是 root），
 * 这个直接走 `su -c`，能碰系统分区、能改别的应用数据、能读写 /data。
 * 也就意味着它比 Shizuku 危险一档，所以：
 *
 *  - 每次调用都要用户点确认（YOLO 打开时除外）。Ultra 侧靠 ToolApprovalDefaults 的
 *    ALWAYS_ASK 表统一管，BDCC 没有那张表，审批声明写在工具上，语义一致
 *  - `command` 在这里不做静态过滤，但会被 chat 工具表那一层的中央闸门拦
 *    （ChatToolFactory 装配时统一包的 guardHardline → HardlineCommandGuard.checkToolParsed，
 *    root_shell 已登记进 SHELL_COMMAND_TOOLS）
 *  - 只有助手级开关 [me.rerere.rikkahub.data.ai.tools.LocalToolOption.Root] 打开时才注册
 *
 * su 不存在时不抛异常，返回结构化错误，让模型知道是环境问题而不是命令写错。
 */
fun rootShellTool(): Tool = Tool(
    name = "root_shell",
    // Ultra 侧靠 ToolApprovalDefaults.ALWAYS_ASK 里的 root_shell 一条统一管；
    // BDCC 没有那张表，审批声明写回工具本身，语义一致。
    needsApproval = { true },
    description = """
        Run a shell command as root via su. Returns exit_code, timed_out, stdout and stderr.
        Use it for things a normal app or the shell user cannot do: writing /system or /data,
        inspecting other packages' private data, changing kernel parameters, controlling services.
        Requires the device to be rooted (Magisk / KernelSU / APatch) and the assistant's
        Root tool toggle to be on. Prefer shizuku_exec when shell UID is enough — root is a
        bigger hammer than most tasks need.
        Note: on Android 14+, `dumpsys activity activities` no longer prints `mResumedActivity`;
        grep for `topResumedActivity` instead.
    """.trimIndent().replace("\n", " "),
    // 这段会进 system prompt（ChatRequestFactory 会遍历所有工具拼一遍）。
    // description 说明「这工具干什么」，systemPrompt 说明「什么时候不该用」——
    // uid 0 没有撤销，模型很容易把「某条命令失败了」处理成「那就上 root」。
    systemPrompt = { _, _ ->
        """
        ROOT ACCESS (`root_shell`)
        This tool runs commands as uid 0. It is not a sandbox and there is no undo.
        · Prefer ordinary tools first. Use root_shell only when the task genuinely requires
          root: writing /system or /data, reading another app's private data, changing kernel
          parameters, controlling system services.
        · Do NOT use it just to make a failing command pass. If a normal tool rejects something,
          report the rejection instead of escalating.
        · Do not touch /system, /vendor, /boot or /data/adb (bootloop risk) unless the user
          explicitly asked for that exact change and understands the risk.
        · Before a destructive multi-step operation, state what will change and confirm first.
        · Each call prompts the user for approval. Batch related commands into one call
          rather than asking repeatedly.
        """.trimIndent()
    },
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("command", buildJsonObject {
                    put("type", "string")
                    put("description", "Shell command to run as root, e.g. 'id' or 'ls /data/data'")
                })
                put("timeout_ms", buildJsonObject {
                    put("type", "integer")
                    put(
                        "description",
                        "Timeout in milliseconds. Default ${RootShell.defaultTimeoutMs}, " +
                            "max ${RootShell.maxTimeoutMs}."
                    )
                })
            },
            required = listOf("command")
        )
    },
    execute = { input ->
        val command = input.jsonObject["command"]?.jsonPrimitive?.contentOrNull
        if (command.isNullOrBlank()) {
            return@Tool listOf(
                UIMessagePart.Text(
                    buildJsonObject { put("error", "command is required") }.toString()
                )
            )
        }
        val timeoutMs = (input.jsonObject["timeout_ms"]?.jsonPrimitive?.intOrNull
            ?: RootShell.defaultTimeoutMs.toInt()).toLong()
            .coerceIn(RootShell.minTimeoutMs, RootShell.maxTimeoutMs)

        val result = RootShell.exec(command, timeoutMs)
        val payload = buildJsonObject {
            put("exit_code", result.exitCode)
            put("timed_out", result.timedOut)
            put("ok", result.ok)
            put("stdout", result.stdout)
            put("stderr", result.stderr)
        }
        listOf(UIMessagePart.Text(payload.toString()))
    }
)
