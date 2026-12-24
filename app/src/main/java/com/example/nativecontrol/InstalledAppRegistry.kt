package com.example.nativecontrol

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.min

data class InstalledAppEntry(
  val label: String,
  val packageName: String,
  val activityName: String = "",
) {
  val componentName: ComponentName?
    get() =
      if (packageName.isNotBlank() && activityName.isNotBlank()) {
        ComponentName(packageName, activityName)
      } else null
}

sealed class AppMatchResult {
  data class ExactMatch(val app: InstalledAppEntry) : AppMatchResult()
  data class SingleBestMatch(val app: InstalledAppEntry, val score: Double) : AppMatchResult()
  data class Ambiguous(val query: String, val candidates: List<InstalledAppEntry>) : AppMatchResult()
  data class NotFound(val query: String) : AppMatchResult()
}

/**
 * Dynamic, Play-policy-compliant installed launcher app registry.
 *
 * Uses Android's `<queries>` declaration for `ACTION_MAIN` + `CATEGORY_LAUNCHER` (NO
 * `QUERY_ALL_PACKAGES` permission required). Automatically refreshes whenever apps are installed,
 * updated, changed, or removed via a dynamic [BroadcastReceiver].
 *
 * Note: Apps intentionally hidden by the OS, disabled, work-profile isolated, or lacking a
 * launcher activity cannot be discovered by Android's standard package visibility rules.
 */
class InstalledAppRegistry(private val context: Context) {
  private val appContext = context.applicationContext
  private val _apps = MutableStateFlow<List<InstalledAppEntry>>(emptyList())
  val apps: StateFlow<List<InstalledAppEntry>> = _apps.asStateFlow()

  private var receiverRegistered = false
  private val packageChangeReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(ctx: Context?, intent: Intent?) {
        refresh()
      }
    }

  fun refresh(): List<InstalledAppEntry> {
    val discovered = queryLaunchableApps(appContext)
    _apps.value = discovered
    return discovered
  }

  fun registerPackageChangeReceiver() {
    if (receiverRegistered) return
    val filter =
      IntentFilter().apply {
        addAction(Intent.ACTION_PACKAGE_ADDED)
        addAction(Intent.ACTION_PACKAGE_REMOVED)
        addAction(Intent.ACTION_PACKAGE_REPLACED)
        addAction(Intent.ACTION_PACKAGE_CHANGED)
        addDataScheme("package")
      }
    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        appContext.registerReceiver(packageChangeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
      } else {
        appContext.registerReceiver(packageChangeReceiver, filter)
      }
      receiverRegistered = true
    } catch (_: Throwable) {
      receiverRegistered = false
    }
  }

  fun unregister() {
    if (!receiverRegistered) return
    try {
      appContext.unregisterReceiver(packageChangeReceiver)
    } catch (_: Throwable) {
    } finally {
      receiverRegistered = false
    }
  }

  fun findBestMatch(query: String): AppMatchResult {
    val current = _apps.value.ifEmpty { refresh() }
    return matchApp(query, current)
  }

  fun labelForPackage(packageName: String): String? {
    if (packageName.isBlank()) return null
    val current = _apps.value
    return current.firstOrNull { it.packageName.equals(packageName, ignoreCase = true) }?.label
  }

  companion object {
    /**
     * Multi-script alias & transliteration map covering Bengali phonetic spellings and popular
     * compact/spaced English names. Used strictly as query normalization—matching always resolves
     * against the REAL list of installed apps reported by PackageManager.
     */
    private val queryTransliterations =
      mapOf(
        "টেলিগ্রাম" to "telegram",
        "টেলীগ্রাম" to "telegram",
        "টেলিগ্র্যাম" to "telegram",
        "টেলীগ্র্যাম" to "telegram",
        "ইউটিউব" to "youtube",
        "ইউ টিউব" to "youtube",
        "ইয়ুটিউব" to "youtube",
        "ইয়ুটিউব" to "youtube",
        "ইউটুব" to "youtube",
        "হোয়াটসঅ্যাপ" to "whatsapp",
        "হোয়াটসঅ্যাপ" to "whatsapp",
        "হোয়াটস অ্যাপ" to "whatsapp",
        "হোয়াটস অ্যাপ" to "whatsapp",
        "হোয়াটস্যাপ" to "whatsapp",
        "হোয়াটস্যাপ" to "whatsapp",
        "ওয়াটসঅ্যাপ" to "whatsapp",
        "ওয়াটসঅ্যাপ" to "whatsapp",
        "টার্মাক্স" to "termux",
        "টারমাক্স" to "termux",
        "টার্মাকস" to "termux",
        "টার্মিনাল" to "termux",
        "ক্রোম" to "chrome",
        "গুগল ক্রোম" to "chrome",
        "সেটিংস" to "settings",
        "সেটিং" to "settings",
        "ক্যামেরা" to "camera",
        "ক্যমেরা" to "camera",
        "ক্যালকুলেটর" to "calculator",
        "ক্যালেন্ডার" to "calendar",
        "স্পটিফাই" to "spotify",
        "ফেসবুক" to "facebook",
        "ফেইসবুক" to "facebook",
        "মেসেঞ্জার" to "messenger",
        "মেসেঞ্জর" to "messenger",
        "মেসেন্জার" to "messenger",
        "ইনস্টাগ্রাম" to "instagram",
        "ইন্সটাগ্রাম" to "instagram",
        "জিমেইল" to "gmail",
        "গ্যালারি" to "gallery",
        "গ্যালারী" to "gallery",
        "ফটোস" to "photos",
        "ম্যাপস" to "maps",
        "গুগল ম্যাপস" to "maps",
        "ঘড়ি" to "clock",
        "ঘড়ি" to "clock",
        "ক্লক" to "clock",
        "নোটস" to "notes",
        "ফাইল" to "files",
        "ফাইল ম্যানেজার" to "files",
        "প্লে স্টোর" to "play store",
        "প্লেস্টোর" to "play store",
        "চ্যাটজিপিটি" to "chatgpt",
        "চ্যাট জিপিটি" to "chatgpt",
        "চ্যাট জি পি টি" to "chatgpt",
        "চাটজিপিটি" to "chatgpt",
        "চাট জিপিটি" to "chatgpt",
        "ওপেনএআই" to "chatgpt",
        "জেমিনি" to "gemini",
        "জেমিনাই" to "gemini",
        "জেমেনি" to "gemini",
        "গুগল জেমিনি" to "gemini",
        "গুগল জেমিনাই" to "gemini",
        "ভিডমেট" to "vidmate",
        "ভীডমেট" to "vidmate",
        "ভিটমেট" to "vidmate",
        "ভিড মেট" to "vidmate",
        "ভিট মেট" to "vidmate",
        "ভিডিওমেট" to "vidmate",
        "ভিডিও মেট" to "vidmate",
        "টেলিগ্রাফ" to "telegram",
        "বিকাশ" to "bkash",
        "নগদ" to "nagad",
        "রকেট" to "rocket",
        "টিকটক" to "tiktok",
        "টিক টক" to "tiktok",
        "ডিসকর্ড" to "discord",
        "রেডিট" to "reddit",
        "নেটফ্লিক্স" to "netflix",
        "লিংকডইন" to "linkedin",
        "স্ন্যাপচ্যাট" to "snapchat",
        "টুইটার" to "twitter",
        "গুগল" to "google",
        "ড্রাইভ" to "drive",
        "গুগল ড্রাইভ" to "drive",
        "কন্টাক্টস" to "contacts",
        "ফোন" to "phone",
        "ডায়ালার" to "phone",
        "ডায়ালার" to "phone",
        "মেসেজ" to "messages",
        "এসএমএস" to "messages",
        "জুম" to "zoom",
        "গিটহাব" to "github",
        "ক্যানভা" to "canva",
        "ভিএলসি" to "vlc",
        "ক্যাপকাট" to "capcut",
        "ক্যাপ কাট" to "capcut",
        "শেয়ারইট" to "shareit",
        "শেয়ারইট" to "shareit",
        "জাপিয়া" to "zapya",
        "জাপিয়া" to "zapya",
      )

    private val commonPackageAliases =
      mapOf(
        "chatgpt" to listOf("com.openai.chatgpt"),
        "gemini" to listOf("com.google.android.apps.bard"),
        "vidmate" to listOf("com.nemo.vidmate", "com.vidmate.video"),
        "youtube" to listOf("com.google.android.youtube"),
        "telegram" to listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"),
        "termux" to listOf("com.termux"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
        "messenger" to listOf("com.facebook.orca", "com.facebook.mlite"),
        "chrome" to listOf("com.android.chrome"),
        "settings" to listOf("com.android.settings"),
        "messages" to listOf("com.google.android.apps.messaging", "com.android.mms"),
        "sms" to listOf("com.google.android.apps.messaging", "com.android.mms"),
        "files" to listOf("com.google.android.documentsui", "com.android.documentsui"),
        "playstore" to listOf("com.android.vending"),
        "gmail" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"),
        "photos" to listOf("com.google.android.apps.photos"),
      )

    private val nonWordRegex = Regex("""[^\p{L}\p{M}\p{N}\s.]+""")
    private val multiSpaceRegex = Regex("""\s+""")

    fun queryLaunchableApps(context: Context): List<InstalledAppEntry> {
      return try {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos =
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
          } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
          }
        resolveInfos
          .mapNotNull { info ->
            val activityInfo = info.activityInfo ?: return@mapNotNull null
            val pkg = activityInfo.packageName ?: return@mapNotNull null
            val actName = activityInfo.name ?: ""
            val label = info.loadLabel(pm).toString().trim().ifBlank { pkg }
            InstalledAppEntry(label = label, packageName = pkg, activityName = actName)
          }
          .distinctBy { "${it.packageName}/${it.activityName}" }
          .sortedBy { it.label.lowercase() }
      } catch (_: Throwable) {
        emptyList()
      }
    }

    fun normalizeQuery(raw: String): String {
      val preHyphenClean =
        raw.trim()
          .lowercase()
          .replace(Regex("""-(?:এ|তে|এর)(?=\s|$|[।.,!?])"""), "")
      val cleaned =
        preHyphenClean
          .replace(nonWordRegex, " ")
          .replace(multiSpaceRegex, " ")
          .trim()
      if (cleaned.isBlank()) return ""
      queryTransliterations[cleaned]?.let { return it }
      val compact = cleaned.replace(" ", "")
      queryTransliterations.entries.firstOrNull { it.key.replace(" ", "") == compact }?.let {
        return it.value
      }
      // Strip common possessive prefixes & trailing Bengali locatives/particles (e.g., "আমার ফোনের camera" -> "camera")
      val deSuffixed =
        cleaned
          .removePrefix("আমার ফোনের ")
          .removePrefix("এই ফোনের ")
          .removePrefix("ফোনের ")
          .removePrefix("আমার ")
          .removePrefix("my phone s ")
          .removePrefix("my phone ")
          .removePrefix("my ")
          .removeSuffix(" অ্যাপটি")
          .removeSuffix(" অ্যাপটা")
          .removeSuffix(" অ্যাপ")
          .removeSuffix("অ্যাপটি")
          .removeSuffix("অ্যাপটা")
          .removeSuffix("অ্যাপ")
          .removeSuffix(" app")
          .replace(Regex("""\s+(?:এ|তে|এর)$"""), "")
          .trim()
      queryTransliterations[deSuffixed]?.let { return it }
      val deSuffixedCompact = deSuffixed.replace(" ", "")
      queryTransliterations.entries.firstOrNull { it.key.replace(" ", "") == deSuffixedCompact }?.let {
        return it.value
      }
      // Also strip Bengali locative suffixes attached directly to Bengali transliterations (e.g. "চ্যাটজিপিটিতে" -> "chatgpt")
      if (deSuffixed.any { it in '\u0980'..'\u09FF' }) {
        val bnStem =
          deSuffixed
            .removeSuffix("টিতে")
            .removeSuffix("টাতে")
            .removeSuffix("তে")
            .removeSuffix("এ")
            .trim()
        queryTransliterations[bnStem]?.let { return it }
        val bnStemCompact = bnStem.replace(" ", "")
        queryTransliterations.entries.firstOrNull { it.key.replace(" ", "") == bnStemCompact }?.let {
          return it.value
        }
      }
      return deSuffixed.ifBlank { cleaned }
    }

    fun compactToken(raw: String): String =
      raw.lowercase().replace(Regex("""[^\p{L}\p{M}\p{N}]+"""), "")

    private fun tokenize(raw: String): Set<String> =
      raw.lowercase()
        .replace(nonWordRegex, " ")
        .split(Regex("""[\s._-]+"""))
        .filter { it.length >= 2 }
        .toSet()

    /**
     * Multi-tier deterministic matcher:
     * 1. Exact normalized label, compact label, or exact package name.
     * 2. Known package alias check against REAL installed list.
     * 3. Word/token prefix, compact substring, package segment, and Levenshtein fuzzy similarity.
     *
     * Returns [AppMatchResult.Ambiguous] when two or more distinct apps have close scores,
     * and [AppMatchResult.NotFound] when no installed app matches closely enough.
     * NEVER returns an unrelated fallback app.
     */
    fun matchApp(
      rawQuery: String,
      installedApps: List<InstalledAppEntry>,
    ): AppMatchResult {
      val norm = normalizeQuery(rawQuery)
      if (norm.isBlank() || installedApps.isEmpty()) {
        return AppMatchResult.NotFound(rawQuery.trim())
      }
      val compactQuery = compactToken(norm)
      if (compactQuery.isBlank()) return AppMatchResult.NotFound(rawQuery.trim())

      val dedupedApps = installedApps.distinctBy { it.packageName }

      // Tier 1: Exact package name match
      dedupedApps.firstOrNull { it.packageName.equals(norm, ignoreCase = true) }?.let {
        return AppMatchResult.ExactMatch(it)
      }

      // Tier 1b: Exact normalized or compact label match
      val exactLabelMatches =
        dedupedApps.filter { entry ->
          val lblNorm = normalizeQuery(entry.label)
          lblNorm == norm || compactToken(entry.label) == compactQuery
        }
      when {
        exactLabelMatches.size == 1 -> return AppMatchResult.ExactMatch(exactLabelMatches.first())
        exactLabelMatches.size > 1 ->
          return AppMatchResult.Ambiguous(rawQuery.trim(), exactLabelMatches.take(5))
      }

      // Tier 2: Known canonical package match (still strictly verified against installed list)
      val aliasPkgs = commonPackageAliases[compactQuery].orEmpty()
      if (aliasPkgs.isNotEmpty()) {
        for (pkg in aliasPkgs) {
          dedupedApps.firstOrNull { it.packageName.equals(pkg, ignoreCase = true) }?.let {
            return AppMatchResult.ExactMatch(it)
          }
        }
      }

      // Tier 3: Scored fuzzy, compact, token & package-segment matching
      val queryTokens = tokenize(norm)
      val scored =
        dedupedApps
          .mapNotNull { entry ->
            val score = computeMatchScore(norm, compactQuery, queryTokens, entry)
            if (score >= MIN_CONFIDENT_SCORE) entry to score else null
          }
          .sortedByDescending { it.second }

      if (scored.isEmpty()) {
        return AppMatchResult.NotFound(rawQuery.trim())
      }

      val (bestApp, bestScore) = scored.first()
      if (scored.size == 1) {
        return if (bestScore >= 0.98) AppMatchResult.ExactMatch(bestApp)
        else AppMatchResult.SingleBestMatch(bestApp, bestScore)
      }

      val runnerUpScore = scored[1].second
      // If two distinct apps are close contenders (and best isn't clearly dominant), ask user!
      return if (bestScore < 0.96 && (bestScore - runnerUpScore) < AMBIGUITY_MARGIN) {
        val candidates = scored.take(4).filter { (bestScore - it.second) < 0.14 }.map { it.first }
        if (candidates.size > 1) {
          AppMatchResult.Ambiguous(rawQuery.trim(), candidates)
        } else {
          AppMatchResult.SingleBestMatch(bestApp, bestScore)
        }
      } else {
        if (bestScore >= 0.98) AppMatchResult.ExactMatch(bestApp)
        else AppMatchResult.SingleBestMatch(bestApp, bestScore)
      }
    }

    private fun computeMatchScore(
      normQuery: String,
      compactQuery: String,
      queryTokens: Set<String>,
      entry: InstalledAppEntry,
    ): Double {
      val lblLower = entry.label.trim().lowercase()
      val lblCompact = compactToken(entry.label)
      val pkgLower = entry.packageName.lowercase()
      val pkgSegments = pkgLower.split('.').filter { it !in IGNORED_PKG_SEGMENTS }
      val lblTokens = tokenize(entry.label)

      if (lblCompact == compactQuery) return 1.0
      if (lblLower == normQuery) return 1.0

      var best = 0.0

      // Prefix match on compact or normalized label (e.g., "chat gpt" -> "ChatGPT")
      if (compactQuery.length >= 3 && lblCompact.startsWith(compactQuery)) {
        val ratio = compactQuery.length.toDouble() / max(1, lblCompact.length)
        best = max(best, 0.80 + 0.16 * ratio)
      }

      // Contained substring on compact label (only when query >= 4 chars to avoid false hits)
      if (compactQuery.length >= 4 && compactQuery in lblCompact) {
        val ratio = compactQuery.length.toDouble() / max(1, lblCompact.length)
        best = max(best, 0.72 + 0.20 * ratio)
      }

      // Exact package segment match (e.g., "vidmate" -> "com.nemo.vidmate")
      if (compactQuery.length >= 3 && pkgSegments.any { compactToken(it) == compactQuery }) {
        best = max(best, 0.89)
      } else if (compactQuery.length >= 4 && pkgSegments.any { compactQuery in compactToken(it) }) {
        best = max(best, 0.74)
      }

      // Token overlap (e.g., "google drive" vs "Google Drive")
      if (queryTokens.isNotEmpty() && lblTokens.isNotEmpty()) {
        val matched = queryTokens.count { qt -> lblTokens.any { it == qt || (qt.length >= 3 && it.startsWith(qt)) } }
        val recall = matched.toDouble() / queryTokens.size
        val precision = matched.toDouble() / lblTokens.size
        if (matched > 0) {
          val f1 = (2.0 * recall * precision) / (recall + precision)
          best = max(best, 0.55 + 0.40 * f1)
        }
      }

      // Fuzzy Levenshtein similarity against compact label & significant package segments
      if (compactQuery.length >= 4 && lblCompact.isNotEmpty()) {
        val sim = similarityRatio(compactQuery, lblCompact)
        val minFuzzy = if (compactQuery.length >= 6 && lblCompact.length >= 6) 0.70 else 0.76
        if (sim >= minFuzzy) {
          best = max(best, if (sim >= 0.76) sim * 0.94 else 0.72 + (sim - 0.70) * 0.5)
        }
      }
      if (compactQuery.length >= 5 && lblCompact.length >= 5) {
        val qSkel = consonantSkeleton(compactQuery)
        val lSkel = consonantSkeleton(lblCompact)
        if (qSkel.length >= 4 && qSkel == lSkel) {
          best = max(best, 0.82)
        }
      }
      if (compactQuery.length >= 5) {
        for (seg in pkgSegments) {
          val segCompact = compactToken(seg)
          if (segCompact.length >= 4) {
            val sim = similarityRatio(compactQuery, segCompact)
            if (sim >= 0.80) {
              best = max(best, sim * 0.90)
            }
          }
        }
      }

      return best.coerceIn(0.0, 1.0)
    }

    private fun consonantSkeleton(s: String): String =
      s.lowercase().filter { it in 'a'..'z' && it !in "aeiou" }

    internal fun similarityRatio(a: String, b: String): Double {
      if (a == b) return 1.0
      val maxLen = max(a.length, b.length)
      if (maxLen == 0) return 1.0
      val dist = levenshteinDistance(a, b)
      return (1.0 - (dist.toDouble() / maxLen)).coerceIn(0.0, 1.0)
    }

    internal fun levenshteinDistance(a: String, b: String): Int {
      if (a.isEmpty()) return b.length
      if (b.isEmpty()) return a.length
      var prev = IntArray(b.length + 1) { it }
      var curr = IntArray(b.length + 1)
      for (i in 1..a.length) {
        curr[0] = i
        val ca = a[i - 1]
        for (j in 1..b.length) {
          val cost = if (ca == b[j - 1]) 0 else 1
          curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
        }
        val tmp = prev
        prev = curr
        curr = tmp
      }
      return prev[b.length]
    }

    private const val MIN_CONFIDENT_SCORE = 0.68
    private const val AMBIGUITY_MARGIN = 0.12
    private val IGNORED_PKG_SEGMENTS = setOf("com", "org", "net", "app", "apps", "android", "google", "inc", "mobile", "lite")
  }
}
