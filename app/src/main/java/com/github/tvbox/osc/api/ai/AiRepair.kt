package com.github.tvbox.osc.api.ai

import android.text.TextUtils
import com.github.tvbox.osc.base.App
import com.github.tvbox.osc.util.FloatLog
import com.github.tvbox.osc.util.LOG
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

// 1.45 AI 修源引擎（按 1.0.4 api/ai/ 的 AVBox 形态，分两档）。
// 第一档无 key 可用：取证（魔改 FloatLog / avbox_floatlog.txt）、分型、域名检查、
// 备份/原子写/报告。第二档模型修源与整站重写必须用户给 key 才能开；
// 未配置时直接拒绝，绝不发模型请求、不静默烧钱。
object AiRepair {

    data class Diagnosis(
        val category: String,
        val summary: String,
        val evidence: List<String>,
        val domainStatus: String,
    )

    data class TestResult(val ok: Boolean, val message: String, val elapsedMs: Long = 0)

    private fun client(timeoutSec: Long): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(timeoutSec, TimeUnit.SECONDS)
            .readTimeout(timeoutSec, TimeUnit.SECONDS)
            .writeTimeout(timeoutSec, TimeUnit.SECONDS)
            .build()
    }

    // 第一档：诊断（不需要 key）。
    suspend fun diagnose(subscriptionUrl: String, siteKey: String?): Diagnosis {
        val evidence = withContext(Dispatchers.IO) { collectEvidence(subscriptionUrl, siteKey) }
        // 3.73 R10：日志里没有证据时不要直接判“未分型”就让模型盲修——先对订阅地址做一次
        // 实时探活（GET 取状态 + 正文头），探活结果本身就是证据；探活也失败才提示盲修风险。
        val liveEvidence = if (evidence.isEmpty()) {
            withContext(Dispatchers.IO) { liveProbe(subscriptionUrl) }
        } else emptyList()
        val allEvidence = evidence + liveEvidence
        val category = triage(allEvidence)
        val domainStatus = withContext(Dispatchers.IO) { checkDomain(subscriptionUrl) }
        val summary = buildString {
            append("分型：").append(category).append("\n")
            append("订阅：").append(if (subscriptionUrl.isEmpty()) "（未填）" else subscriptionUrl).append("\n")
            if (!siteKey.isNullOrEmpty()) append("单源：").append(siteKey).append("\n")
            append("域名：").append(domainStatus).append("\n")
            if (evidence.isEmpty()) append("注意：日志里没有该源的失败证据，本次诊断靠实时探活；若探活也失败，修复可能是盲修，建议先在 App 里跑一次该源再修。\n")
            append("证据 ").append(allEvidence.size).append(" 条（取自悬浮日志 avbox_floatlog.txt")
            if (liveEvidence.isNotEmpty()) append(" + 实时探活")
            append("）")
        }
        return Diagnosis(category, summary, allEvidence, domainStatus)
    }

    // 3.73 R10：实时探活——对订阅地址发一次 GET，返回状态码 + 正文头 200 字当证据。
    // 探活失败也返回一条证据（写明原因），调用方据此提示盲修风险。
    private fun liveProbe(subscriptionUrl: String): List<String> {
        val url = subscriptionUrl.trim()
        if (url.isEmpty()) return listOf("实时探活：未填订阅地址，无法探活")
        if (url.startsWith("file://") || File(url).exists()) return listOf("实时探活：本地文件，跳过探活")
        if (!url.startsWith("http://") && !url.startsWith("https://")) return listOf("实时探活：非 http(s) 地址，跳过探活")
        return try {
            val request = Request.Builder().url(url).get().build()
            client(10).newCall(request).execute().use { response ->
                // 读正文头 2KB（不用 readNBytes，那是 API 33+，minSdk 24）。
                val head = try {
                    val stream = response.body?.byteStream()
                    if (stream == null) "" else {
                        val buf = ByteArray(2048)
                        var read = 0
                        var n = stream.read(buf, 0, buf.size)
                        while (n > 0) {
                            read += n
                            if (read >= buf.size) break
                            n = stream.read(buf, read, buf.size - read)
                        }
                        String(buf, 0, read, Charsets.UTF_8)
                    }
                } catch (ignored: Throwable) {
                    ""
                }.replace(Regex("\\s+"), " ").take(200)
                listOf("实时探活：GET $url → HTTP ${response.code}，正文头：$head")
            }
        } catch (e: Throwable) {
            listOf("实时探活失败：GET $url 连不上（" + (e.message ?: e.javaClass.simpleName) + "），建议先在 App 里跑一次该源再修")
        }
    }

    private fun collectEvidence(subscriptionUrl: String, siteKey: String?): List<String> {
        val lines = ArrayList<String>()
        try {
            if (AiConfig.isLogEnabled()) {
                val app = App.getInstance()
                val file = if (app != null) File(app.filesDir, "avbox_floatlog.txt") else null
                if (file != null && file.exists()) {
                    val bytes = file.readBytes()
                    val tail = if (bytes.size > 200 * 1024) bytes.copyOfRange(bytes.size - 200 * 1024, bytes.size) else bytes
                    val text = String(tail, Charsets.UTF_8)
                    for (line in text.lines()) {
                        if (line.isBlank()) continue
                        if (!siteKey.isNullOrEmpty() && line.contains(siteKey)) lines.add(line.take(300))
                        else if (line.contains("失败") || line.contains("错误") || line.contains("Exception") ||
                            line.contains("timeout") || line.contains("Timeout") || line.contains("404") ||
                            line.contains("500") || line.contains("空")
                        ) {
                            lines.add(line.take(300))
                        }
                    }
                }
            }
            if (lines.isEmpty()) {
                for (entry in FloatLog.snapshot()) {
                    val text = (entry.tag ?: "") + " " + entry.text
                    if (!siteKey.isNullOrEmpty() && text.contains(siteKey)) lines.add(text.take(300))
                    if (lines.size >= 20) break
                }
            }
        } catch (e: Throwable) {
            LOG.e("AiRepair", e)
        }
        return lines.takeLast(20)
    }

    // 分型：按证据关键词分到网络/域名、解析/规则、空数据、播放、未分型五档。
    private fun triage(evidence: List<String>): String {
        if (evidence.isEmpty()) return "未分型（日志里没有相关失败证据）"
        val joined = evidence.joinToString("\n")
        return when {
            joined.contains("UnknownHost") || joined.contains("timeout") || joined.contains("Timeout") ||
                joined.contains("Connect") || joined.contains("SSL") ||
                joined.contains("实时探活失败") || joined.contains("连不上") -> "网络/域名问题"
            joined.contains("解析") || joined.contains("JSON") || joined.contains("规则") ||
                joined.contains("parse") || joined.contains("Parse") -> "解析/规则问题"
            joined.contains("空") || joined.contains("0条") || joined.contains("无数据") -> "空数据问题"
            joined.contains("播放") || joined.contains("地址") -> "播放地址问题"
            else -> "未分型（有失败证据，需人工看报告）"
        }
    }

    private fun checkDomain(subscriptionUrl: String): String {
        if (!AiConfig.isWebEnabled()) return "已关闭网页取证"
        val url = subscriptionUrl.trim()
        if (url.isEmpty()) return "未填订阅地址"
        if (url.startsWith("file://") || File(url).exists()) return "本地文件，跳过域名检查"
        if (!url.startsWith("http://") && !url.startsWith("https://")) return "非 http(s) 地址，跳过域名检查"
        return try {
            val request = Request.Builder().url(url).head().build()
            val response = client(10).newCall(request).execute()
            val code = response.code
            response.close()
            if (code in 200..399) "可达 HTTP $code" else "HTTP $code（可能已失效）"
        } catch (e: Throwable) {
            "连不上：" + (e.message ?: e.javaClass.simpleName)
        }
    }

    fun buildReport(subName: String, subUrl: String, diagnosis: Diagnosis): String {
        return buildString {
            append("# AI 诊断报告\n\n")
            append("订阅：").append(subName).append("\n")
            append("地址：").append(subUrl).append("\n\n")
            append(diagnosis.summary).append("\n\n")
            append("## 证据\n\n")
            if (diagnosis.evidence.isEmpty()) append("（无）\n") else {
                for (line in diagnosis.evidence) append("- ").append(line).append("\n")
            }
            append("\n> 本报告由第一档（无 key）诊断生成；模型修源需在 AI 设置里填 Key 后才能开。\n")
        }
    }

    fun saveReport(text: String): File? {
        return try {
            val dir = File(App.getInstance()?.cacheDir, "ai_repair")
            if (!dir.exists()) dir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.CHINA).format(Date())
            val file = File(dir, "ai_report_$stamp.txt")
            file.writeText(text, Charsets.UTF_8)
            file
        } catch (e: Throwable) {
            LOG.e("AiRepair", e)
            null
        }
    }

    // 备份：本次修复专用时间戳备份，永不与历史备份互相覆盖（按 1.0.4 AiStore）。
    // 3.73 R6：时间戳精确到毫秒；同一毫秒内两次覆盖仍可能撞名，撞名时加 _2/_3… 后缀。
    fun backupOf(path: String): File {
        val src = File(path)
        val name = src.name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.CHINA).format(Date())
        var candidate = File(src.parentFile, base + "_备份_" + stamp + ext)
        var n = 2
        while (candidate.exists()) {
            candidate = File(src.parentFile, base + "_备份_" + stamp + "_" + n + ext)
            n++
        }
        return candidate
    }

    // 原子写：先写同目录临时文件再改名，避免半截文件。
    // 3.73 O4：tmp 文件名加时间戳后缀，同一文件并发写回不互踩；两条非原子回退记日志。
    fun writeAtomic(path: String, content: String): Boolean {
        if (path.isEmpty()) return false
        val target = File(path)
        val dir = target.parentFile
        if (dir != null && !dir.exists()) dir.mkdirs()
        val tmp = File("$path.aibak.tmp." + System.currentTimeMillis())
        return try {
            FileOutputStream(tmp).use { it.write(content.toByteArray(Charsets.UTF_8)) }
            if (target.exists() && !target.delete()) {
                LOG.d("AiRepair", "writeAtomic 回退到直接写（目标删不掉，非原子）：" + path)
                target.writeText(content, Charsets.UTF_8)
                tmp.delete()
                return true
            }
            if (tmp.renameTo(target)) return true
            LOG.d("AiRepair", "writeAtomic 回退到直接写（改名失败，非原子）：" + path)
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
            true
        } catch (e: Throwable) {
            LOG.e("AiRepair", e)
            false
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    // 3.73：最近一次修源的逐轮复测报告（面板读来记日志；修源是单任务串行，无并发写）。
    @Volatile
    var lastRepairReport: String = ""
        private set

    // 3.73 H1：修后复测结果——探活修过的 api 地址，给本轮打分。
    // reachable=true 表示修后 api 可达；score 越高越好；note 是给模型与用户的复测结论。
    data class RuleVerify(val score: Int, val reachable: Boolean, val note: String)

    // 3.73 H1：探活一个 api 地址。返回 HTTP 状态码；-1 = 网络异常（未验证，不判死，
    // 海外 IP 下个别站 HEAD 可能失败）；-2 = 不是 http(s) 地址或本地文件，无法探活。
    // 部分站禁 HEAD（405/501）时改用 Range GET 再探一次。
    fun probeApiStatus(url: String): Int {
        val u = url.trim()
        if (u.isEmpty()) return -2
        if (u.startsWith("file://") || File(u).exists()) return -2
        if (!u.startsWith("http://") && !u.startsWith("https://")) return -2
        return try {
            val head = Request.Builder().url(u).head().build()
            val code = client(10).newCall(head).execute().use { it.code }
            if (code == 405 || code == 501) {
                val get = Request.Builder().url(u).addHeader("Range", "bytes=0-0").get().build()
                client(10).newCall(get).execute().use { it.code }
            } else code
        } catch (e: Throwable) {
            -1
        }
    }

    private fun hostOfUrl(url: String): String {
        return try {
            java.net.URI(url.trim()).host.orEmpty().lowercase(Locale.ROOT)
        } catch (ignored: Throwable) {
            ""
        }
    }

    // 3.73 H1：复测一轮修复产物——只认 JSON 解析 + key 一致不够，还要探活修过的 api。
    // 打分：修后 api 可达 +3、明确已死（HTTP>=400）-3、网络异常 0（未验证，不判死）；
    // 域名换过 +1；原地址可达、修后死了再 -2（回归）；原地址已死、修后可达再 +2（修好）。
    fun verifyRepairedRule(originalJson: String, originalApiStatus: Int, repairedJson: String): RuleVerify {
        val originalApi = try { JSONObject(originalJson).optString("api", "") } catch (ignored: Throwable) { "" }
        val repairedApi = try { JSONObject(repairedJson).optString("api", "") } catch (ignored: Throwable) { "" }
        if (repairedApi.isBlank()) return RuleVerify(0, false, "复测：修后规则没有 api 地址，无法探活")
        val status = probeApiStatus(repairedApi)
        var score = 0
        val note = StringBuilder("复测：")
        when {
            status in 200..399 -> {
                score += 3
                note.append("修后 api 可达 HTTP ").append(status)
            }
            status >= 400 -> {
                score -= 3
                note.append("修后 api 返回 HTTP ").append(status).append("（地址可能已死）")
            }
            status == -1 -> note.append("修后 api 未能验证（网络异常，可能是海外 IP 探不通）")
            else -> note.append("修后 api 不是 http(s) 地址，无法探活")
        }
        if (hostOfUrl(repairedApi).isNotEmpty() && hostOfUrl(repairedApi) != hostOfUrl(originalApi)) {
            score += 1
            note.append("；域名已换")
        }
        if (originalApiStatus in 200..399 && status >= 400) {
            score -= 2
            note.append("；比原地址更差（原地址可达）")
        }
        if (originalApiStatus >= 400 && status in 200..399) {
            score += 2
            note.append("；原地址已死、修后可达，已修复域名问题")
        }
        return RuleVerify(score, status in 200..399, note.toString())
    }

    // 第二档：模型修源（单源）。未配置直接拒绝，不发任何模型请求。
    // 3.73 H1+H2：渐进修复 + 修完复测 + 记分取最优——
    // 每轮以当前最好一版为基线继续改（不再从原始 JSON 从头重来），把上一轮的复测结论
    // 也喂给模型；每轮产物都探活打分，最后采纳得分最高的一轮（不再默认最后一轮）。
    // 复测明确“修后比原版更差”（原地址可达、修后已死）的轮次不会成为最优。
    suspend fun repairSite(siteJson: String, diagnosisText: String): Result<String> {
        if (!AiConfig.isConfigured()) {
            return Result.failure(
                IllegalStateException("AI 未配置：请先在 AI 设置里填 Key（Base URL 与模型已有缺省），未配置时不发任何模型请求"),
            )
        }
        if (siteJson.isBlank()) return Result.failure(IllegalStateException("单源规则 JSON 为空，无法修源"))
        val originalKey = try {
            JSONObject(siteJson).optString("key", "")
        } catch (e: Throwable) {
            ""
        }
        val originalApi = try {
            JSONObject(siteJson).optString("api", "")
        } catch (e: Throwable) {
            ""
        }
        // 原地址状态只探一次，供各轮复测对比（回归惩罚 / 修复奖励）。
        val originalApiStatus = withContext(Dispatchers.IO) { probeApiStatus(originalApi) }
        var baseline = siteJson
        var bestJson: String? = null
        var bestScore = Int.MIN_VALUE
        var bestRound = 0
        var lastError = ""
        var lastVerifyNote = ""
        val report = StringBuilder()
        val rounds = AiConfig.getRounds()
        for (round in 1..rounds) {
            try {
                val repaired = withContext(Dispatchers.IO) {
                    callModel(baseline, diagnosisText, lastError, lastVerifyNote, round)
                }
                val parsed = JSONObject(repaired)
                val key = parsed.optString("key", "")
                if (!originalKey.isEmpty() && key != originalKey) {
                    lastError = "返回的 key 与原规则不一致（原=$originalKey，返回=$key），请只修失效字段、保持 key 不变"
                    lastVerifyNote = ""
                    report.append("第 ").append(round).append(" 轮：key 不一致，未采纳。")
                    continue
                }
                // H1：修完复测——探活修过的 api，给本轮打分。
                val verify = withContext(Dispatchers.IO) {
                    verifyRepairedRule(siteJson, originalApiStatus, repaired)
                }
                report.append("第 ").append(round).append(" 轮：得分 ").append(verify.score)
                    .append("（").append(verify.note).append("）。")
                if (verify.score > bestScore) {
                    bestScore = verify.score
                    bestJson = repaired
                    bestRound = round
                }
                // H2：下一轮以当前最好一版为基线继续改，并把本轮复测结论喂给模型。
                baseline = bestJson ?: baseline
                lastError = ""
                lastVerifyNote = verify.note
            } catch (e: Throwable) {
                lastError = e.message ?: e.javaClass.simpleName
                lastVerifyNote = ""
                report.append("第 ").append(round).append(" 轮：模型调用失败（").append(lastError).append("）。")
                LOG.e("AiRepair", e)
            }
        }
        val best = bestJson
        if (best != null) {
            lastRepairReport = report.toString() + "采纳第 " + bestRound + " 轮（得分 " + bestScore + "）。"
            return Result.success(best)
        }
        lastRepairReport = report.toString()
        return Result.failure(IllegalStateException("模型修源 $rounds 轮均未返回可用 JSON：$lastError"))
    }

    private fun callModel(baselineJson: String, diagnosisText: String, lastError: String, verifyNote: String, round: Int): String {
        val body = JSONObject()
        body.put("model", AiConfig.getModel())
        body.put("temperature", 0)
        body.put("stream", false)
        val messages = JSONArray()
        val system = JSONObject()
        system.put("role", "system")
        system.put("content", AiSkillPack.systemPrefix() + "你是影视源规则修复助手。只输出修复后的 JSON 对象，不要解释、不要 markdown 包裹。保持 key 不变，只修失效字段。")
        messages.put(system)
        val user = JSONObject()
        user.put("role", "user")
        val prompt = buildString {
            append("待修单源规则 JSON（当前第 ").append(round).append(" 轮基线；")
            if (round == 1) append("第 1 轮是原始规则")
            else append("第 2 轮起是上一轮评分最高的修复结果，请在它的基础上继续改，不要从头重写")
            append("）：\n").append(baselineJson).append("\n\n")
            append("诊断：\n").append(diagnosisText).append("\n")
            if (!lastError.isEmpty()) append("\n上一轮问题：").append(lastError).append("\n请修正后重新输出完整 JSON。\n")
            if (!verifyNote.isEmpty()) append("\n上一轮复测：").append(verifyNote).append("。请按复测结论继续改。\n")
        }
        user.put("content", prompt)
        messages.put(user)
        body.put("messages", messages)
        val request = Request.Builder()
            .url(AiConfig.chatUrl())
            .addHeader("Authorization", "Bearer " + AiConfig.getApiKey())
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client(120).newCall(request).execute().use { response ->
            val text = response.body?.string() ?: ""
            if (!response.isSuccessful) throw IllegalStateException("模型接口 HTTP " + response.code + "：" + text.take(200))
            val json = JSONObject(text)
            val choices = json.optJSONArray("choices") ?: throw IllegalStateException("模型返回里没有 choices")
            if (choices.length() == 0) throw IllegalStateException("模型返回 choices 为空")
            val message = choices.getJSONObject(0).optJSONObject("message")
            val content = message?.optString("content", "") ?: ""
            val start = content.indexOf('{')
            val end = content.lastIndexOf('}')
            if (start < 0 || end <= start) throw IllegalStateException("模型返回里没有 JSON 对象")
            return content.substring(start, end + 1)
        }
    }

    // 连通性测试：发一条最小对话请求，一次验地址通、Key 对、模型名存在三件事。
    suspend fun testConnection(): TestResult {
        if (!AiConfig.isConfigured()) return TestResult(false, "未配置：请先填 Key（Base URL 与模型已有缺省）")
        return try {
            val body = JSONObject()
            body.put("model", AiConfig.getModel())
            body.put("temperature", 0)
            body.put("max_tokens", 8)
            body.put("stream", false)
            val messages = JSONArray()
            val one = JSONObject()
            one.put("role", "user")
            one.put("content", "ping")
            messages.put(one)
            body.put("messages", messages)
            val request = Request.Builder()
                .url(AiConfig.chatUrl())
                .addHeader("Authorization", "Bearer " + AiConfig.getApiKey())
                .addHeader("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val text = withContext(Dispatchers.IO) {
                client(60).newCall(request).execute().use { response ->
                    val t = response.body?.string() ?: ""
                    if (!response.isSuccessful) throw IllegalStateException("HTTP " + response.code + "：" + t.take(200))
                    t
                }
            }
            val choices = JSONObject(text).optJSONArray("choices")
            if (choices == null || choices.length() == 0) TestResult(false, "接口通了，但返回里没有 choices（不是对话接口，或该模型不支持对话）")
            else TestResult(true, "连接正常")
        } catch (e: Throwable) {
            TestResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    // 1.46：按字段值测试（设置对话框用，不依赖已保存配置；结果带耗时毫秒）。
    suspend fun testModel(baseUrl: String, apiKey: String, model: String): TestResult {
        val base = baseUrl.trim()
        val key = apiKey.trim()
        val name = model.trim()
        if (base.isEmpty() || key.isEmpty() || name.isEmpty()) return TestResult(false, "未配置：请先填 Base URL、Key 与模型")
        return try {
            val body = JSONObject()
            body.put("model", name)
            body.put("temperature", 0)
            body.put("max_tokens", 8)
            body.put("stream", false)
            val messages = JSONArray()
            val one = JSONObject()
            one.put("role", "user")
            one.put("content", "ping")
            messages.put(one)
            body.put("messages", messages)
            val request = Request.Builder()
                .url(AiConfig.chatUrl(base))
                .addHeader("Authorization", "Bearer " + key)
                .addHeader("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val start = System.currentTimeMillis()
            val text = withContext(Dispatchers.IO) {
                client(60).newCall(request).execute().use { response ->
                    val t = response.body?.string() ?: ""
                    if (!response.isSuccessful) throw IllegalStateException("HTTP " + response.code + "：" + t.take(200))
                    t
                }
            }
            val elapsed = System.currentTimeMillis() - start
            val choices = JSONObject(text).optJSONArray("choices")
            if (choices == null || choices.length() == 0) TestResult(false, "接口通了，但返回里没有 choices（不是对话接口，或该模型不支持对话）", elapsed)
            else TestResult(true, "连接正常", elapsed)
        } catch (e: Throwable) {
            TestResult(false, e.message ?: e.javaClass.simpleName)
        }
    }

    // 1.46：拉取模型列表（OpenAI 兼容 GET {base}/models；失败时抛错，由调用方展示）。
    suspend fun listModels(baseUrl: String, apiKey: String): List<String> {
        var base = baseUrl.trim()
        while (base.endsWith("/")) base = base.substring(0, base.length - 1)
        if (base.isEmpty() || apiKey.isEmpty()) throw IllegalStateException("未配置：请先填 Base URL 与 Key")
        val request = Request.Builder()
            .url(base + "/models")
            .addHeader("Authorization", "Bearer " + apiKey.trim())
            .build()
        val text = withContext(Dispatchers.IO) {
            client(30).newCall(request).execute().use { response ->
                val t = response.body?.string() ?: ""
                if (!response.isSuccessful) throw IllegalStateException("HTTP " + response.code + "：" + t.take(200))
                t
            }
        }
        val out = ArrayList<String>()
        val data = JSONObject(text).optJSONArray("data")
        if (data != null) {
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id") ?: ""
                if (id.isNotEmpty()) out.add(id)
            }
        }
        return out
    }

    // 3.73 R6 修正：Android 内置 org.json 的 JSONObject 没有 similar()（那是新版 org.json-java
    // 才有的方法），这里自己做顺序无关的深比较：对象比 key 集合 + 逐值递归，数组比长度 + 逐项递归。
    private fun jsonDeepEquals(a: Any?, b: Any?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        if (a is JSONObject && b is JSONObject) {
            if (a.length() != b.length()) return false
            val keys = a.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!b.has(k)) return false
                if (!jsonDeepEquals(a.opt(k), b.opt(k))) return false
            }
            return true
        }
        if (a is JSONArray && b is JSONArray) {
            if (a.length() != b.length()) return false
            for (i in 0 until a.length()) {
                if (!jsonDeepEquals(a.opt(i), b.opt(i))) return false
            }
            return true
        }
        if (a === JSONObject.NULL || b === JSONObject.NULL) return a === b
        return a == b
    }

    // 本地配置文件写回：按 key 替换 sites 里的一条，备份＋原子写；远程订阅返回 null（无法写回）。
    // 3.73 R6：originalJson 是修源开始时读入内存的该源快照（可空）。写回前比对磁盘上同 key
    // 的当前内容与快照是否一致——配置在对话框打开后被外部改过时，拒绝写回（修旧版盖新版），
    // 提示用户重新打开源列表再修。originalJson 为空时跳过比对（保持旧调用兼容）。
    fun applyRepairedToLocalConfig(configPath: String, repairedJson: String, originalJson: String? = null): String? {
        return try {
            val file = File(configPath)
            if (!file.exists()) return "本地配置文件不存在：$configPath"
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val sites = root.optJSONArray("sites") ?: return "配置文件里没有 sites 数组"
            val repaired = JSONObject(repairedJson)
            val key = repaired.optString("key", "")
            if (key.isEmpty()) return "修复后 JSON 里没有 key，无法定位要替换的源"
            var replaced = false
            for (i in 0 until sites.length()) {
                val obj = sites.optJSONObject(i) ?: continue
                if (obj.optString("key", "") == key) {
                    if (!originalJson.isNullOrBlank()) {
                        val snapshot = try {
                            JSONObject(originalJson)
                        } catch (ignored: Throwable) {
                            null
                        }
                        if (snapshot != null && !jsonDeepEquals(obj, snapshot)) {
                            return "本地配置已被外部改过（该源内容与修源开始时不一致），未写回：请重新打开源列表再修"
                        }
                    }
                    sites.put(i, repaired)
                    replaced = true
                    break
                }
            }
            if (!replaced) return "本地配置里找不到 key=$key 的源，未写回"
            val backup = backupOf(configPath)
            file.copyTo(backup, overwrite = false)
            if (!writeAtomic(configPath, root.toString(2))) return "写回失败（备份在 ${backup.absolutePath}）"
            "已写回本地配置，备份在 ${backup.absolutePath}"
        } catch (e: Throwable) {
            LOG.e("AiRepair", e)
            "写回异常：" + (e.message ?: e.javaClass.simpleName)
        }
    }
}
