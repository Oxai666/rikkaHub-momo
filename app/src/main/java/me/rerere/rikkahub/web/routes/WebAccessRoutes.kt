package me.rerere.rikkahub.web.routes

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.sse.heartbeat
import io.ktor.server.sse.sse
import io.ktor.utils.io.toByteArray
import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import me.rerere.rikkahub.web.WebAccessBridge
import org.json.JSONObject
import java.net.URLDecoder
import kotlin.time.Duration.Companion.seconds

private const val MAX_WEB_ACCESS_UPLOAD_BYTES = 8 * 1024 * 1024

/** 不需要登录就能拿的：界面语言（登录页也要双语）和媒体文件（img/video 标签带不了 Authorization） */
internal fun Route.webAccessPublicRoutes(bridge: WebAccessBridge) {
    get("/locale") {
        call.respondText(bridge.locale().toString(), ContentType.Application.Json)
    }
    get("/media") {
        val id = call.request.queryParameters["id"].orEmpty()
        val media = bridge.media(id) ?: throw NotFoundException("Media not found")
        call.response.header(HttpHeaders.ContentType, media.mime)
        call.respondFile(media.file)
    }
}

/** 网页访问（移植自 Zai Code 的 web-access 前端）用的一组接口 */
internal fun Route.webAccessRoutes(bridge: WebAccessBridge) {
    get("/state") {
        call.respondText(bridge.snapshot().toString(), ContentType.Application.Json)
    }

    post("/action") {
        val body = call.receiveText()
        val args = runCatching { JSONObject(body) }.getOrElse { throw BadRequestException("Invalid JSON") }
        val result = runCatching { bridge.action(args) }.getOrElse { error ->
            throw BadRequestException(error.message ?: "Action failed")
        }
        call.respondText(result.toString(), ContentType.Application.Json)
    }

    post("/upload") {
        val rawName = call.request.headers["X-File-Name"].orEmpty()
        val name = runCatching { URLDecoder.decode(rawName, "UTF-8") }.getOrDefault(rawName).ifBlank { "file" }
        val mime = call.request.headers[HttpHeaders.ContentType]?.substringBefore(';')?.trim()
            ?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val bytes = call.receiveChannel().toByteArray()
        if (bytes.size > MAX_WEB_ACCESS_UPLOAD_BYTES) {
            throw BadRequestException("File exceeds 8 MB")
        }
        call.respondText(bridge.upload(name, mime, bytes).toString(), ContentType.Application.Json)
    }

    // 注意：不能叫 /events —— 旧的 REST SSE eventsRoutes 已经占了 /api/events（返回设置/列表事件），
    // 同名路由会先匹配到旧的，网页访问就收不到会话流式更新（发送后一直转圈）
    sse("/web-events") {
        heartbeat { period = 10.seconds }
        bridge.stateFlow().collect { json ->
            send(data = json.toString(), event = "state")
        }
    }
}
