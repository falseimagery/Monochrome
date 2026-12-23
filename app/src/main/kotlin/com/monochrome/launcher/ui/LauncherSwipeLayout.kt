package com.monochrome.launcher.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * Lightweight 120Hz vertical gesture container for Monochrome:
 * - Swipe UP anywhere on Home -> smoothly tracks and opens the App Library
 * - Swipe DOWN anywhere on Home -> opens Notifications (swipe down again for Quick Settings)
 * - Swipe DOWN from top of App Library -> smoothly tracks and closes back to Home
 */
class LauncherSwipeLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private enum class DragState {
        IDLE,
        DRAGGING_OPEN,
        DRAGGING_CLOSE,
        SWIPE_DOWN_TRIGGERED
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val swipeDownTriggerPx = 42f * resources.displayMetrics.density
    private val flingThresholdPxPerSec = 850f * (resources.displayMetrics.density / 2.5f).coerceAtLeast(1f)
    private val decelerate = DecelerateInterpolator(1.8f)

    private var homeView: View? = null
    private var drawerView: View? = null
    private var drawerHandleView: View? = null
    private var canDrawerScrollUpProvider: () -> Boolean = { false }

    var onSwipeDown: (() -> Unit)? = null
    var onDrawerStateChanged: ((isOpen: Boolean) -> Unit)? = null

    var isDrawerOpen: Boolean = false
        private set

    private var dragState = DragState.IDLE
    private var downX = 0f
    private var downY = 0f
    private var startedOnHandle = false
    private var velocityTracker: VelocityTracker? = null

    fun bindViews(
        home: View,
        drawer: View,
        drawerHandle: View,
        canDrawerScrollUp: () -> Boolean
    ) {
        homeView = home
        drawerView = drawer
        drawerHandleView = drawerHandle
        canDrawerScrollUpProvider = canDrawerScrollUp
        post { snapToHome(animate = false) }
    }

    fun openDrawer(animate: Boolean = true) {
        val drawer = drawerView ?: return
        val home = homeView ?: return
        isDrawerOpen = true
        drawer.visibility = VISIBLE
        if (!animate) {
            drawer.animate().cancel()
            home.animate().cancel()
            drawer.translationY = 0f
            home.scaleX = HOME_MIN_SCALE
            home.scaleY = HOME_MIN_SCALE
            home.alpha = HOME_MIN_ALPHA
            onDrawerStateChanged?.invoke(true)
            return
        }
        drawer.animate()
            .translationY(0f)
            .setDuration(ANIM_DURATION_MS)
            .setInterpolator(decelerate)
            .withEndAction { onDrawerStateChanged?.invoke(true) }
            .start()
        home.animate()
            .scaleX(HOME_MIN_SCALE)
            .scaleY(HOME_MIN_SCALE)
            .alpha(HOME_MIN_ALPHA)
            .setDuration(ANIM_DURATION_MS)
            .setInterpolator(decelerate)
            .start()
    }

    fun snapToHome(animate: Boolean = true) {
        val drawer = drawerView ?: return
        val home = homeView ?: return
        val h = height.toFloat().takeIf { it > 0f } ?: resources.displayMetrics.heightPixels.toFloat()
        isDrawerOpen = false
        if (!animate) {
            drawer.animate().cancel()
            home.animate().cancel()
            drawer.translationY = h
            drawer.visibility = INVISIBLE
            home.scaleX = 1f
            home.scaleY = 1f
            home.alpha = 1f
            onDrawerStateChanged?.invoke(false)
            return
        }
        drawer.animate()
            .translationY(h)
            .setDuration(ANIM_DURATION_MS)
            .setInterpolator(decelerate)
            .withEndAction {
                drawer.visibility = INVISIBLE
                onDrawerStateChanged?.invoke(false)
            }
            .start()
        home.animate()
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(ANIM_DURATION_MS)
            .setInterpolator(decelerate)
            .start()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragState = DragState.IDLE
                downX = ev.rawX
                downY = ev.rawY
                startedOnHandle = isTouchInside(drawerHandleView, ev.rawX, ev.rawY)
                resetVelocityTracker(ev)
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val dx = ev.rawX - downX
                val dy = ev.rawY - downY
                if (abs(dy) <= touchSlop || abs(dy) <= abs(dx) * 1.15f) {
                    return false
                }

                if (!isDrawerOpen) {
                    if (dy < -touchSlop) {
                        dragState = DragState.DRAGGING_OPEN
                        prepareInteractiveDrag()
                        return true
                    }
                    if (dy > swipeDownTriggerPx) {
                        dragState = DragState.SWIPE_DOWN_TRIGGERED
                        onSwipeDown?.invoke()
                        return true
                    }
                } else {
                    if (dy > touchSlop && (startedOnHandle || !canDrawerScrollUpProvider())) {
                        dragState = DragState.DRAGGING_CLOSE
                        prepareInteractiveDrag()
                        return true
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                recycleVelocityTracker()
                dragState = DragState.IDLE
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        velocityTracker?.addMovement(event)
        val h = height.toFloat().coerceAtLeast(1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                resetVelocityTracker(event)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dy = event.rawY - downY
                when (dragState) {
                    DragState.IDLE -> {
                        val dx = event.rawX - downX
                        if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.15f) {
                            if (!isDrawerOpen && dy < -touchSlop) {
                                dragState = DragState.DRAGGING_OPEN
                                prepareInteractiveDrag()
                            } else if (!isDrawerOpen && dy > swipeDownTriggerPx) {
                                dragState = DragState.SWIPE_DOWN_TRIGGERED
                                onSwipeDown?.invoke()
                            } else if (isDrawerOpen && dy > touchSlop && !canDrawerScrollUpProvider()) {
                                dragState = DragState.DRAGGING_CLOSE
                                prepareInteractiveDrag()
                            }
                        }
                    }

                    DragState.DRAGGING_OPEN -> {
                        val ty = (h + dy).coerceIn(0f, h)
                        applyProgress(1f - (ty / h))
                    }

                    DragState.DRAGGING_CLOSE -> {
                        val ty = dy.coerceIn(0f, h)
                        applyProgress(1f - (ty / h))
                    }

                    DragState.SWIPE_DOWN_TRIGGERED -> Unit
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocityTracker?.computeCurrentVelocity(1000)
                val yVel = velocityTracker?.yVelocity ?: 0f
                val drawer = drawerView

                when (dragState) {
                    DragState.DRAGGING_OPEN -> {
                        val ty = drawer?.translationY ?: h
                        val shouldOpen = ty < h * 0.85f || yVel < -flingThresholdPxPerSec
                        if (shouldOpen) openDrawer(true) else snapToHome(true)
                    }

                    DragState.DRAGGING_CLOSE -> {
                        val ty = drawer?.translationY ?: 0f
                        val shouldClose = ty > h * 0.15f || yVel > flingThresholdPxPerSec
                        if (shouldClose) snapToHome(true) else openDrawer(true)
                    }

                    DragState.IDLE -> performClick()

                    DragState.SWIPE_DOWN_TRIGGERED -> Unit
                }

                dragState = DragState.IDLE
                recycleVelocityTracker()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onDetachedFromWindow() {
        recycleVelocityTracker()
        super.onDetachedFromWindow()
    }

    private fun prepareInteractiveDrag() {
        drawerView?.animate()?.cancel()
        homeView?.animate()?.cancel()
        drawerView?.visibility = VISIBLE
    }

    private fun applyProgress(progress: Float) {
        val p = progress.coerceIn(0f, 1f)
        val h = height.toFloat().coerceAtLeast(1f)
        drawerView?.translationY = h * (1f - p)
        val scale = 1f - (1f - HOME_MIN_SCALE) * p
        homeView?.scaleX = scale
        homeView?.scaleY = scale
        homeView?.alpha = 1f - (1f - HOME_MIN_ALPHA) * p
    }

    private fun isTouchInside(view: View?, rawX: Float, rawY: Float): Boolean {
        if (view == null || view.visibility != VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX <= loc[0] + view.width &&
            rawY >= loc[1] && rawY <= loc[1] + view.height
    }

    private fun resetVelocityTracker(ev: MotionEvent) {
        recycleVelocityTracker()
        velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    companion object {
        private const val ANIM_DURATION_MS = 220L
        private const val HOME_MIN_SCALE = 0.95f
        private const val HOME_MIN_ALPHA = 0.22f
    }
}
