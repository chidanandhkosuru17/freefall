package com.example.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import com.example.model.UiNodeSummary
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine

class FreefallAccessibilityService : AccessibilityService() {

    private var lastVolumeDownPressMs = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        _instance.value = this
        Log.i(TAG, "FreefallAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            _currentForegroundPackage.value = pkg
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "FreefallAccessibilityService interrupted")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (_instance.value === this) {
            _instance.value = null
        }
        Log.w(TAG, "FreefallAccessibilityService unbound")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (_instance.value === this) {
            _instance.value = null
        }
        super.onDestroy()
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (volumePanicEnabled &&
            isAgentSessionRunning &&
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0
        ) {
            val now = System.currentTimeMillis()
            if (now - lastVolumeDownPressMs <= 1000L) {
                lastVolumeDownPressMs = 0L
                Log.w(TAG, "Double Volume-Down panic stop triggered!")
                onPanicStopCallback?.invoke("Double Volume-Down Panic Stop")
                return true
            }
            lastVolumeDownPressMs = now
        }
        return super.onKeyEvent(event)
    }

    fun getScreenMetrics(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    fun captureUiTree(maxNodes: Int = 140): Pair<String, List<UiNodeSummary>> {
        val (screenW, screenH) = getScreenMetrics()
        val nodes = mutableListOf<UiNodeSummary>()
        val (activePkg, allRoots) = collectActiveRoots()

        if (allRoots.isEmpty()) {
            return (_currentForegroundPackage.value to emptyList())
        }

        for (root in allRoots) {
            if (nodes.size >= maxNodes) break
            traverseNode(root, screenW, screenH, nodes, maxNodes)
        }

        return (activePkg.ifBlank { _currentForegroundPackage.value }) to nodes
    }

    private fun collectActiveRoots(): Pair<String, List<AccessibilityNodeInfo>> {
        val activeRoot = rootInActiveWindow
        var activePkg = activeRoot?.packageName?.toString().orEmpty()
        val roots = buildList {
            if (activeRoot != null) add(activeRoot)
            runCatching { windows }.getOrNull()?.forEach { win ->
                val winRoot = win.root
                if (winRoot != null && winRoot != activeRoot) {
                    val pkg = winRoot.packageName?.toString().orEmpty()
                    if (pkg != packageName) {
                        add(winRoot)
                        if (activePkg.isEmpty() && pkg.isNotEmpty()) activePkg = pkg
                    }
                }
            }
        }
        return activePkg to roots
    }

    private fun traverseNode(
        node: AccessibilityNodeInfo?,
        screenW: Int,
        screenH: Int,
        out: MutableList<UiNodeSummary>,
        maxNodes: Int
    ) {
        if (node == null || out.size >= maxNodes) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val viewId = node.viewIdResourceName?.substringAfterLast("/")?.trim().orEmpty()
        val isInteresting = node.isClickable || node.isEditable || node.isScrollable ||
            text.isNotEmpty() || desc.isNotEmpty()

        if (isInteresting && rect.width() > 4 && rect.height() > 4 && node.isVisibleToUser) {
            val cx = (rect.exactCenterX() / screenW.toFloat()).coerceIn(0f, 1f)
            val cy = (rect.exactCenterY() / screenH.toFloat()).coerceIn(0f, 1f)
            out.add(
                UiNodeSummary(
                    text = text.take(80),
                    contentDescription = desc.take(80),
                    viewId = viewId.take(48),
                    className = node.className?.toString()?.substringAfterLast(".") ?: "View",
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    centerXNorm = cx,
                    centerYNorm = cy,
                    boundsText = "[${rect.left},${rect.top},${rect.right},${rect.bottom}]"
                )
            )
        }

        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            val child = node.getChild(i)
            traverseNode(child, screenW, screenH, out, maxNodes)
        }
    }

    suspend fun performSmartTap(targetLabel: String?, xNorm: Float?, yNorm: Float?): Boolean {
        val node = findBestMatchingNode(targetLabel, xNorm, yNorm)
        if (node != null) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val (w, h) = getScreenMetrics()
            val nx = if (rect.width() > 4) (rect.exactCenterX() / w.toFloat()).coerceIn(0.01f, 0.99f) else null
            val ny = if (rect.height() > 4) (rect.exactCenterY() / h.toFloat()).coerceIn(0.01f, 0.99f) else null

            val tooFarFromCoords = xNorm != null && yNorm != null && nx != null && ny != null &&
                hypot((nx - xNorm).toDouble(), (ny - yNorm).toDouble()) > 0.35

            if (!tooFarFromCoords) {
                val clickableNode = generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
                val isWebView = clickableNode?.className?.toString()?.contains("WebView", ignoreCase = true) == true
                if (!isWebView && clickableNode != null &&
                    clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                ) {
                    return true
                }
                if (nx != null && ny != null) {
                    return performTap(nx, ny)
                }
            }
        }
        return performTap(xNorm ?: 0.5f, yNorm ?: 0.5f)
    }

    suspend fun performSmartLongPress(targetLabel: String?, xNorm: Float?, yNorm: Float?): Boolean {
        val node = findBestMatchingNode(targetLabel, xNorm, yNorm)
        if (node != null) {
            val longClickable = generateSequence(node) { it.parent }.firstOrNull { it.isLongClickable }
            if (longClickable != null && longClickable.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                return true
            }
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val (w, h) = getScreenMetrics()
            if (rect.width() > 4 && rect.height() > 4) {
                val nx = (rect.exactCenterX() / w.toFloat()).coerceIn(0.01f, 0.99f)
                val ny = (rect.exactCenterY() / h.toFloat()).coerceIn(0.01f, 0.99f)
                return performLongPress(nx, ny)
            }
        }
        return performLongPress(xNorm ?: 0.5f, yNorm ?: 0.5f)
    }

    suspend fun performSmartScroll(
        startXNorm: Float,
        startYNorm: Float,
        endXNorm: Float,
        endYNorm: Float
    ): Boolean {
        val gestureOk = performSwipe(startXNorm, startYNorm, endXNorm, endYNorm)
        if (gestureOk) return true

        val forward = endYNorm < startYNorm
        val (_, roots) = collectActiveRoots()
        val scrollable = roots.firstNotNullOfOrNull { findFirstScrollable(it) }
        if (scrollable != null) {
            val action = if (forward) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            return scrollable.performAction(action)
        }
        return false
    }

    suspend fun performTap(xNorm: Float, yNorm: Float): Boolean {
        val (w, h) = getScreenMetrics()
        val x = (xNorm.coerceIn(0.01f, 0.99f) * w)
        val y = (yNorm.coerceIn(0.01f, 0.99f) * h)
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 65L))
            .build()
        return dispatchGestureSuspending(gesture)
    }

    suspend fun performDoubleTap(xNorm: Float, yNorm: Float): Boolean {
        val (w, h) = getScreenMetrics()
        val x = (xNorm.coerceIn(0.01f, 0.99f) * w)
        val y = (yNorm.coerceIn(0.01f, 0.99f) * h)
        val path1 = Path().apply { moveTo(x, y) }
        val path2 = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path1, 0L, 50L))
            .addStroke(GestureDescription.StrokeDescription(path2, 120L, 50L))
            .build()
        return dispatchGestureSuspending(gesture)
    }

    suspend fun performLongPress(xNorm: Float, yNorm: Float): Boolean {
        val (w, h) = getScreenMetrics()
        val x = (xNorm.coerceIn(0.01f, 0.99f) * w)
        val y = (yNorm.coerceIn(0.01f, 0.99f) * h)
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 650L))
            .build()
        return dispatchGestureSuspending(gesture)
    }

    suspend fun performSwipe(
        startXNorm: Float,
        startYNorm: Float,
        endXNorm: Float,
        endYNorm: Float,
        durationMs: Long = 380L
    ): Boolean {
        val (w, h) = getScreenMetrics()
        val x1 = startXNorm.coerceIn(0.02f, 0.98f) * w
        val y1 = startYNorm.coerceIn(0.02f, 0.98f) * h
        val x2 = endXNorm.coerceIn(0.02f, 0.98f) * w
        val y2 = endYNorm.coerceIn(0.02f, 0.98f) * h
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()
        return dispatchGestureSuspending(gesture)
    }

    suspend fun performTypeText(
        text: String,
        xNorm: Float?,
        yNorm: Float?,
        submitAfter: Boolean = false,
        targetLabel: String? = null
    ): Boolean {
        if (xNorm != null && yNorm != null) {
            performSmartTap(targetLabel, xNorm, yNorm)
            delay(300L)
        }
        val (_, roots) = collectActiveRoots()
        if (roots.isEmpty()) return false
        val target = findEditableOrFocusedNode(roots, xNorm, yNorm, targetLabel) ?: return false

        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("freefall_input", text))
            ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }

        if (ok && submitAfter) {
            delay(220L)
            val labelLower = targetLabel.orEmpty().lowercase()
            val isSearchField = "search" in labelLower || "url" in labelLower || "address" in labelLower
            if (isSearchField && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            } else {
                val sendBtn = findBestMatchingNode("send", null, null)
                if (sendBtn != null) {
                    performSmartTap("send", null, null)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }
        }
        return ok
    }

    private fun findBestMatchingNode(
        targetLabel: String?,
        xNorm: Float?,
        yNorm: Float?
    ): AccessibilityNodeInfo? {
        val label = targetLabel?.trim()?.lowercase().orEmpty()
        if (label.isEmpty()) return null
        val (w, h) = getScreenMetrics()
        val (_, roots) = collectActiveRoots()
        if (roots.isEmpty()) return null

        var bestScore = Int.MIN_VALUE
        var bestNode: AccessibilityNodeInfo? = null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach { queue.add(it) }

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() > 4 && rect.height() > 4) {
                    val t = node.text?.toString()?.trim()?.lowercase().orEmpty()
                    val d = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                    val id = node.viewIdResourceName?.substringAfterLast("/")?.trim()?.lowercase().orEmpty()

                    var score = when {
                        t == label || d == label -> 100
                        t.startsWith(label) || d.startsWith(label) -> 80
                        t.contains(label) || d.contains(label) -> 65
                        id == label || (label.length >= 4 && id.contains(label)) -> 55
                        else -> 0
                    }

                    if (score > 0) {
                        if (node.isClickable || node.isEditable) score += 15
                        if (xNorm != null && yNorm != null) {
                            val nx = rect.exactCenterX() / w.toFloat()
                            val ny = rect.exactCenterY() / h.toFloat()
                            val dist = hypot((nx - xNorm).toDouble(), (ny - yNorm).toDouble())
                            if (dist < 0.16) score += 25
                            else if (dist > 0.45) score -= 25
                        }
                        if (score > bestScore) {
                            bestScore = score
                            bestNode = node
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return bestNode
    }

    private fun findFirstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            if (n.isScrollable && n.isVisibleToUser) return n
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.add(it) }
            }
        }
        return null
    }

    private fun findEditableOrFocusedNode(
        roots: List<AccessibilityNodeInfo>,
        xNorm: Float?,
        yNorm: Float?,
        targetLabel: String?
    ): AccessibilityNodeInfo? {
        for (root in roots) {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
                if (focused.isEditable && focused.isVisibleToUser) return focused
            }
        }
        val labeled = findBestMatchingNode(targetLabel, xNorm, yNorm)
        if (labeled != null && labeled.isEditable) return labeled

        val (w, h) = getScreenMetrics()
        val targetX = xNorm?.let { (it * w).toInt() }
        val targetY = yNorm?.let { (it * h).toInt() }
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach { queue.add(it) }

        var closestEditable: AccessibilityNodeInfo? = null
        var closestDist = Double.MAX_VALUE
        var fallbackEditable: AccessibilityNodeInfo? = null
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable && node.isVisibleToUser) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (targetX != null && targetY != null) {
                    if (rect.contains(targetX, targetY)) return node
                    val dist = hypot(
                        (rect.exactCenterX() - targetX).toDouble(),
                        (rect.exactCenterY() - targetY).toDouble()
                    )
                    if (dist < closestDist) {
                        closestDist = dist
                        closestEditable = node
                    }
                }
                if (fallbackEditable == null) fallbackEditable = node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return closestEditable ?: fallbackEditable
    }

    fun performGlobalNavigation(action: Int): Boolean = performGlobalAction(action)

    fun launchPackage(packageName: String): Boolean {
        val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return try {
            startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch $packageName", e)
            false
        }
    }

    private suspend fun dispatchGestureSuspending(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    companion object {
        private const val TAG = "FreefallA11yService"

        private val _instance = MutableStateFlow<FreefallAccessibilityService?>(null)
        val instance: StateFlow<FreefallAccessibilityService?> = _instance.asStateFlow()

        private val _currentForegroundPackage = MutableStateFlow("")
        val currentForegroundPackage: StateFlow<String> = _currentForegroundPackage.asStateFlow()

        @Volatile
        var volumePanicEnabled: Boolean = true

        @Volatile
        var isAgentSessionRunning: Boolean = false

        @Volatile
        var onPanicStopCallback: ((String) -> Unit)? = null

        fun isEnabledInSystemSettings(context: Context): Boolean {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val enabledByManager = runCatching {
                am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                    ?.any { info ->
                        val si = info.resolveInfo?.serviceInfo
                        si != null &&
                            si.packageName == context.packageName &&
                            (si.name == FreefallAccessibilityService::class.java.name ||
                                si.name.endsWith(".FreefallAccessibilityService"))
                    } == true
            }.getOrDefault(false)
            if (enabledByManager) return true

            val enabledRaw = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            }.getOrNull()
            return matchesEnabledServicesSetting(
                enabledServices = enabledRaw,
                packageName = context.packageName,
                serviceClassName = FreefallAccessibilityService::class.java.name
            )
        }

        fun matchesEnabledServicesSetting(
            enabledServices: String?,
            packageName: String,
            serviceClassName: String
        ): Boolean {
            if (enabledServices.isNullOrBlank()) return false
            val simpleName = serviceClassName.substringAfterLast('.')
            return enabledServices
                .split(':')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .any { entry ->
                    val slashIdx = entry.indexOf('/')
                    if (slashIdx <= 0) return@any false
                    val entryPkg = entry.substring(0, slashIdx)
                    val entryCls = entry.substring(slashIdx + 1)
                    if (entryPkg != packageName) return@any false
                    entryCls == serviceClassName ||
                        entryCls == ".agent.$simpleName" ||
                        entryCls == ".$simpleName" ||
                        entryCls.endsWith(".$simpleName")
                }
        }
    }
}
