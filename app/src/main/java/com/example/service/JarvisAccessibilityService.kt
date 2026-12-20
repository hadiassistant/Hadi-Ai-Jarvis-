package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.model.ScreenSnapshotSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * User-authorized Android AccessibilityService enabling genuine system navigation,
 * UI inspection, tapping, Nth item selection, long-press, directional swipes, and text entry
 * executed strictly on explicit user command.
 */
class JarvisAccessibilityService : AccessibilityService() {
  override fun onServiceConnected() {
    super.onServiceConnected()
    activeInstance = WeakReference(this)
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    // Track active foreground package name ONLY (zero screen content logging or storage)
    if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
      val pkg = event.packageName?.toString()?.trim().orEmpty()
      if (pkg.isNotBlank() && pkg != packageName) {
        _currentForegroundPackage.value = pkg
      }
    }
  }

  override fun onInterrupt() {}

  override fun onUnbind(intent: Intent?): Boolean {
    if (activeInstance?.get() === this) {
      activeInstance = null
    }
    return super.onUnbind(intent)
  }

  override fun onDestroy() {
    if (activeInstance?.get() === this) {
      activeInstance = null
    }
    super.onDestroy()
  }

  private fun traverseAllNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
    val result = mutableListOf<AccessibilityNodeInfo>()
    val queue = ArrayDeque<AccessibilityNodeInfo>()
    queue.add(root)
    while (queue.isNotEmpty() && result.size < 350) {
      val node = queue.removeFirst()
      result.add(node)
      for (i in 0 until node.childCount) {
        node.getChild(i)?.let { queue.add(it) }
      }
    }
    return result
  }

  private fun findNodeByLabel(targetText: String): AccessibilityNodeInfo? {
    val root = rootInActiveWindow ?: return null
    val query = targetText.trim()
    if (query.isBlank()) return null

    for (node in traverseAllNodes(root)) {
      val textMatch = node.text?.toString()?.contains(query, ignoreCase = true) == true
      val descMatch = node.contentDescription?.toString()?.contains(query, ignoreCase = true) == true
      val hintMatch =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          node.hintText?.toString()?.contains(query, ignoreCase = true) == true
        } else false
      if (textMatch || descMatch || hintMatch) {
        return node
      }
    }
    return null
  }

  private fun clickNodeMatching(targetText: String): Boolean {
    val node = findNodeByLabel(targetText) ?: return false
    var clickable: AccessibilityNodeInfo? = node
    while (clickable != null && !clickable.isClickable) {
      clickable = clickable.parent
    }
    if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
      return true
    }
    return dispatchTapOnNode(node)
  }

  private fun longPressNodeMatching(targetText: String): Boolean {
    val node = findNodeByLabel(targetText) ?: return false
    var target: AccessibilityNodeInfo? = node
    while (target != null && !target.isLongClickable) {
      target = target.parent
    }
    if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
      return true
    }
    val rect = Rect()
    node.getBoundsInScreen(rect)
    if (rect.isEmpty) return false
    val cx = rect.exactCenterX()
    val cy = rect.exactCenterY()
    val path = Path().apply { moveTo(cx, cy) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 680L)
    return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
  }

  private fun dispatchTapOnNode(node: AccessibilityNodeInfo): Boolean {
    val rect = Rect()
    node.getBoundsInScreen(rect)
    if (rect.isEmpty) return false
    val path = Path().apply { moveTo(rect.exactCenterX(), rect.exactCenterY()) }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
    return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
  }

  private fun isProtectedActiveWindow(root: AccessibilityNodeInfo?): Boolean {
    val pkg = root?.packageName?.toString().orEmpty()
    return isSensitiveOrProtectedPackage(pkg)
  }

  private fun inputTextMatching(text: String, fieldHint: String): Boolean {
    val root = rootInActiveWindow ?: return false
    if (isProtectedActiveWindow(root)) return false
    val allNodes = traverseAllNodes(root)
    // Security rule: never enter or read text in password fields
    val editableNodes = allNodes.filter { it.isEditable && it.isVisibleToUser && !it.isPassword }

    val cleanHint = fieldHint.trim()
    val targetNode =
      if (cleanHint.isNotBlank()) {
        editableNodes.firstOrNull { node ->
          val txt = node.text?.toString().orEmpty()
          val desc = node.contentDescription?.toString().orEmpty()
          val hint =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString().orEmpty()
            else ""
          cleanHint.lowercase() in txt.lowercase() ||
            cleanHint.lowercase() in desc.lowercase() ||
            cleanHint.lowercase() in hint.lowercase()
        } ?: editableNodes.firstOrNull { it.isFocused } ?: editableNodes.firstOrNull()
      } else {
        editableNodes.firstOrNull { it.isFocused } ?: editableNodes.firstOrNull()
      } ?: return false

    targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    val args =
      Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
      }
    return targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
  }

  private fun clearTextMatching(fieldHint: String): Boolean {
    val root = rootInActiveWindow ?: return false
    if (isProtectedActiveWindow(root)) return false
    val editableNodes =
      traverseAllNodes(root).filter { it.isEditable && it.isVisibleToUser && !it.isPassword }
    val cleanHint = fieldHint.trim()
    val targetNode =
      if (cleanHint.isNotBlank()) {
        editableNodes.firstOrNull { node ->
          val txt = node.text?.toString().orEmpty()
          val desc = node.contentDescription?.toString().orEmpty()
          val hint =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString().orEmpty()
            else ""
          cleanHint.lowercase() in txt.lowercase() ||
            cleanHint.lowercase() in desc.lowercase() ||
            cleanHint.lowercase() in hint.lowercase()
        } ?: editableNodes.firstOrNull { it.isFocused } ?: editableNodes.firstOrNull()
      } else {
        editableNodes.firstOrNull { it.isFocused } ?: editableNodes.firstOrNull()
      } ?: return false
    targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
    val args =
      Bundle().apply {
        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
      }
    return targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
  }

  private fun clickSmartControlMatching(controlKey: String): Boolean {
    val root = rootInActiveWindow ?: return false
    if (isProtectedActiveWindow(root)) return false
    val aliases = smartControlAliases(controlKey)
    if (aliases.isEmpty()) return false
    val allNodes = traverseAllNodes(root)
    // Pass 1: exact or strong contentDescription/text match on visible clickable nodes
    for (alias in aliases) {
      val exactNode =
        allNodes.firstOrNull { node ->
          node.isVisibleToUser &&
            !node.isPassword &&
            (node.text?.toString()?.trim()?.equals(alias, ignoreCase = true) == true ||
              node.contentDescription?.toString()?.trim()?.equals(alias, ignoreCase = true) == true)
        }
      if (exactNode != null) {
        var clickable: AccessibilityNodeInfo? = exactNode
        while (clickable != null && !clickable.isClickable) clickable = clickable.parent
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        if (dispatchTapOnNode(exactNode)) return true
      }
    }
    // Pass 2: contains match (also checking hintText and resource viewId suffix)
    for (alias in aliases) {
      val matchNode =
        allNodes.firstOrNull { node ->
          if (!node.isVisibleToUser || node.isPassword) return@firstOrNull false
          val txt = node.text?.toString().orEmpty()
          val desc = node.contentDescription?.toString().orEmpty()
          val hint =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString().orEmpty()
            else ""
          val viewId = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
          alias.lowercase() in txt.lowercase() ||
            alias.lowercase() in desc.lowercase() ||
            alias.lowercase() in hint.lowercase() ||
            alias.lowercase() in viewId.lowercase()
        }
      if (matchNode != null) {
        var clickable: AccessibilityNodeInfo? = matchNode
        while (clickable != null && !clickable.isClickable) clickable = clickable.parent
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        if (dispatchTapOnNode(matchNode)) return true
      }
    }
    return false
  }

  private fun openSearchFieldAndType(query: String): Boolean {
    val root = rootInActiveWindow ?: return false
    if (isProtectedActiveWindow(root)) return false
    // If a search editable field is already visible, type directly
    if (inputTextMatching(query, "search")) {
      return true
    }
    // Otherwise click search trigger button/icon and wait briefly for field to appear
    if (clickSmartControlMatching("search")) {
      try {
        Thread.sleep(260L)
      } catch (_: InterruptedException) {
      }
      return inputTextMatching(query, "search") || inputTextMatching(query, "")
    }
    return false
  }

  private fun clickNthContentItem(oneBasedIndex: Int): Boolean {
    if (oneBasedIndex < 1) return false
    val root = rootInActiveWindow ?: return false
    val dm = resources.displayMetrics
    val minTopY = (dm.heightPixels * 0.14f).toInt() // Skip top status/search/app-bar chrome
    val maxBottomY = (dm.heightPixels * 0.90f).toInt()

    val candidates = mutableListOf<AccessibilityNodeInfo>()
    for (node in traverseAllNodes(root)) {
      if (!node.isVisibleToUser || !node.isClickable || node.isEditable) continue
      val rect = Rect()
      node.getBoundsInScreen(rect)
      if (rect.top < minTopY || rect.bottom > maxBottomY || rect.height() < 48) continue
      val label = extractNodeTextSummary(node)
      // Filter tiny icon-only buttons; prefer rich content items (like video cards / list rows)
      if (label.length >= 6 || rect.width() >= dm.widthPixels * 0.45f) {
        candidates.add(node)
      }
    }

    val chosen = candidates.getOrNull(oneBasedIndex - 1) ?: return false
    return chosen.performAction(AccessibilityNodeInfo.ACTION_CLICK) || dispatchTapOnNode(chosen)
  }

  private fun extractNodeTextSummary(node: AccessibilityNodeInfo): String {
    val parts = mutableListOf<String>()
    val q = ArrayDeque<AccessibilityNodeInfo>()
    q.add(node)
    while (q.isNotEmpty() && parts.size < 4) {
      val cur = q.removeFirst()
      val t = cur.text?.toString()?.trim().orEmpty()
      val d = cur.contentDescription?.toString()?.trim().orEmpty()
      if (t.isNotEmpty()) parts.add(t)
      else if (d.isNotEmpty()) parts.add(d)
      for (i in 0 until cur.childCount) {
        cur.getChild(i)?.let { q.add(it) }
      }
    }
    return parts.joinToString(" ").trim()
  }

  private fun performDirectionalSwipe(direction: String): Boolean {
    val dm = resources.displayMetrics
    val w = dm.widthPixels.toFloat()
    val h = dm.heightPixels.toFloat()
    val (sx, sy, ex, ey) =
      when (direction.trim().uppercase()) {
        "UP" -> listOf(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.74f) // swipe finger down to scroll content UP
        "DOWN" -> listOf(w * 0.5f, h * 0.74f, w * 0.5f, h * 0.30f) // swipe finger up to scroll content DOWN
        "LEFT" -> listOf(w * 0.80f, h * 0.5f, w * 0.20f, h * 0.5f)
        "RIGHT" -> listOf(w * 0.20f, h * 0.5f, w * 0.80f, h * 0.5f)
        else -> listOf(w * 0.5f, h * 0.74f, w * 0.5f, h * 0.30f)
      }
    val path =
      Path().apply {
        moveTo(sx, sy)
        lineTo(ex, ey)
      }
    val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
    return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
  }

  private fun captureScreenSnapshot(): ScreenSnapshotSummary {
    val root = rootInActiveWindow ?: return ScreenSnapshotSummary()
    val pkg = root.packageName?.toString().orEmpty()
    // Privacy & security guard: never read banking, payment, auth, or lock-screen contents
    if (isSensitiveOrProtectedPackage(pkg)) {
      val timeStr = SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date())
      return ScreenSnapshotSummary(
        foregroundPackage = pkg,
        visibleTexts = listOf("Protected banking/auth/password window — reading blocked for security."),
        clickableLabels = emptyList(),
        editableFields = emptyList(),
        capturedAtLabel = timeStr,
      )
    }
    val visibleTexts = LinkedHashSet<String>()
    val clickableLabels = LinkedHashSet<String>()
    val editableHints = LinkedHashSet<String>()

    for (node in traverseAllNodes(root)) {
      if (!node.isVisibleToUser || node.isPassword) continue
      val txt = node.text?.toString()?.trim().orEmpty()
      val desc = node.contentDescription?.toString()?.trim().orEmpty()
      val label = txt.ifBlank { desc }
      if (label.isNotBlank()) {
        if (visibleTexts.size < 25) visibleTexts.add(label.take(90))
        if (node.isClickable && clickableLabels.size < 18) clickableLabels.add(label.take(60))
      }
      if (node.isEditable && editableHints.size < 6) {
        val hint =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString()?.trim().orEmpty()
          else ""
        editableHints.add(hint.ifBlank { txt.ifBlank { "Editable input field" } }.take(60))
      }
    }

    val timeStr = SimpleDateFormat("hh:mm:ss a", Locale.getDefault()).format(Date())
    return ScreenSnapshotSummary(
      foregroundPackage = pkg,
      visibleTexts = visibleTexts.toList(),
      clickableLabels = clickableLabels.toList(),
      editableFields = editableHints.toList(),
      capturedAtLabel = timeStr,
    )
  }

  companion object {
    @Volatile
    private var activeInstance: WeakReference<JarvisAccessibilityService>? = null

    private val _currentForegroundPackage = MutableStateFlow("")
    val currentForegroundPackage: StateFlow<String> = _currentForegroundPackage.asStateFlow()

    private val SENSITIVE_PACKAGE_KEYWORDS =
      listOf(
        "banking",
        "bank",
        "bkash",
        "nagad",
        "rocket",
        "upay",
        "paypal",
        "gpay",
        "paytm",
        "phonepe",
        "wallet",
        "stripe",
        "binance",
        "coinbase",
        "authenticator",
        "totp",
        "authy",
        "bitwarden",
        "keepass",
        "1password",
        "lastpass",
        "keyguard",
        "keystore",
        "packageinstaller",
        "permissioncontroller",
      )

    fun isSensitiveOrProtectedPackage(packageName: String): Boolean {
      val lower = packageName.trim().lowercase()
      if (lower.isBlank()) return false
      return SENSITIVE_PACKAGE_KEYWORDS.any { keyword -> keyword in lower }
    }

    fun smartControlAliases(controlKey: String): List<String> =
      when (controlKey.trim().lowercase()) {
        "settings" -> listOf("Settings", "App settings", "Preferences", "সেটিংস", "Account", "Profile", "More options", "Menu")
        "menu" -> listOf("Menu", "Open navigation drawer", "Navigation menu", "More options", "Options", "মেনু", "More", "Sidebar")
        "new_chat" -> listOf("New chat", "Start a new chat", "New conversation", "Compose", "নতুন চ্যাট", "New", "Add")
        "search" -> listOf("Search", "Search apps", "Find", "সার্চ", "খুঁজুন", "Query", "Search bar")
        else -> listOf(controlKey.trim()).filter { it.isNotBlank() }
      }

    fun isEnabled(context: Context): Boolean {
      if (activeInstance?.get() != null) return true
      val expected = ComponentName(context, JarvisAccessibilityService::class.java).flattenToString()
      val enabledServices =
        try {
          Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
          )
        } catch (_: Throwable) {
          null
        } ?: return false
      return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    fun isForegroundPackageProtected(): Boolean =
      isSensitiveOrProtectedPackage(_currentForegroundPackage.value)

    fun performBack(): Boolean = activeInstance?.get()?.performGlobalAction(GLOBAL_ACTION_BACK) == true

    fun performHome(): Boolean = activeInstance?.get()?.performGlobalAction(GLOBAL_ACTION_HOME) == true

    fun performRecents(): Boolean =
      activeInstance?.get()?.performGlobalAction(GLOBAL_ACTION_RECENTS) == true

    fun openNotificationShade(): Boolean =
      activeInstance?.get()?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) == true

    fun lockScreen(): Boolean =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        activeInstance?.get()?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
      } else false

    fun scrollDown(): Boolean = activeInstance?.get()?.performDirectionalSwipe("DOWN") == true

    fun scrollUp(): Boolean = activeInstance?.get()?.performDirectionalSwipe("UP") == true

    fun swipe(direction: String): Boolean =
      activeInstance?.get()?.performDirectionalSwipe(direction) == true

    fun clickUiElement(label: String): Boolean {
      val svc = activeInstance?.get() ?: return false
      if (svc.isProtectedActiveWindow(svc.rootInActiveWindow)) return false
      return svc.clickNodeMatching(label)
    }

    fun longPressUiElement(label: String): Boolean {
      val svc = activeInstance?.get() ?: return false
      if (svc.isProtectedActiveWindow(svc.rootInActiveWindow)) return false
      return svc.longPressNodeMatching(label)
    }

    fun inputText(text: String, fieldHint: String = ""): Boolean =
      activeInstance?.get()?.inputTextMatching(text, fieldHint) == true

    fun clearActiveText(fieldHint: String = ""): Boolean =
      activeInstance?.get()?.clearTextMatching(fieldHint) == true

    fun clickSmartControl(controlKey: String): Boolean =
      activeInstance?.get()?.clickSmartControlMatching(controlKey) == true

    fun openSearchAndType(query: String): Boolean =
      activeInstance?.get()?.openSearchFieldAndType(query) == true

    fun clickNthResult(oneBasedIndex: Int): Boolean {
      val svc = activeInstance?.get() ?: return false
      if (svc.isProtectedActiveWindow(svc.rootInActiveWindow)) return false
      return svc.clickNthContentItem(oneBasedIndex)
    }

    fun readActiveScreenContent(): ScreenSnapshotSummary? =
      activeInstance?.get()?.captureScreenSnapshot()
  }
}
