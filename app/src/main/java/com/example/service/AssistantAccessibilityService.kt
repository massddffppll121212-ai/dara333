package com.example.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.domain.model.TargetBounds
import com.example.domain.port.ScreenChangeSignal
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.ScreenInspectorPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * Accessibility service for visual element targeting & Floating Smart Guide context.
 * Security & Privacy guarantees:
 * - Zero auto-click / zero action dispatch.
 * - Background screen-change tracking only emits (packageName, timestamp) when explicitly
 *   enabled by an active guidance session + user setting, never capturing text or passwords.
 * - Explicitly skips password fields (`node.isPassword`) and Android 14+ sensitive nodes.
 * - Never reads typed user text from editable input fields (`node.isEditable`).
 */
class AssistantAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceRef = WeakReference(this)
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isScreenChangeTrackingEnabled || event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            return
        }
        val eventPackage = event.packageName?.toString()?.takeIf { it.isNotBlank() }
        // Ignore our own overlay/app events so tapping Floating Smart Guide buttons does not
        // trigger redundant external screen re-evaluation loops.
        if (eventPackage == packageName) return

        // Privacy guarantee: emit only package metadata + timestamp; never store or read event.text.
        _screenChangeEvents.tryEmit(
            ScreenChangeSignal(
                packageName = eventPackage,
                timestampMillis = System.currentTimeMillis()
            )
        )
    }

    override fun onInterrupt() {
        // Nothing queued to interrupt.
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        _isConnected.value = false
        serviceRef = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isConnected.value = false
        serviceRef = null
        super.onDestroy()
    }

    private fun inspectCurrentWindow(): List<ScreenElementSnapshot> {
        val root = try {
            rootInActiveWindow
        } catch (e: RuntimeException) {
            android.util.Log.w(TAG, "Unable to acquire rootInActiveWindow: ${e.javaClass.simpleName}")
            null
        } ?: return emptyList()

        return try {
            inspectNodeTree(root)
        } finally {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }
    }

    companion object {
        private const val TAG = "AssistantAccessibility"
        private const val MAX_TREE_DEPTH = 24
        private val _isConnected = MutableStateFlow(false)
        private val _screenChangeEvents = MutableSharedFlow<ScreenChangeSignal>(extraBufferCapacity = 16)

        @Volatile
        private var isScreenChangeTrackingEnabled: Boolean = false

        @Volatile
        private var serviceRef: WeakReference<AssistantAccessibilityService>? = null

        fun setScreenChangeTrackingEnabled(enabled: Boolean) {
            isScreenChangeTrackingEnabled = enabled
        }

        val inspectorPort: ScreenInspectorPort = object : ScreenInspectorPort {
            override val isServiceConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
            override val screenChangeEvents: Flow<ScreenChangeSignal> = _screenChangeEvents.asSharedFlow()

            override suspend fun captureVisibleInteractiveElements(): List<ScreenElementSnapshot> {
                val service = serviceRef?.get() ?: return emptyList()
                return withContext(Dispatchers.Main.immediate) {
                    service.inspectCurrentWindow()
                }
            }
        }

        /**
         * Pure node-tree extraction exposed internally for deterministic Robolectric testing as well
         * as runtime window inspection.
         */
        internal fun inspectNodeTree(root: AccessibilityNodeInfo): List<ScreenElementSnapshot> {
            val snapshots = mutableListOf<ScreenElementSnapshot>()
            collectInteractiveNodes(root, snapshots, depth = 0)
            return snapshots
        }

        private fun isSensitiveNode(node: AccessibilityNodeInfo): Boolean {
            if (node.isPassword) return true
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (node.isAccessibilityDataSensitive) return true
            }
            return false
        }

        private fun collectInteractiveNodes(
            node: AccessibilityNodeInfo,
            out: MutableList<ScreenElementSnapshot>,
            depth: Int
        ) {
            if (depth > MAX_TREE_DEPTH) return
            if (isSensitiveNode(node)) return

            val hasClickAction = node.actionList.any {
                it.id == AccessibilityNodeInfo.ACTION_CLICK
            }
            val isInteractive = node.isClickable || node.isCheckable || hasClickAction
            if (node.isVisibleToUser && isInteractive) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (!rect.isEmpty) {
                    val ownContentDesc = node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    val safeOwnText = if (node.isEditable) {
                        // Never capture typed user text in editable fields; fall back to hint/state only.
                        extractNonSensitiveHint(node)
                    } else {
                        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                            ?: extractFirstDescendantLabel(node, depth = 0)
                            ?: extractNonSensitiveHint(node)
                    }

                    val fallbackDesc = ownContentDesc
                        ?: extractNonSensitiveHint(node)
                        ?: node.viewIdResourceName?.substringAfterLast('/')

                    out.add(
                        ScreenElementSnapshot(
                            packageName = node.packageName?.toString().orEmpty(),
                            viewIdResourceName = node.viewIdResourceName,
                            contentDescription = fallbackDesc,
                            text = safeOwnText,
                            bounds = TargetBounds(rect.left, rect.top, rect.right, rect.bottom),
                            isClickable = node.isClickable || hasClickAction
                        )
                    )
                }
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    collectInteractiveNodes(child, out, depth + 1)
                } finally {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("DEPRECATION")
                        child.recycle()
                    }
                }
            }
        }

        private fun extractNonSensitiveHint(node: AccessibilityNodeInfo): String? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val stateDesc = node.stateDescription?.toString()?.trim()
                if (!stateDesc.isNullOrEmpty()) return stateDesc
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val hint = node.hintText?.toString()?.trim()
                if (!hint.isNullOrEmpty()) return hint
            }
            return null
        }

        private fun extractFirstDescendantLabel(node: AccessibilityNodeInfo, depth: Int): String? {
            if (depth > 4) return null
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                try {
                    if (isSensitiveNode(child) || child.isEditable) continue
                    val childText = child.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                        ?: child.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    if (childText != null) return childText
                    val nested = extractFirstDescendantLabel(child, depth + 1)
                    if (nested != null) return nested
                } finally {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("DEPRECATION")
                        child.recycle()
                    }
                }
            }
            return null
        }
    }
}
