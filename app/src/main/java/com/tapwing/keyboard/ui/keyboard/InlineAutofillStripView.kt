// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.ui.keyboard

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.Gravity
import android.view.SurfaceControl
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.inline.InlineContentView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import com.tapwing.keyboard.ime.InlineAutofillStripState
import com.tapwing.keyboard.ui.theme.LocalTapwingKeyboardColors

/**
 * Native Android view host for Android 11+ Inline Autofill chips (Bitwarden, Proton Pass,
 * 1Password, KeePassDX, Google Password Manager).
 *
 * Solves two well-known Jetpack Compose + InlineContentView issues:
 * 1. Keeps `setZOrderedOnTop(true)` so remote provider surfaces are ALWAYS visible and
 *    clickable above Tapwing's opaque Compose keyboard canvas (never hidden behind it).
 * 2. Hosts scrollable chips in a native HorizontalScrollView with per-frame `SurfaceControl`
 *    viewport cropping (`setCrop` on API 31+, `clipBounds` + visibility on API 30) so chips
 *    clip cleanly at the exact strip edges without bleeding over the Tools or Mic buttons.
 * 3. Anchors pinned provider chips (e.g. Bitwarden shield/vault action) in a dedicated fixed
 *    slot separated by a subtle hairline divider.
 */
@Composable
fun InlineAutofillStripHost(
    stripState: InlineAutofillStripState,
    modifier: Modifier = Modifier,
    suppressSurfaces: Boolean = false
) {
    val kbColors = LocalTapwingKeyboardColors.current
    val dividerColor = kbColors.keyHintText.copy(alpha = 0.25f).toArgb()

    AndroidView(
        modifier = modifier,
        factory = { context ->
            InlineAutofillStripContainer(context).apply {
                setDividerColor(dividerColor)
                setSurfacesSuppressed(suppressSurfaces)
                updateChips(stripState.pinnedViews, stripState.scrollableViews)
            }
        },
        update = { container ->
            container.setDividerColor(dividerColor)
            container.setSurfacesSuppressed(suppressSurfaces)
            container.updateChips(stripState.pinnedViews, stripState.scrollableViews)
        },
        onRelease = { container ->
            container.releaseAll()
        }
    )
}

internal class InlineAutofillStripContainer(context: Context) : LinearLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val gapPx = (6f * density).toInt()
    private val dividerWidthPx = (1f * density).toInt().coerceAtLeast(1)
    private val dividerHeightPx = (20f * density).toInt()
    private val dividerMarginPx = (4f * density).toInt()

    private val pinnedContainer = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    private val dividerView = View(context).apply {
        visibility = GONE
    }

    private val scrollRow = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    private val scrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        isFillViewport = false
        clipChildren = true
        clipToPadding = true
        addView(
            scrollRow,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
        )
    }

    private val scrollWindowLoc = IntArray(2)
    private val childWindowLoc = IntArray(2)
    private val viewportRect = Rect()
    private val childRect = Rect()
    private val cropRect = Rect()
    private val surfaceCallbacks = HashMap<InlineContentView, SurfaceControl?>()
    private var surfacesSuppressed: Boolean = false

    private val scrollChangedListener = ViewTreeObserver.OnScrollChangedListener {
        syncAllSurfaces()
    }

    private val layoutChangedListener = OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        syncAllSurfaces()
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false

        addView(
            pinnedContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
        )
        addView(
            dividerView,
            LayoutParams(dividerWidthPx, dividerHeightPx).apply {
                marginStart = dividerMarginPx
                marginEnd = dividerMarginPx
                gravity = Gravity.CENTER_VERTICAL
            }
        )
        addView(
            scrollView,
            LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        )

        scrollView.addOnLayoutChangeListener(layoutChangedListener)
        scrollView.setOnScrollChangeListener { _, _, _, _, _ ->
            syncAllSurfaces()
        }
    }

    fun setDividerColor(argb: Int) {
        dividerView.setBackgroundColor(argb)
    }

    fun setSurfacesSuppressed(suppressed: Boolean) {
        if (surfacesSuppressed == suppressed) return
        surfacesSuppressed = suppressed
        syncAllSurfaces()
    }

    fun updateChips(pinnedViews: List<View>, scrollableViews: List<View>) {
        reconcileContainer(pinnedContainer, pinnedViews, isScrollable = false)
        reconcileContainer(scrollRow, scrollableViews, isScrollable = true)

        pinnedContainer.visibility = if (pinnedViews.isNotEmpty()) VISIBLE else GONE
        dividerView.visibility = if (pinnedViews.isNotEmpty() && scrollableViews.isNotEmpty()) VISIBLE else GONE
        scrollView.visibility = if (scrollableViews.isNotEmpty()) VISIBLE else GONE

        post { syncAllSurfaces() }
    }

    fun releaseAll() {
        clearSurfaceCallbacks()
        pinnedContainer.removeAllViews()
        scrollRow.removeAllViews()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        unclipImmediateHostParents()
        viewTreeObserver.addOnScrollChangedListener(scrollChangedListener)
        post { syncAllSurfaces() }
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnScrollChangedListener(scrollChangedListener)
        clearSurfaceCallbacks()
        super.onDetachedFromWindow()
    }

    private fun unclipImmediateHostParents() {
        var current = parent
        var depth = 0
        while (current is ViewGroup && depth < 3) {
            current.clipChildren = false
            current.clipToPadding = false
            current = current.parent
            depth++
        }
    }

    private fun reconcileContainer(
        container: LinearLayout,
        desired: List<View>,
        isScrollable: Boolean
    ) {
        if (sameChildSequence(container, desired)) return

        val desiredSet = desired.toSet()
        for (i in container.childCount - 1 downTo 0) {
            val child = container.getChildAt(i)
            if (child !in desiredSet) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && child is InlineContentView) {
                    detachSurfaceCallback(child)
                }
                container.removeViewAt(i)
            }
        }

        desired.forEachIndexed { index, target ->
            val currentAtIndex = if (index < container.childCount) container.getChildAt(index) else null
            if (currentAtIndex === target) {
                applyMargin(target, index)
                return@forEachIndexed
            }
            (target.parent as? ViewGroup)?.removeView(target)
            configureInlineView(target, isScrollable)
            val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = if (index > 0) gapPx else 0
            }
            if (index <= container.childCount) {
                container.addView(target, index, lp)
            } else {
                container.addView(target, lp)
            }
        }
    }

    private fun applyMargin(view: View, index: Int) {
        val lp = view.layoutParams as? LayoutParams ?: return
        val expectedStart = if (index > 0) gapPx else 0
        if (lp.marginStart != expectedStart) {
            lp.marginStart = expectedStart
            view.layoutParams = lp
        }
    }

    private fun sameChildSequence(container: LinearLayout, desired: List<View>): Boolean {
        if (container.childCount != desired.size) return false
        for (i in desired.indices) {
            if (container.getChildAt(i) !== desired[i]) return false
        }
        return true
    }

    private fun configureInlineView(view: View, isScrollable: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (view !is InlineContentView) return
        // Keep remote autofill chips Z-ordered on top so they are never hidden behind
        // Tapwing's opaque Compose background and always receive provider touch events.
        view.setZOrderedOnTop(true)
        if (surfaceCallbacks.containsKey(view)) return

        surfaceCallbacks[view] = view.surfaceControl
        view.setSurfaceControlCallback(object : InlineContentView.SurfaceControlCallback {
            override fun onCreated(surfaceControl: SurfaceControl) {
                surfaceCallbacks[view] = surfaceControl
                if (surfacesSuppressed) {
                    applySurfaceVisibility(view, surfaceControl, visible = false)
                } else if (isScrollable) {
                    clipSingleInlineView(view, surfaceControl)
                } else {
                    applySurfaceVisibility(view, surfaceControl, visible = true)
                }
            }

            override fun onDestroyed(surfaceControl: SurfaceControl) {
                surfaceCallbacks.remove(view)
            }
        })
    }

    private fun detachSurfaceCallback(view: InlineContentView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { view.setSurfaceControlCallback(null) }
        }
        surfaceCallbacks.remove(view)
    }

    private fun clearSurfaceCallbacks() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            surfaceCallbacks.keys.toList().forEach { view ->
                runCatching { view.setSurfaceControlCallback(null) }
            }
        }
        surfaceCallbacks.clear()
    }

    private fun syncAllSurfaces() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        syncPinnedSurfaces()
        clipScrollableSurfaces()
    }

    private fun syncPinnedSurfaces() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        for (i in 0 until pinnedContainer.childCount) {
            val child = pinnedContainer.getChildAt(i)
            if (child is InlineContentView) {
                val sc = surfaceCallbacks[child] ?: child.surfaceControl ?: continue
                applySurfaceVisibility(child, sc, visible = !surfacesSuppressed)
            }
        }
    }

    private fun applySurfaceVisibility(
        child: InlineContentView,
        surfaceControl: SurfaceControl,
        visible: Boolean
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!surfaceControl.isValid) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                SurfaceControl.Transaction().use { tx ->
                    if (visible && child.width > 0 && child.height > 0) {
                        tx.setCrop(surfaceControl, Rect(0, 0, child.width, child.height))
                    }
                    tx.setVisibility(surfaceControl, visible)
                    tx.apply()
                }
            } else {
                child.clipBounds = if (visible) null else Rect(0, 0, 0, 0)
                SurfaceControl.Transaction().use { tx ->
                    tx.setVisibility(surfaceControl, visible)
                    tx.apply()
                }
            }
        }
    }

    private fun computeViewportWindowRect(): Boolean {
        if (!scrollView.isAttachedToWindow || scrollView.width <= 0 || scrollView.height <= 0) return false
        scrollView.getLocationInWindow(scrollWindowLoc)
        val left = scrollWindowLoc[0] + scrollView.paddingLeft
        val top = scrollWindowLoc[1] + scrollView.paddingTop
        val right = scrollWindowLoc[0] + scrollView.width - scrollView.paddingRight
        val bottom = scrollWindowLoc[1] + scrollView.height - scrollView.paddingBottom
        if (right <= left || bottom <= top) return false
        viewportRect.set(left, top, right, bottom)
        return true
    }

    private fun clipScrollableSurfaces() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (surfacesSuppressed) {
            for (i in 0 until scrollRow.childCount) {
                val child = scrollRow.getChildAt(i)
                if (child is InlineContentView) {
                    val sc = surfaceCallbacks[child] ?: child.surfaceControl ?: continue
                    applySurfaceVisibility(child, sc, visible = false)
                }
            }
            return
        }
        if (!computeViewportWindowRect()) return

        for (i in 0 until scrollRow.childCount) {
            val child = scrollRow.getChildAt(i)
            if (child is InlineContentView) {
                val sc = surfaceCallbacks[child] ?: child.surfaceControl
                if (sc != null) {
                    clipSingleInlineView(child, sc)
                }
            }
        }
    }

    private fun clipSingleInlineView(child: InlineContentView, surfaceControl: SurfaceControl) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!surfaceControl.isValid || !scrollView.isAttachedToWindow) return
        if (surfacesSuppressed) {
            applySurfaceVisibility(child, surfaceControl, visible = false)
            return
        }
        if (child.width <= 0 || child.height <= 0) return
        if (!computeViewportWindowRect()) return

        // CRITICAL: Both viewport and child MUST use the exact same IME-window coordinate space
        // (`getLocationInWindow`), never mixing `getGlobalVisibleRect` (window-local) with
        // `getLocationOnScreen` (screen-global), which otherwise yields an empty intersection
        // and hides every scrollable autofill chip on real devices.
        child.getLocationInWindow(childWindowLoc)
        childRect.set(
            childWindowLoc[0],
            childWindowLoc[1],
            childWindowLoc[0] + child.width,
            childWindowLoc[1] + child.height
        )

        val visible = computeLocalCropRect(viewportRect, childRect, cropRect)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                SurfaceControl.Transaction().use { tx ->
                    if (visible) {
                        tx.setCrop(surfaceControl, cropRect)
                        tx.setVisibility(surfaceControl, true)
                    } else {
                        tx.setVisibility(surfaceControl, false)
                    }
                    tx.apply()
                }
            } else {
                child.clipBounds = if (visible) Rect(cropRect) else Rect(0, 0, 0, 0)
                SurfaceControl.Transaction().use { tx ->
                    tx.setVisibility(surfaceControl, visible)
                    tx.apply()
                }
            }
        }
    }

    internal data class LocalCropBounds(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    companion object {
        /**
         * Pure JVM-testable calculation of child-local crop bounds using consistent
         * IME-window coordinates (independent of where the IME window sits on screen).
         */
        internal fun computeWindowCropBounds(
            viewportWindowX: Int,
            viewportWindowY: Int,
            viewportWidth: Int,
            viewportHeight: Int,
            childWindowX: Int,
            childWindowY: Int,
            childWidth: Int,
            childHeight: Int
        ): LocalCropBounds? {
            if (viewportWidth <= 0 || viewportHeight <= 0 || childWidth <= 0 || childHeight <= 0) {
                return null
            }
            return computeLocalCropBounds(
                viewportLeft = viewportWindowX,
                viewportTop = viewportWindowY,
                viewportRight = viewportWindowX + viewportWidth,
                viewportBottom = viewportWindowY + viewportHeight,
                childLeft = childWindowX,
                childTop = childWindowY,
                childRight = childWindowX + childWidth,
                childBottom = childWindowY + childHeight
            )
        }

        /**
         * Pure JVM-testable calculation of the child-local crop bounds within the horizontal
         * scroll viewport. Returns null when the chip is completely scrolled out of sight.
         */
        internal fun computeLocalCropBounds(
            viewportLeft: Int,
            viewportTop: Int,
            viewportRight: Int,
            viewportBottom: Int,
            childLeft: Int,
            childTop: Int,
            childRight: Int,
            childBottom: Int
        ): LocalCropBounds? {
            val interLeft = maxOf(viewportLeft, childLeft)
            val interTop = maxOf(viewportTop, childTop)
            val interRight = minOf(viewportRight, childRight)
            val interBottom = minOf(viewportBottom, childBottom)
            if (interRight <= interLeft || interBottom <= interTop) {
                return null
            }
            return LocalCropBounds(
                left = interLeft - childLeft,
                top = interTop - childTop,
                right = interRight - childLeft,
                bottom = interBottom - childTop
            )
        }

        internal fun computeLocalCropRect(
            viewportWindow: Rect,
            childWindow: Rect,
            outLocalCrop: Rect
        ): Boolean {
            val bounds = computeLocalCropBounds(
                viewportLeft = viewportWindow.left,
                viewportTop = viewportWindow.top,
                viewportRight = viewportWindow.right,
                viewportBottom = viewportWindow.bottom,
                childLeft = childWindow.left,
                childTop = childWindow.top,
                childRight = childWindow.right,
                childBottom = childWindow.bottom
            )
            if (bounds == null) {
                outLocalCrop.setEmpty()
                return false
            }
            outLocalCrop.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
            return true
        }
    }
}
