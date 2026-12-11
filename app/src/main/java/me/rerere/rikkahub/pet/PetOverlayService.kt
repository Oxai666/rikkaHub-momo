package me.rerere.rikkahub.pet

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.service.ChatService
import org.koin.android.ext.android.inject
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TAG = "PetOverlayService"
private const val CHANNEL_ID = "pet_overlay"
private const val NOTIFICATION_ID = 2011
private const val DONE_DISPLAY_MS = 10_000L

/**
 * 桌宠悬浮窗。只负责窗口和动画，不参与聊天生成；工作状态来自 ChatService 的会话任务表。
 * 用户关掉开关时立即 stopSelf，不会留常驻服务。
 */
class PetOverlayService : Service() {
    companion object {
        /** 设置页用它显示服务是否真的把悬浮窗挂上去。 */
        val running = MutableStateFlow(false)
        val lastError = MutableStateFlow<String?>(null)

        private const val ACTION_START = "me.rerere.rikkahub.action.PET_START"
        private const val ACTION_STOP = "me.rerere.rikkahub.action.PET_STOP"
        private const val ACTION_RELOAD = "me.rerere.rikkahub.action.PET_RELOAD"

        fun start(context: Context) {
            if (!PetPreferences.canDrawOverlays(context)) return
            lastError.value = null
            val intent = Intent(context, PetOverlayService::class.java).apply { action = ACTION_START }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { Log.e(TAG, "start failed", it) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, PetOverlayService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
                .onFailure { Log.e(TAG, "stop failed", it) }
        }

        fun reload(context: Context) {
            val intent = Intent(context, PetOverlayService::class.java).apply { action = ACTION_RELOAD }
            runCatching { context.startService(intent) }
                .onFailure { Log.e(TAG, "reload failed", it) }
        }
    }

    private val chatService: ChatService by inject()
    private val eventBus: AppEventBus by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val repository by lazy { PetPackRepository(this) }

    private var petView: PetSpriteView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var jobCollector: Job? = null
    private var doneResetJob: Job? = null
    private var isForeground = false
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var moved = false
    private var working = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // startForegroundService() 的硬性时限从 onStartCommand 之前就开始计时。
        // 先无条件进入前台，避免切换素材包时的 stop/start 竞争触发
        // ForegroundServiceDidNotStartInTimeException。
        startForegroundNow()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RELOAD) {
            if (!isForeground) startForegroundNow()
            showOverlay()
            petView?.setPack(repository.pack(PetPreferences.packId(this)) ?: return START_STICKY)
            petView?.setSizePercent(PetPreferences.sizePercent(this))
            petView?.let { view -> layoutParams?.let { params -> applyWindowSize(view, params) } }
            observeWork()
            return START_STICKY
        }
        if (!PetPreferences.isEnabled(this) || !PetPreferences.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundNow()
        showOverlay()
        observeWork()
        return START_STICKY
    }

    override fun onDestroy() {
        running.value = false
        jobCollector?.cancel()
        doneResetJob?.cancel()
        scope.cancel()
        petView?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        petView = null
        if (isForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isForeground = false
        }
        super.onDestroy()
    }

    private fun startForegroundNow() {
        if (isForeground) return
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.pet_notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = getString(R.string.pet_notification_channel_desc)
                    setShowBadge(false)
                }
            )
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, RouteActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_rikkahub)
            .setContentTitle(getString(R.string.pet_notification_title))
            .setContentText(getString(R.string.pet_notification_text))
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        isForeground = true
    }

    private fun showOverlay() {
        if (petView != null) return
        if (!PetPreferences.canDrawOverlays(this)) {
            lastError.value = "overlay permission missing"
            return
        }
        val pack = repository.pack(PetPreferences.packId(this))
        if (pack == null) {
            lastError.value = "no pet packs found"
            Log.e(TAG, "no pet packs found in assets/pets")
            return
        }
        val view = PetSpriteView(this, repository, pack).apply {
            setSizePercent(PetPreferences.sizePercent(this@PetOverlayService))
            setBaseMood(PetMood.IDLE)
            setOnTouchListener { _, event -> handleTouch(event) }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            },
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val screenW = resources.displayMetrics.widthPixels
            val screenH = resources.displayMetrics.heightPixels
            // 旧版本可能把位置保存到屏幕外；重新挂载时先夹回可见区域。
            x = PetPreferences.x(this@PetOverlayService).coerceIn(0, screenW - 1)
            y = PetPreferences.y(this@PetOverlayService).coerceIn(0, screenH - 1)
            applyWindowSize(view, this)
        }
        runCatching { windowManager.addView(view, params) }
            .onFailure {
                Log.e(TAG, "addView failed", it)
                lastError.value = "addView failed: ${it.message}"
                running.value = false
                stopSelf()
                return
            }
        petView = view
        layoutParams = params
        running.value = true
        lastError.value = null
        Log.i(TAG, "overlay attached: pack=${pack.id} size=${view.width}x${view.height}")
        view.post {
            view.refreshAnimation()
            view.invalidate()
        }
    }

    /** 显式给窗口尺寸，避免某些 OEM 把 WRAP_CONTENT 的悬浮窗量成 0x0。 */
    private fun applyWindowSize(view: PetSpriteView, params: WindowManager.LayoutParams) {
        val pack = repository.pack(PetPreferences.packId(this)) ?: return
        val density = resources.displayMetrics.density
        val factor = PetPreferences.sizePercent(this).coerceIn(40, 300) / 100f
        val canvasW = pack.canvas.w.coerceAtLeast(1)
        val canvasH = pack.canvas.h.coerceAtLeast(1)
        val heightPx = (100f * density * factor).coerceIn(40f * density, 500f * density)
        val widthPx = heightPx * canvasW / canvasH
        val newW = widthPx.roundToInt().coerceAtLeast(1)
        val newH = heightPx.roundToInt().coerceAtLeast(1)
        if (params.width == newW && params.height == newH) return
        params.width = newW
        params.height = newH
        runCatching { windowManager.updateViewLayout(view, params) }
            .onFailure { Log.w(TAG, "resize failed", it) }
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        val params = layoutParams ?: return false
        val view = petView ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                downRawY = event.rawY
                dragOffsetX = event.rawX - params.x
                dragOffsetY = event.rawY - params.y
                moved = false
                // 拿起来：稍微放大并抬高，松手后原地恢复
                view.animate().cancel()
                view.animate()
                    .scaleX(1.10f)
                    .scaleY(1.10f)
                    .setDuration(120L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                view.elevation = 8f * resources.displayMetrics.density
                view.beginDrag()
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (abs(dx) > 12f || abs(dy) > 12f) moved = true
                if (moved) {
                    params.x = (event.rawX - dragOffsetX).roundToInt()
                    params.y = (event.rawY - dragOffsetY).roundToInt()
                    view.rotation = (dx / view.width.coerceAtLeast(1) * 10f).coerceIn(-8f, 8f)
                    runCatching { windowManager.updateViewLayout(view, params) }
                }
            }

            MotionEvent.ACTION_UP -> {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .rotation(0f)
                    .setDuration(180L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                view.elevation = 0f
                view.endDrag()
                if (!moved) {
                    view.tap()
                } else {
                    // 只保存松手时的位置，不做任何向下吸附或坠落物理。
                    PetPreferences.setPosition(this, params.x, params.y)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                view.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(160L).start()
                view.elevation = 0f
                view.endDrag()
            }
        }
        return true
    }

    private fun observeWork() {
        jobCollector?.cancel()
        jobCollector = scope.launch {
            // 任务表负责“服务启动时已经在生成”的初始状态；之后用 AppEventBus 的
            // 流式更新/结束事件驱动。这样不依赖 getConversationJobs 的 combine 时序。
            val active = mutableSetOf<kotlin.uuid.Uuid>()
            runCatching { chatService.getConversationJobs().first() }
                .getOrNull()
                ?.keys
                ?.let(active::addAll)
            Log.d(TAG, "observeWork initial sessions=${active.size}")
            if (active.isNotEmpty()) markWorking()

            eventBus.events.collect { event ->
                when (event) {
                    is AppEvent.ChatGenerationUpdate -> {
                        active.add(event.conversationId)
                        markWorking()
                    }

                    is AppEvent.ChatGenerationEnded -> {
                        active.remove(event.conversationId)
                        Log.d(TAG, "generation ended: ${event.conversationId}, active=${active.size}")
                        if (active.isEmpty()) markDone()
                    }

                    else -> Unit
                }
            }
        }
    }

    private fun markWorking() {
        working = true
        doneResetJob?.cancel()
        petView?.setBaseMood(PetMood.WORKING)
    }

    private fun markDone() {
        if (!working) return
        working = false
        petView?.setBaseMood(PetMood.DONE)
        doneResetJob?.cancel()
        doneResetJob = scope.launch {
            delay(DONE_DISPLAY_MS)
            petView?.setBaseMood(PetMood.IDLE)
        }
    }
}
