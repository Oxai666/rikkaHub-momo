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
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.animation.ValueAnimator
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
import kotlinx.coroutines.launch
import me.rerere.rikkahub.R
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
        private const val ACTION_START = "me.rerere.rikkahub.action.PET_START"
        private const val ACTION_STOP = "me.rerere.rikkahub.action.PET_STOP"
        private const val ACTION_RELOAD = "me.rerere.rikkahub.action.PET_RELOAD"

        fun start(context: Context) {
            if (!PetPreferences.canDrawOverlays(context)) return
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val repository by lazy { PetPackRepository(this) }

    private var petView: PetSpriteView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var jobCollector: Job? = null
    private var doneResetJob: Job? = null
    private var fallAnimator: ValueAnimator? = null
    private var isForeground = false
    private var dragOffsetX = 0f
    private var dragOffsetY = 0f
    private var downRawX = 0f
    private var downRawY = 0f
    private var moved = false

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
        jobCollector?.cancel()
        doneResetJob?.cancel()
        fallAnimator?.cancel()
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
        if (!PetPreferences.canDrawOverlays(this)) return
        val pack = repository.pack(PetPreferences.packId(this)) ?: return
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
            x = PetPreferences.x(this@PetOverlayService)
            y = PetPreferences.y(this@PetOverlayService)
        }
        runCatching { windowManager.addView(view, params) }
            .onFailure {
                Log.e(TAG, "addView failed", it)
                stopSelf()
                return
            }
        petView = view
        layoutParams = params
    }

    private fun handleTouch(event: MotionEvent): Boolean {
        val params = layoutParams ?: return false
        val view = petView ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fallAnimator?.cancel()
                downRawX = event.rawX
                downRawY = event.rawY
                dragOffsetX = event.rawX - params.x
                dragOffsetY = event.rawY - params.y
                moved = false
                // 拿起来：稍微放大并抬高，和松手时的坠落形成对比
                view.animate().cancel()
                view.animate()
                    .scaleX(1.10f)
                    .scaleY(1.10f)
                    .setDuration(120L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                view.elevation = 8f * resources.displayMetrics.density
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
                if (!moved) {
                    view.tap()
                } else {
                    drop(view, params)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                view.animate().scaleX(1f).scaleY(1f).rotation(0f).setDuration(160L).start()
                view.elevation = 0f
            }
        }
        return true
    }

    /** 松手后落回屏幕底部；最后 18dp 做一次回弹，避免硬停。 */
    private fun drop(view: PetSpriteView, params: WindowManager.LayoutParams) {
        fallAnimator?.cancel()
        val screenH = resources.displayMetrics.heightPixels
        val margin = (12f * resources.displayMetrics.density).roundToInt()
        val target = (screenH - view.height - margin).coerceAtLeast(0)
        if (params.y >= target - 2) {
            PetPreferences.setPosition(this, params.x, params.y)
            return
        }
        val fall = ValueAnimator.ofFloat(params.y.toFloat(), target.toFloat()).apply {
            duration = 260L
            interpolator = AccelerateInterpolator(1.1f)
            addUpdateListener { animation ->
                params.y = (animation.animatedValue as Float).roundToInt()
                runCatching { windowManager.updateViewLayout(view, params) }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (fallAnimator !== animation) return
                    val bounce = ValueAnimator.ofFloat(target.toFloat(), (target - 18f * resources.displayMetrics.density).toFloat(), target.toFloat())
                    bounce.duration = 170L
                    bounce.interpolator = DecelerateInterpolator()
                    bounce.addUpdateListener { a ->
                        params.y = (a.animatedValue as Float).roundToInt()
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    bounce.addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            PetPreferences.setPosition(this@PetOverlayService, params.x, params.y)
                        }
                    })
                    fallAnimator = bounce
                    bounce.start()
                }
            })
        }
        fallAnimator = fall
        fall.start()
    }

    private fun observeWork() {
        jobCollector?.cancel()
        jobCollector = scope.launch {
            var wasWorking = false
            chatService.getConversationJobs().collect { jobs ->
                val working = jobs.values.any { it?.isActive == true }
                if (working) {
                    wasWorking = true
                    doneResetJob?.cancel()
                    petView?.setBaseMood(PetMood.WORKING)
                } else if (wasWorking) {
                    wasWorking = false
                    petView?.setBaseMood(PetMood.DONE)
                    doneResetJob?.cancel()
                    doneResetJob = scope.launch {
                        delay(DONE_DISPLAY_MS)
                        petView?.setBaseMood(PetMood.IDLE)
                    }
                }
            }
        }
    }
}
