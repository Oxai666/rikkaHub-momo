package me.rerere.rikkahub.subagent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class SubAgentPresetsTest {

    @Test
    fun `内置三个预设永远可用且不可改`() {
        val all = SubAgentPresets.all()
        assertEquals(listOf("explore", "plan", "coder"), all.map { it.name })
        assertTrue(all.all { it.builtin })
        assertTrue(all.all { it.systemPrompt.isNotBlank() })
        assertTrue(all.all { it.whenToUse!!.isNotBlank() })
        all.forEach { assertEquals(SubAgentPresets.ERROR_IMMUTABLE, SubAgentPresets.rejectIfBuiltin(it)) }
    }

    @Test
    fun `自定义 profile 可以改`() {
        val custom = SubAgentProfile(name = "我的")
        assertNull(SubAgentPresets.rejectIfBuiltin(custom))
        // 和内置同名也不行
        assertEquals(
            SubAgentPresets.ERROR_IMMUTABLE,
            SubAgentPresets.rejectIfBuiltin(SubAgentProfile(name = "Explore")),
        )
    }

    @Test
    fun `不填 agent 默认 explore`() {
        assertEquals("explore", SubAgentPresets.defaultProfile().name)
    }

    @Test
    fun `explore 只读 coder 有工作区写入和命令`() {
        val exploreScope = SubAgentPresets.explore.toolScope.orEmpty()
        assertTrue("read_file" in exploreScope)
        // 只读子代理也要能列工作区目录（设备侧 list_files 在父助手没开文件工具时不存在）
        assertTrue("workspace_list_files" in exploreScope)
        assertTrue("workspace_list_files" in SubAgentPresets.plan.toolScope.orEmpty())
        assertTrue("workspace_list_files" in SubAgentPresets.coder.toolScope.orEmpty())
        // 只读探索必须带网页抓取；网络搜索不给（要配服务商，且进硬黑名单）
        listOf("web_fetch", "web_extract").forEach { web ->
            assertTrue("explore 缺 $web", web in exploreScope)
            assertTrue("plan 缺 $web", web in SubAgentPresets.plan.toolScope.orEmpty())
        }
        listOf("search_web", "scrape_web").forEach { search ->
            assertFalse("explore 不该有 $search", search in exploreScope)
            assertFalse("plan 不该有 $search", search in SubAgentPresets.plan.toolScope.orEmpty())
            assertFalse("coder 不该有 $search", search in SubAgentPresets.coder.toolScope.orEmpty())
        }
        assertFalse("workspace_write_file" in exploreScope)
        assertFalse("workspace_shell" in exploreScope)

        // coder 只给沙箱内的权限：工作区读写 + 工作区命令，宿主的一律不给
        val coderScope = SubAgentPresets.coder.toolScope.orEmpty()
        assertTrue("workspace_write_file" in coderScope)
        assertTrue("workspace_edit_file" in coderScope)
        assertTrue("workspace_shell" in coderScope)
        assertTrue("workspace_shell_output" in coderScope)
        assertTrue("workspace_list_files" in coderScope)
        listOf(
            "termux_run_command",
            "write_binary_file",
            "create_directory",
            "move_file",
            "copy_file",
            "delete_file",
            "read_file",
            "root_shell",
            "shizuku_exec",
        ).forEach { host ->
            assertFalse("coder 不该有 $host", host in coderScope)
        }
    }

    @Test
    fun `内置白名单里没有硬黑名单里的工具`() {
        SubAgentPresets.all().forEach { preset ->
            val scope = preset.toolScope.orEmpty()
            SubAgentDefaults.HARD_DENIED_TOOL_NAMES.forEach { denied ->
                assertFalse("${preset.name} 不该含 $denied", denied in scope)
            }
        }
    }

    @Test
    fun `allow list 减掉黑名单和 disallowedTools`() {
        val scope = computeSubAgentToolScope(
            requestedScope = listOf("read_file", "phone_use", "settings_put", "web_fetch"),
            disallowedTools = listOf("web_fetch"),
        )
        assertEquals(listOf("read_file"), scope)
    }

    @Test
    fun `星号继承全量时返回 null 由运行时再减黑名单`() {
        assertNull(computeSubAgentToolScope(listOf("*")))
    }

    @Test
    fun `没给白名单时落到默认安全集且也减黑名单`() {
        val scope = computeSubAgentToolScope(null, listOf("memory_tool"))!!
        assertFalse("memory_tool" in scope)
        assertTrue("workspace_read_file" in scope)
        assertEquals(SubAgentDefaults.DEFAULT_SAFE_TOOL_SCOPE.size - 1, scope.size)
    }

    @Test
    fun `硬黑名单含不能嵌套和手机GUI`() {
        listOf(
            "subagent_dispatch",
            "phone_use",
            "virtual_screen",
            "settings_put",
            "search_web",
            "scrape_web",
        ).forEach {
            assertTrue("$it 应该在硬黑名单里", it in SubAgentDefaults.HARD_DENIED_TOOL_NAMES)
        }
    }

    @Test
    fun `运行时禁止名单按会话生效`() {
        val conv = Uuid.random()
        assertTrue(SubAgentToolDenies.deniedFor(conv).isEmpty())

        SubAgentToolDenies.register(conv, listOf("web_fetch"))
        val denied = SubAgentToolDenies.deniedFor(conv)
        assertTrue("web_fetch" in denied)
        assertTrue("subagent_dispatch" in denied)

        SubAgentToolDenies.clear(conv)
        assertTrue(SubAgentToolDenies.deniedFor(conv).isEmpty())
    }

    @Test
    fun `resolve 能认出内置预设`() {
        val custom = listOf(SubAgentProfile(name = "my-agent", description = "d"))
        val r = SubAgentProfileResolver.resolve("Explore", custom)
        assertTrue(r is SubAgentProfileResolver.Result.Resolved)
        assertEquals("explore", (r as SubAgentProfileResolver.Result.Resolved).profile.name)

        val custom2 = SubAgentProfileResolver.resolve("my-agent", custom)
        assertEquals("my-agent", (custom2 as SubAgentProfileResolver.Result.Resolved).profile.name)

        val unknown = SubAgentProfileResolver.resolve("nope", custom)
        assertTrue(unknown is SubAgentProfileResolver.Result.Failed)
        assertTrue((unknown as SubAgentProfileResolver.Result.Failed).message.contains("explore"))
    }

    @Test
    fun `enabledProfiles 是内置加启用中的自定义`() {
        val profiles = listOf(
            SubAgentProfile(name = "a", enabled = true),
            SubAgentProfile(name = "b", enabled = false),
            SubAgentProfile(name = "explore", enabled = true),
        )
        val names = SubAgentProfileResolver.enabledProfiles(profiles).map { it.name }
        assertEquals(listOf("explore", "plan", "coder", "a"), names)
    }

    @Test
    fun `resume 不能和 agent tools model_id 一起传`() {
        val withAgent = SubAgentRequest(task = "t", resumeRunId = "run-1", agentName = "coder")
        assertTrue(SubAgentRequestValidator.validate(withAgent) is SubAgentRequestValidator.Result.Reject)

        val withTools = SubAgentRequest(task = "t", resumeRunId = "run-1", tools = listOf("read_file"))
        assertTrue(SubAgentRequestValidator.validate(withTools) is SubAgentRequestValidator.Result.Reject)

        val withModel = SubAgentRequest(task = "t", resumeRunId = "run-1", modelId = "m")
        assertTrue(SubAgentRequestValidator.validate(withModel) is SubAgentRequestValidator.Result.Reject)

        val only = SubAgentRequest(task = "t", resumeRunId = " run-1 ")
        val ok = SubAgentRequestValidator.validate(only)
        assertTrue(ok is SubAgentRequestValidator.Result.Ok)
        assertEquals("run-1", (ok as SubAgentRequestValidator.Result.Ok).request.resumeRunId)
    }

    @Test
    fun `resume id 太长要拒`() {
        val long = SubAgentRequest(task = "t", resumeRunId = "x".repeat(65))
        val r = SubAgentRequestValidator.validate(long)
        assertTrue(r is SubAgentRequestValidator.Result.Reject)
        assertEquals("invalid_resume", (r as SubAgentRequestValidator.Result.Reject).error)
    }

    @Test
    fun `转到后台把运行中的前台 run 改成后台`() {
        val registry = SubAgentRegistry()
        val run = SubAgentRun(
            id = "r1",
            parentChatId = "p1",
            parentAssistantId = "a1",
            label = "l",
            task = "t",
            modelId = null,
            tools = null,
            runInBackground = false,
            timeoutSeconds = 300,
            maxTrips = 12,
            status = SubAgentStatus.RUNNING,
            startedAtMs = 0L,
        )
        registry.addPending(run)

        assertTrue(registry.moveToBackground("r1"))
        assertEquals(true, registry.get("r1")?.runInBackground)
        // 转后台的 run 不再往父会话投回执
        assertEquals(true, registry.get("r1")?.suppressReceipt)
        // 已经在后台了，再点一次不该算成功
        assertFalse(registry.moveToBackground("r1"))
        // 不存在的 id
        assertFalse(registry.moveToBackground("nope"))
    }

    @Test
    fun `终态 run 不转后台`() {
        val registry = SubAgentRegistry()
        registry.addPending(
            SubAgentRun(
                id = "r2",
                parentChatId = "p1",
                parentAssistantId = "a1",
                label = "l",
                task = "t",
                modelId = null,
                tools = null,
                runInBackground = false,
                timeoutSeconds = 300,
                maxTrips = 12,
                status = SubAgentStatus.SUCCEEDED,
                startedAtMs = 0L,
            )
        )
        assertFalse(registry.moveToBackground("r2"))
        assertEquals(0, registry.moveAllForegroundToBackground())
    }

    @Test
    fun `批量转后台只动前台在跑的`() {
        val registry = SubAgentRegistry()
        fun r(id: String, bg: Boolean, status: SubAgentStatus) = SubAgentRun(
            id = id,
            parentChatId = "p1",
            parentAssistantId = "a1",
            label = id,
            task = "t",
            modelId = null,
            tools = null,
            runInBackground = bg,
            timeoutSeconds = 300,
            maxTrips = 12,
            status = status,
            startedAtMs = 0L,
        )
        registry.addPending(r("fg", false, SubAgentStatus.RUNNING))
        registry.addPending(r("bg", true, SubAgentStatus.RUNNING))
        registry.addPending(r("done", false, SubAgentStatus.SUCCEEDED))

        assertEquals(1, registry.moveAllForegroundToBackground())
        assertEquals(true, registry.get("fg")?.runInBackground)
        assertNotNull(registry.get("done"))
    }
}
