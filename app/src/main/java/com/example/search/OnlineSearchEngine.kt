package com.example.search

import android.net.Uri
import com.example.model.SearchSourceResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Fast, parallel internet search client querying Wikipedia and DuckDuckGo public APIs
 * with in-memory TTL caching and zero API key exposure.
 */
class OnlineSearchEngine {
  private val client =
    OkHttpClient.Builder()
      .connectTimeout(4, TimeUnit.SECONDS)
      .readTimeout(5, TimeUnit.SECONDS)
      .build()

  private data class CacheEntry(val timestampMs: Long, val results: List<SearchSourceResult>)

  private val cache = ConcurrentHashMap<String, CacheEntry>()
  private val cacheTtlMs = 5 * 60 * 1000L

  suspend fun search(query: String): List<SearchSourceResult> =
    withContext(Dispatchers.IO) {
      val clean = query.trim()
      if (clean.isBlank()) return@withContext emptyList()

      val key = clean.lowercase()
      val cached = cache[key]
      val now = System.currentTimeMillis()
      if (cached != null && now - cached.timestampMs < cacheTtlMs) {
        return@withContext cached.results
      }

      val combined =
        coroutineScope {
          val hasBn = clean.any { it in '\u0980'..'\u09FF' }
          val bnWikiJob = if (hasBn) async { fetchWikipediaResults(clean, "bn.wikipedia.org") } else null
          val wikiJob = async { fetchWikipediaResults(clean, "en.wikipedia.org") }
          val ddgJob = async { fetchDuckDuckGoResults(clean) }
          val bnWiki = runCatching { bnWikiJob?.await().orEmpty() }.getOrDefault(emptyList())
          val wiki = runCatching { wikiJob.await() }.getOrDefault(emptyList())
          val ddg = runCatching { ddgJob.await() }.getOrDefault(emptyList())
          (bnWiki + ddg + wiki).distinctBy { it.url }.take(5)
        }

      if (combined.isNotEmpty()) {
        cache[key] = CacheEntry(now, combined)
      }
      combined
    }

  private fun fetchWikipediaResults(query: String, host: String): List<SearchSourceResult> {
    val encoded = Uri.encode(query)
    val url =
      "https://$host/w/api.php?action=query&list=search&srsearch=$encoded&srlimit=3&format=json&utf8=1"
    val req = Request.Builder().url(url).header("User-Agent", "JARVIS-Android/1.0").build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) return emptyList()
      val body = resp.body?.string().orEmpty()
      if (body.isBlank()) return emptyList()
      val json = JSONObject(body)
      val arr = json.optJSONObject("query")?.optJSONArray("search") ?: return emptyList()
      val list = mutableListOf<SearchSourceResult>()
      for (i in 0 until arr.length()) {
        val item = arr.optJSONObject(i) ?: continue
        val title = item.optString("title", "").trim()
        val rawSnippet = item.optString("snippet", "")
        val snippet = rawSnippet.replace(Regex("<[^>]*>"), "").trim()
        val timestamp = item.optString("timestamp", "").take(10)
        if (title.isNotBlank() && snippet.isNotBlank()) {
          val pageUrl = "https://$host/wiki/${Uri.encode(title.replace(' ', '_'))}"
          list.add(
            SearchSourceResult(
              title = title,
              snippet = snippet,
              url = pageUrl,
              domain = host,
              publishedDate = timestamp,
              credibilityLabel = "Encyclopedia / Reference",
            )
          )
        }
      }
      return list
    }
  }

  private fun fetchDuckDuckGoResults(query: String): List<SearchSourceResult> {
    val encoded = Uri.encode(query)
    val url = "https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1"
    val req = Request.Builder().url(url).header("User-Agent", "JARVIS-Android/1.0").build()
    client.newCall(req).execute().use { resp ->
      if (!resp.isSuccessful) return emptyList()
      val body = resp.body?.string().orEmpty()
      if (body.isBlank()) return emptyList()
      val json = JSONObject(body)
      val list = mutableListOf<SearchSourceResult>()
      val abstractText = json.optString("AbstractText", "").trim()
      val abstractUrl = json.optString("AbstractURL", "").trim()
      val heading = json.optString("Heading", query).trim()
      if (abstractText.isNotBlank() && abstractUrl.isNotBlank()) {
        list.add(
          SearchSourceResult(
            title = heading,
            snippet = abstractText,
            url = abstractUrl,
            domain = Uri.parse(abstractUrl).host ?: "duckduckgo.com",
          )
        )
      }
      val related = json.optJSONArray("RelatedTopics")
      if (related != null) {
        for (i in 0 until minOf(related.length(), 3)) {
          val item = related.optJSONObject(i) ?: continue
          val text = item.optString("Text", "").trim()
          val firstUrl = item.optString("FirstURL", "").trim()
          if (text.isNotBlank() && firstUrl.isNotBlank()) {
            list.add(
              SearchSourceResult(
                title = text.substringBefore(" - ").take(60),
                snippet = text,
                url = firstUrl,
                domain = Uri.parse(firstUrl).host ?: "duckduckgo.com",
              )
            )
          }
        }
      }
      return list
    }
  }
}
