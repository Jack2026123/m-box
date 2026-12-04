package com.github.tvbox.osc.miniapp

import android.util.Base64
import com.github.catvod.crawler.DebugLogStore
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

object MiniAppImporter {

    enum class Kind { EXPIRED, NETWORK, PARSE, TITLE_EMPTY }

    sealed interface Result {
        data class Ok(val item: MiniAppItem) : Result
        // 1.76：批量导入——一次导多个规则。
        data class Multi(val items: List<MiniAppItem>) : Result
        data class Err(val kind: Kind) : Result
    }

    private const val UA = "Mozilla/5.0"

    // logtest44 precise algorithm (AutoImportHelper.realCheckAutoText):
    // top-level parsing is ￥ segmentation, not @@. The 20 identifiers
    // below are the switch cases verified in the decompiled helper.
    // @@ is only meaningful inside home_sub / page_detail content.
    private val KNOWN_IDS = setOf(
        "home_rule",
        "home_rule_v2",
        "home_rule_url",
        "home_sub",
        "page_detail",
        "ad_url_rule",
        "web-proxy",
        "bookmark",
        "bookmark_url",
        "publish_account",
        "projection_screen",
        "require_url",
        "publish",
        "ad_block_url",
        "search_engine_v2",
        "file_url",
        "search_engine_url",
        "ad_subscribe_url",
        "js_url",
        "xiu_tan",
    )

    // StringUtil.trimBlanks: strips only \n \r \f \t from both ends.
    private fun trimBlanks(s: String): String =
        s.trim { it == '\n' || it == '\r' || it == '\u000C' || it == '\t' }

    private fun normalize(s: String): String = trimBlanks(s.trim())

    private fun isWrappedJsonCandidate(t: String): Boolean =
        t.startsWith("{") && t.endsWith("}") &&
            t.contains("col_type") && t.contains("find_rule")

    suspend fun resolve(input: String): Result = withContext(Dispatchers.IO) {
        var errCause: String? = null
        val result = try {
            val trimmed = input.trim()
            when {
                trimmed.startsWith("rule://") -> {
                    val payload = trimmed.removePrefix("rule://").replace("\n", "").trim()
                    val decoded = Base64.decode(payload, Base64.NO_WRAP).toString(Charsets.UTF_8)
                    parseShareText(decoded, trimmed)
                }
                trimmed.startsWith("{") -> {
                    if (isWrappedJsonCandidate(trimmed)) {
                        parseSlogan(
                            "海阔视界规则分享，当前分享的是：小程序￥home_rule￥$trimmed",
                            trimmed,
                        )
                    } else {
                        // AVBox extension, kept from 43: a directly pasted
                        // rule JSON (no col_type/find_rule) still imports.
                        parseRuleJson(trimmed, trimmed)
                    }
                }
                // 1.76：批量导入——JSON 数组一次导全部。
                trimmed.startsWith("[") -> parseShareText(trimmed, trimmed)
                // 1.78：批量导入——多行云口令（每行一个 云N+名字）一次全取。
                // 之前只取第一行，这份 46 条的清单只会导“河豚”一个。
                // 每行按前缀分发到对应云通道取回，再逐个解析，成功几个导几个。
                trimmed.contains("￥") -> parseShareText(trimmed, trimmed)
                trimmed.lines().map { line ->
                    var c = line.trim()
                    for (marker in listOf("小程序：", "插件：")) {
                        if (c.contains(marker)) c = c.substringBefore(marker).trim()
                    }
                    c
                }.filter { c ->
                    c.startsWith("云1oooole") || c.startsWith("云2oooole") ||
                        c.startsWith("云5oooole") || c.startsWith("云6oooole") ||
                        c.startsWith("云7oooole") || c.startsWith("云9oooole") ||
                        c.startsWith("云10oooole") || c.startsWith("http://") || c.startsWith("https://")
                }.let { codes -> codes.size >= 2 } -> {
                    val items = ArrayList<MiniAppItem>()
                    var lastErr: Kind? = null
                    for (code in trimmed.lines().map { line ->
                        var c = line.trim()
                        for (marker in listOf("小程序：", "插件：")) {
                            if (c.contains(marker)) c = c.substringBefore(marker).trim()
                        }
                        c
                    }.filter { c ->
                        c.startsWith("云1oooole") || c.startsWith("云2oooole") ||
                            c.startsWith("云5oooole") || c.startsWith("云6oooole") ||
                            c.startsWith("云7oooole") || c.startsWith("云9oooole") ||
                            c.startsWith("云10oooole") || c.startsWith("http://") || c.startsWith("https://")
                    }) {
                        val r = when {
                            code.startsWith("云1oooole") -> fetchPastebin(code)
                            code.startsWith("云2oooole") -> fetchTextdb(code)
                            code.startsWith("云5oooole") -> fetchCmd(code.removePrefix("云5oooole").trim().trimStart('/').trim(), code)
                            code.startsWith("云6oooole") -> fetchBailan(code)
                            code.startsWith("云7oooole") -> fetchNoteMs(code)
                            code.startsWith("云9oooole") -> fetchTxtpad(code)
                            code.startsWith("云10oooole") -> fetchHastebin(code)
                            else -> fetchUrl(code)
                        }
                        when (r) {
                            is Result.Ok -> items.add(r.item)
                            is Result.Multi -> items.addAll(r.items)
                            is Result.Err -> lastErr = r.kind
                        }
                    }
                    if (items.isNotEmpty()) Result.Multi(items) else Result.Err(lastErr ?: Kind.PARSE)
                }
                else -> {
                    var code = trimmed.lineSequence().firstOrNull().orEmpty().trim()
                    // Cloud-code suffixes ("小程序：…" / "插件：…" second line
                    // or trailing note) are stripped before dispatch.
                    for (marker in listOf("小程序：", "插件：")) {
                        if (code.contains(marker)) code = code.substringBefore(marker).trim()
                    }
                    when {
                        code.startsWith("云1oooole") -> fetchPastebin(code)
                        code.startsWith("云2oooole") -> fetchTextdb(code)
                        code.startsWith("云5oooole") -> fetchCmd(code.removePrefix("云5oooole").trim().trimStart('/').trim(), code)
                        code.startsWith("云6oooole") -> fetchBailan(code)
                        code.startsWith("云7oooole") -> fetchNoteMs(code)
                        code.startsWith("云9oooole") -> fetchTxtpad(code)
                        code.startsWith("云10oooole") -> fetchHastebin(code)
                        code.startsWith("http://") || code.startsWith("https://") -> fetchUrl(code)
                        else -> Result.Err(Kind.PARSE)
                    }
                }
            }
        } catch (e: IOException) {
            errCause = e.message ?: e.toString()
            Result.Err(Kind.NETWORK)
        } catch (e: Exception) {
            errCause = e.message ?: e.toString()
            Result.Err(Kind.PARSE)
        }
        if (result is Result.Err) {
            DebugLogStore.add(
                "miniapp",
                "导入失败 [" + kindText(result.kind) + "]" +
                    (errCause?.let { " 原因=$it" } ?: "") +
                    " 输入=" + input.trim().take(60).replace("\n", " "),
            )
        }
        result
    }

    private fun kindText(kind: Kind): String = when (kind) {
        Kind.EXPIRED -> "云口令已过期或内容为空"
        Kind.NETWORK -> "网络失败"
        Kind.PARSE -> "解析失败"
        Kind.TITLE_EMPTY -> "标题为空"
    }

    // 1.50：云2 · textdb（魔影 i22.java 同款）。口令形如 云2oooole/apidb/<key>，
    // 取 key 后 GET https://textdb.online/<key>；响应体是 URL-safe base64
    //（- 代 +、_ 代 /）的分享文本（海阔视界规则分享…￥home_rule_v2￥base64://@标题@<内层>），
    // 解开后走正常分享文本解析。兼容不带 /apidb/ 的直接 key 写法。
    // 1.50：云口令通道全部接上（魔影 i22.java 同款取法，之前 AVBox 只认云5/云6）。
    // 云1 pastebin → https://pastebin.com/raw/<id>
    // 云2 textdb → https://textdb.online/<key>（body 是 URL-safe base64 的分享文本）
    // 云5 cmd.im → https://cmd.im/<id>（test_box 提取，已有）
    // 云6 pasteme → https://pasteme.tyrantg.com/api/getContent/<id>（已有）
    // 云7 note.ms → https://note.ms/<id>（<textarea> 提取）
    // 云9 txtpad → https://txtpad.cn/<id>
    // 云10 hastebin → https://hastebin.com/raw/<key>（hassdtebin.com 备用）
    // 云端内容可能是裸 JSON、￥分享文本或 base64://@标题@<内层>，先由
    // unwrapCloudContent 还原成可解析的文本，再走正常分享文本解析。
    private fun unwrapCloudContent(body: String): String {
        val t = body.trim()
        if (t.isEmpty()) return t
        if (isWrappedJsonCandidate(t)) return t
        if (t.contains("￥")) return t
        val idx = t.indexOf("base64://")
        if (idx >= 0) {
            val parts = t.substring(idx + 9).split("@")
            if (parts.size >= 3) {
                val b64 = parts[2].replace('-', '+').replace('_', '/')
                    .replace("\n", "").replace("\r", "").trim()
                if (b64.isNotEmpty()) {
                    try {
                        val decoded = Base64.decode(b64, Base64.NO_WRAP).toString(Charsets.UTF_8)
                        if (decoded.contains("{") && decoded.contains("}")) return decoded
                    } catch (e: Exception) {
                    }
                }
            }
        }
        return t
    }

    private fun fetchSimple(url: String, source: String, referer: String? = null): Result {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", UA)
            if (referer != null) setRequestProperty("Referer", referer)
        }
        return try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return Result.Err(Kind.NETWORK)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            if (body.isBlank()) return Result.Err(Kind.EXPIRED)
            val text = unwrapCloudContent(body)
            if (text.isBlank()) Result.Err(Kind.EXPIRED) else parseShareText(text, source)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchPastebin(code: String): Result {
        var path = code.removePrefix("云1oooole").trim().trimStart('/').trim()
        if (path.startsWith("raw/")) path = path.removePrefix("raw/")
        val id = path.split(Regex("[\\s/]")).firstOrNull().orEmpty().trim()
        if (id.isEmpty()) return Result.Err(Kind.PARSE)
        return fetchSimple("https://pastebin.com/raw/$id", code)
    }

    private fun fetchNoteMs(code: String): Result {
        val id = code.removePrefix("云7oooole").trim().trimStart('/').trim()
            .split(Regex("[\\s/]")).firstOrNull().orEmpty().trim()
        if (id.isEmpty()) return Result.Err(Kind.PARSE)
        val url = "https://note.ms/$id"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", UA)
        }
        return try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return Result.Err(Kind.NETWORK)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            if (body.isBlank()) return Result.Err(Kind.EXPIRED)
            // note.ms 页面把内容放在 <textarea> 里，先抽出来；抽不到就按全文解析。
            val extracted = extractTextarea(body) ?: body
            val text = unwrapCloudContent(extracted)
            if (text.isBlank()) Result.Err(Kind.EXPIRED) else parseShareText(text, code)
        } finally {
            conn.disconnect()
        }
    }

    private fun extractTextarea(html: String): String? {
        val regex = Regex(
            "<textarea[^>]*>(.*?)</textarea>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val raw = regex.find(html)?.groupValues?.getOrNull(1) ?: return null
        val text = unescapeHtml(raw).trim()
        return if (text.isEmpty()) null else text
    }

    private fun fetchTxtpad(code: String): Result {
        val id = code.removePrefix("云9oooole").trim().trimStart('/').trim()
            .split(Regex("[\\s/]")).firstOrNull().orEmpty().trim()
        if (id.isEmpty()) return Result.Err(Kind.PARSE)
        return fetchSimple("https://txtpad.cn/$id", code, referer = "https://txtpad.cn/")
    }

    private fun fetchHastebin(code: String): Result {
        val path = code.removePrefix("云10oooole").trim().trimStart('/').trim()
        val key = path.split("/").lastOrNull()?.split(Regex("\\s"))?.firstOrNull().orEmpty().trim()
        if (key.isEmpty()) return Result.Err(Kind.PARSE)
        // 魔影先试 hassdtebin.com 再试 hastebin.com。
        val r1 = fetchSimple("https://hassdtebin.com/raw/$key", code)
        if (r1 is Result.Ok) return r1
        return fetchSimple("https://hastebin.com/raw/$key", code)
    }

    private fun fetchTextdb(code: String): Result {
        var path = code.removePrefix("云2oooole").trim().trimStart('/').trim()
        if (path.startsWith("apidb/")) path = path.removePrefix("apidb/")
        val key = path.split(Regex("[\\s/]")).firstOrNull().orEmpty().trim()
        if (key.isEmpty()) return Result.Err(Kind.PARSE)
        val conn = (URL("https://textdb.online/$key").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", UA)
        }
        return try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return Result.Err(Kind.NETWORK)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
            if (body.isBlank()) return Result.Err(Kind.EXPIRED)
            val normalized = body.replace('-', '+').replace('_', '/')
                .replace("\n", "").replace("\r", "").trim()
            val share = try {
                Base64.decode(normalized, Base64.NO_WRAP).toString(Charsets.UTF_8)
            } catch (e: Exception) {
                // 容错：内容本身已是明文分享文本时直接解析。
                body
            }
            if (share.isBlank()) Result.Err(Kind.EXPIRED) else parseShareText(share, code)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchCmd(id: String, source: String): Result {
        if (id.isEmpty()) return Result.Err(Kind.PARSE)
        val conn = (URL("https://cmd.im/$id").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", UA)
        }
        return try {
            val code = conn.responseCode
            if (code in 300..399) return Result.Err(Kind.EXPIRED)
            if (code != HttpURLConnection.HTTP_OK) return Result.Err(Kind.NETWORK)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val text = extractTestBox(body)
            if (text.isBlank()) Result.Err(Kind.EXPIRED) else parseShareText(text, source)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchBailan(code: String): Result {
        val id = code.removePrefix("云6oooole").trim().trimStart('/').removePrefix("xxxxxx/").trim()
        if (id.isEmpty()) return Result.Err(Kind.PARSE)
        val conn = (URL("https://pasteme.tyrantg.com/api/getContent/$id").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Referer", "https://pasteme.tyrantg.com/")
        }
        return try {
            val httpCode = conn.responseCode
            if (httpCode == HttpURLConnection.HTTP_NOT_FOUND) return Result.Err(Kind.EXPIRED)
            if (httpCode != HttpURLConnection.HTTP_OK) return Result.Err(Kind.NETWORK)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            val data = JSONObject(body).optString("data")
            if (data.isBlank()) Result.Err(Kind.EXPIRED) else parseShareText(data, code)
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchUrl(url: String): Result {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", UA)
        }
        return try {
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return Result.Err(Kind.NETWORK)
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
            if (body.isBlank()) Result.Err(Kind.PARSE) else parseShareText(body, url)
        } finally {
            conn.disconnect()
        }
    }

    internal fun extractTestBox(html: String): String {
        val regex = Regex(
            "<[^>]*class=\"[^\"]*test_box[^\"]*\"[^>]*>(.*?)</",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        val raw = regex.find(html)?.groupValues?.getOrNull(1) ?: return ""
        return unescapeHtml(raw).trim()
    }

    private fun unescapeHtml(raw: String): String =
        raw.replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&amp;", "&")

    // Top-level entry for fetched / pasted share text. ￥ segmentation
    // comes first; a bare @@ payload with no ￥ is no longer accepted
    // at this level (@@ only lives inside home_sub/page_detail content).
    // 1.76：批量导入——JSON 数组或多段分享文本一次导全部（魔影同款，一个不漏）。
    internal fun parseShareText(text: String, source: String): Result {
        val t = normalize(text)
        if (t.startsWith("[")) {
            val items = parseRuleJsonArray(t, source)
            if (items.isNotEmpty()) return Result.Multi(items)
            return Result.Err(Kind.PARSE)
        }
        if (t.contains("海阔视界规则分享")) {
            val items = parseMultiSegments(t, source)
            if (items.isNotEmpty()) return Result.Multi(items)
            // 只有一段时落到单条逻辑。
        }
        return parseOneShareText(t, source)
    }

    private fun parseOneShareText(t: String, source: String): Result {
        if (isWrappedJsonCandidate(t)) {
            return parseSlogan(
                "海阔视界规则分享，当前分享的是：小程序￥home_rule￥$t",
                source,
            )
        }
        if (t.contains("￥")) return parseSlogan(t, source)
        // AVBox extension, kept from 43: a directly pasted / linked
        // bare rule JSON still imports.
        if (t.startsWith("{")) return parseRuleJson(t, source)
        return Result.Err(Kind.PARSE)
    }

    // JSON 数组：每个元素是一个规则对象，逐个解析，成功的都收下。
    private fun parseRuleJsonArray(json: String, source: String): List<MiniAppItem> {
        val items = ArrayList<MiniAppItem>()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                when (val r = parseRuleJson(obj.toString(), source)) {
                    is Result.Ok -> items.add(r.item)
                    else -> {}
                }
            }
        } catch (e: Exception) {
        }
        return items
    }

    // 多段分享文本：每段都以“海阔视界规则分享”开头，按它切分逐段解析。
    private fun parseMultiSegments(t: String, source: String): List<MiniAppItem> {
        val items = ArrayList<MiniAppItem>()
        val marker = "海阔视界规则分享"
        val segments = t.split(marker)
        if (segments.size < 3) return items
        for (i in 1 until segments.size) {
            val seg = (marker + segments[i]).trim()
            if (seg.isEmpty()) continue
            when (val r = parseOneShareText(seg, source)) {
                is Result.Ok -> items.add(r.item)
                else -> {}
            }
        }
        return items
    }

    private fun parseSlogan(text: String, source: String): Result {
        val parts = normalize(text).split("￥")
        if (parts.size < 3) return Result.Err(Kind.PARSE)
        val id = parts[1].trim()
        if (id !in KNOWN_IDS) return Result.Err(Kind.PARSE)
        val content = normalize(parts.drop(2).joinToString("￥"))
        if (content.isEmpty()) return Result.Err(Kind.PARSE)
        return parseSloganContent(id, content, source)
    }

    private fun parseSloganContent(id: String, content: String, source: String): Result {
        if (id == "home_rule" || id == "home_rule_v2") {
            if (content.startsWith("base64://")) {
                val atParts = content.split("@")
                if (atParts.size < 3) return Result.Err(Kind.PARSE)
                val b64 = atParts[2].replace("\n", "").trim()
                if (b64.isEmpty()) return Result.Err(Kind.PARSE)
                return try {
                    val decoded = Base64.decode(b64, Base64.NO_WRAP).toString(Charsets.UTF_8).trim()
                    if (decoded.startsWith("{")) parseRuleJson(decoded, source)
                    else Result.Err(Kind.PARSE)
                } catch (e: Exception) {
                    Result.Err(Kind.PARSE)
                }
            }
            // Otherwise the content itself is JSON.
            if (content.startsWith("{")) return parseRuleJson(content, source)
            return Result.Err(Kind.PARSE)
        }
        // Other allowlisted identifiers (AVBox extension): Haikuo would
        // import these as other rule types; AVBox only has the mini-app
        // slot, so a JSON content, or a @@ payload inside the content
        // (the page_detail / home_sub shape), is extracted when present.
        if (content.startsWith("{")) return parseRuleJson(content, source)
        if (content.contains("@@")) {
            val payload = content.substringAfter("@@").trim()
            if (payload.isEmpty()) return Result.Err(Kind.PARSE)
            return try {
                val decoded = Base64.decode(payload, Base64.DEFAULT).toString(Charsets.UTF_8).trim()
                if (decoded.startsWith("{")) parseRuleJson(decoded, source)
                else Result.Err(Kind.PARSE)
            } catch (e: Exception) {
                Result.Err(Kind.PARSE)
            }
        }
        return Result.Err(Kind.PARSE)
    }

    internal fun parseRuleJson(json: String, source: String): Result {
        val obj = JSONObject(json)
        val title = obj.optString("title").trim()
        // Empty title is a silent failure in Haikuo; in AVBox it gets
        // its own kind so the prompt is distinct from decode/JSON failure.
        if (title.isEmpty()) return Result.Err(Kind.TITLE_EMPTY)
        return Result.Ok(
            MiniAppItem(
                name = title,
                icon = obj.optString("icon").trim(),
                source = source,
                category = "",
                ruleJson = json,
                addedAt = System.currentTimeMillis(),
            ),
        )
    }
}
