package me.rerere.rikkahub.pet

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.View
import me.rerere.rikkahub.R
import kotlin.math.max
import kotlin.math.min

/**
 * 只负责画一帧和按 pack.json 的帧时长推进，不碰 Compose。
 * 终端/后台命令那种高频刷新不会经过这里；宠物本身最多十几帧每秒。
 */
@SuppressLint("ViewConstructor")
class PetSpriteView(
    context: Context,
    private val repository: PetPackRepository,
    pack: PetPack,
) : View(context) {

    private val frameHandler = Handler(Looper.getMainLooper())
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * resources.displayMetrics.scaledDensity
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private var currentPack: PetPack = pack
    private var bitmap: Bitmap? = null
    private var animation: PetAnimation? = null
    private var animationName: String? = null
    private var frameIndex = 0
    private var tapRound = 0
    private var baseMood = PetMood.IDLE
    private var currentMood = PetMood.IDLE
    private var tapJob: Runnable? = null
    private var lastFrameAt = 0L
    private var attached = false
    private var sizePercent = 100

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = false
    }

    fun setPack(pack: PetPack) {
        if (currentPack.id == pack.id) return
        currentPack = pack
        animationName = null
        bitmap?.recycle()
        bitmap = null
        requestLayout()
        applyMood(baseMood, force = true)
    }

    /** 窗口真正 attach 后强制重新取图，避免首帧落在 attach 之前。 */
    fun refreshAnimation() {
        applyMood(currentMood, force = true)
    }

    fun setSizePercent(percent: Int) {
        val next = percent.coerceIn(40, 300)
        if (sizePercent == next) return
        sizePercent = next
        requestLayout()
        invalidate()
    }

    fun setBaseMood(mood: PetMood) {
        if (baseMood == mood && currentMood != PetMood.TAP && currentMood != PetMood.DRAG) return
        baseMood = mood
        if (currentMood != PetMood.TAP && currentMood != PetMood.DRAG) applyMood(mood)
    }

    /** 按住拖动时播放素材里的 drag / carry / 被抱起表情。 */
    fun beginDrag() {
        if (currentMood == PetMood.DRAG) return
        currentMood = PetMood.DRAG
        applyMood(PetMood.DRAG, force = true)
    }

    fun endDrag() {
        if (currentMood != PetMood.DRAG) return
        currentMood = baseMood
        applyMood(baseMood, force = true)
    }

    fun tap() {
        if (!isEnabled) return
        tapRound++
        tapJob?.let(frameHandler::removeCallbacks)
        currentMood = PetMood.TAP
        applyMood(PetMood.TAP, force = true)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val job = Runnable {
            tapJob = null
            currentMood = baseMood
            applyMood(baseMood, force = true)
        }
        tapJob = job
        frameHandler.postDelayed(job, TAP_DURATION_MS)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        applyMood(currentMood, force = bitmap == null)
    }

    override fun onDetachedFromWindow() {
        attached = false
        tapJob?.let(frameHandler::removeCallbacks)
        tapJob = null
        frameHandler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val density = resources.displayMetrics.density
        val canvasW = currentPack.canvas.w.coerceAtLeast(1)
        val canvasH = currentPack.canvas.h.coerceAtLeast(1)
        // 标准高度 100dp；素材包的 scale 只用于作者原始预览，这里统一按内容高度归一化，
        // 否则白龙这类 scale=3 的包一上来就会比别的宠物大一倍。
        val factor = sizePercent / 100f
        val desiredH = (100f * density * factor).coerceIn(40f * density, 500f * density)
        val desiredW = desiredH * canvasW / canvasH
        setMeasuredDimension(
            resolveSize(desiredW.toInt(), widthMeasureSpec),
            resolveSize(desiredH.toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        val anim = animation ?: return
        if (anim.frameWidth <= 0 || anim.frameHeight <= 0 || anim.frames.isEmpty()) return

        val frame = anim.frames[frameIndex.coerceIn(anim.frames.indices)]
        val cols = anim.cols.coerceAtLeast(1)
        val col = frame.i % cols
        val row = frame.i / cols
        val src = Rect(
            (col * anim.frameWidth).coerceAtLeast(0),
            (row * anim.frameHeight).coerceAtLeast(0),
            ((col + 1) * anim.frameWidth).coerceAtMost(bmp.width),
            ((row + 1) * anim.frameHeight).coerceAtMost(bmp.height),
        )
        if (src.width() <= 0 || src.height() <= 0) return

        val canvasW = currentPack.canvas.w.coerceAtLeast(1).toFloat()
        val canvasH = currentPack.canvas.h.coerceAtLeast(1).toFloat()
        val scale = min(width / canvasW, height / canvasH)
        val offsetX = (width - canvasW * scale) / 2f
        val offsetY = (height - canvasH * scale) / 2f
        val box = anim.box?.takeUnless { it.isEmpty }
            ?: currentPack.contentBox?.takeUnless { it.isEmpty }
            ?: PetRect(0f, 0f, canvasW, canvasH)
        val dst = RectF(
            offsetX + box.x * scale,
            offsetY + box.y * scale,
            offsetX + (box.x + box.w) * scale,
            offsetY + (box.y + box.h) * scale,
        )
        canvas.drawBitmap(bmp, src, dst, paint)
        drawStatusBubble(canvas, dst)
    }

    private fun drawStatusBubble(canvas: Canvas, petRect: RectF) {
        val text = when (currentMood) {
            PetMood.WORKING -> context.getString(R.string.pet_status_working)
            PetMood.DONE -> context.getString(R.string.pet_status_done)
            PetMood.ERROR -> context.getString(R.string.pet_status_error)
            else -> return
        }
        val paddingX = 9f * resources.displayMetrics.density
        val paddingY = 5f * resources.displayMetrics.density
        val textWidth = textPaint.measureText(text)
        val bubbleW = textWidth + paddingX * 2
        val bubbleH = textPaint.textSize + paddingY * 2
        val left = (petRect.centerX() - bubbleW / 2f).coerceIn(0f, max(0f, width - bubbleW))
        val top = (petRect.top - bubbleH - 6f * resources.displayMetrics.density)
            .coerceAtLeast(0f)
        val bubble = RectF(left, top, left + bubbleW, top + bubbleH)
        bubblePaint.color = when (currentMood) {
            PetMood.WORKING -> 0xCC2457A7.toInt()
            PetMood.DONE -> 0xCC2E7D32.toInt()
            else -> 0xCCB3261E.toInt()
        }
        val radius = bubbleH / 2f
        canvas.drawRoundRect(bubble, radius, radius, bubblePaint)
        val baseline = bubble.centerY() - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(text, bubble.centerX(), baseline, textPaint)
    }

    private fun applyMood(mood: PetMood, force: Boolean = false) {
        val name = currentPack.animationFor(mood, tapRound) ?: return
        if (!force && name == animationName && bitmap != null) {
            scheduleNextFrame()
            return
        }
        val anim = currentPack.animations[name] ?: return
        // 解码放到主线程是因为切换频率很低；一张 sheet 只保留当前这一张。
        val next = repository.decodeSheet(currentPack, anim) ?: return
        bitmap?.recycle()
        bitmap = next
        animation = anim
        animationName = name
        frameIndex = 0
        lastFrameAt = System.currentTimeMillis()
        invalidate()
        if (attached) scheduleNextFrame()
    }

    private fun scheduleNextFrame() {
        frameHandler.removeCallbacks(frameRunnable)
        val anim = animation ?: return
        if (!attached || anim.frames.isEmpty()) return
        val frame = anim.frames[frameIndex.coerceIn(anim.frames.indices)]
        frameHandler.postDelayed(frameRunnable, frame.ms.coerceIn(30, 1_000).toLong())
    }

    private val frameRunnable = object : Runnable {
        override fun run() {
            val anim = animation ?: return
            if (!attached || anim.frames.isEmpty()) return
            if (frameIndex + 1 < anim.frames.size) {
                frameIndex++
                invalidate()
                scheduleNextFrame()
            } else if (anim.loop) {
                frameIndex = 0
                invalidate()
                scheduleNextFrame()
            } else if (currentMood != PetMood.TAP && currentMood != PetMood.DRAG) {
                // 非循环动画播完回到基础状态，避免停在最后一帧。
                // 拖动/点击状态由抬手/超时自己结束，不能在这里抢回 idle。
                applyMood(baseMood, force = true)
            }
        }
    }

    private companion object {
        const val TAP_DURATION_MS = 2_500L
    }
}
