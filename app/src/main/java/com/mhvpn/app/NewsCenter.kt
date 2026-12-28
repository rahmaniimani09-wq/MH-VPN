package com.mhvpn.app

import android.text.Html
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/** Read-only news feed from the public MH VPN Telegram channel. */
object NewsCenter {

    data class Item(
        val id: Long,
        val body: String,
        val publishedAt: Long
    )

    private const val FEED_URL = "https://t.me/s/mh_vpn_news"
    private val messagePattern = Regex(
        """<div class="[^"]*tgme_widget_message_text[^"]*"[^>]*>(.*?)</div>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val postIdPattern = Regex("""data-post="mh_vpn_news/(\d+)""", RegexOption.IGNORE_CASE)
    private val timePattern = Regex("""<time[^>]*datetime="([^"]+)""", RegexOption.IGNORE_CASE)
    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    fun fetch(onComplete: (Result<List<Item>>) -> Unit) {
        val request = Request.Builder()
            .url("$FEED_URL?mh_vpn_refresh=${System.currentTimeMillis()}")
            .header("User-Agent", "Mozilla/5.0 (Android) MH-VPN-News/2.1.8.1")
            .header("Accept", "text/html")
            .header("Cache-Control", "no-cache, no-store")
            .header("Pragma", "no-cache")
            .get()
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                onComplete(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    if (it.request.url.host != "t.me") {
                        onComplete(Result.failure(IOException("Feed redirected outside Telegram")))
                        return
                    }
                    if (!it.isSuccessful) {
                        onComplete(Result.failure(IOException("Feed returned HTTP ${it.code}")))
                        return
                    }
                    val html = it.body?.string().orEmpty()
                    if (html.isBlank()) {
                        onComplete(Result.failure(IOException("Feed response was empty")))
                        return
                    }
                    onComplete(Result.success(parse(html)))
                }
            }
        })
    }

    internal fun parse(html: String): List<Item> {
        val posts = postIdPattern.findAll(html).toList()
        val items = ArrayList<Item>()
        for (message in messagePattern.findAll(html)) {
            val post = posts.lastOrNull { it.range.first <= message.range.first } ?: continue
            val nextPost = posts.firstOrNull { it.range.first > message.range.first }
            val context = html.substring(post.range.first, nextPost?.range?.first ?: html.length)
            val body = Html.fromHtml(
                message.groupValues[1]
                    .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "<br>")
                    .replace(Regex("</p>", RegexOption.IGNORE_CASE), "<br>"),
                Html.FROM_HTML_MODE_LEGACY
            ).toString().replace('\u00a0', ' ').trim()
            if (body.isBlank() || body.equals("Channel created", ignoreCase = true)) continue
            val id = post.groupValues.getOrNull(1)?.toLongOrNull() ?: continue
            val publishedAt = timePattern.find(context)?.groupValues?.getOrNull(1)
                ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
            items.add(Item(id, body, publishedAt))
        }
        return items.distinctBy { it.id }.sortedByDescending { it.publishedAt }
    }
}
