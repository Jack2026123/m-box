package com.github.tvbox.osc.server

import android.text.TextUtils
import com.github.catvod.net.OkHttp
import com.github.catvod.utils.Json
import fi.iki.elonen.NanoHTTPD
import okhttp3.Request

/**
 * 1.37 WebHome 移植（B 只搬核心）：fm 桥接的本地 HTTP 路由。
 * - /webResource?url=...&headers=... ：跨域资源代理（模板页里的图片/字幕等跨域资源走本地中转，绕过 WebView 跨域限制）。
 *   与鱼壳 Server 的 /webResource 同名同参（HomeWebBridge.resourceUrl 生成）。
 * - /media：播放状态轮询桩（B 砍了 player.control 和常驻播放服务，固定返回未播放，避免模板轮询 404）。
 */
class WebHomeResourceProcess : RequestProcess {

    override fun isRequest(session: NanoHTTPD.IHTTPSession, fileName: String?): Boolean {
        return fileName != null && (fileName.startsWith("/webResource") || fileName == "/media")
    }

    override fun doResponse(
        session: NanoHTTPD.IHTTPSession,
        fileName: String?,
        params: MutableMap<String, String>?,
        files: MutableMap<String, String>?,
    ): NanoHTTPD.Response {
        val params2 = params ?: session.parms
        if (fileName == "/media") {
            val res = NanoHTTPD.newFixedLengthResponse(
                NanoHTTPD.Response.Status.OK, "application/json",
                "{\"playing\":false,\"position\":0,\"duration\":0}",
            )
            res.addHeader("Access-Control-Allow-Origin", "*")
            return res
        }
        val url = params2["url"]
        if (TextUtils.isEmpty(url)) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST, NanoHTTPD.MIME_PLAINTEXT, "url is required")
        }
        return try {
            val builder = Request.Builder().url(url!!)
            val headersJson = params2["headers"]
            if (!TextUtils.isEmpty(headersJson)) {
                // 1.37：Json.toMap 要的是 JsonElement，不是 String；先用 Gson 解析，解析失败当无 headers。
                val headers = try {
                    Json.toMap(com.google.gson.JsonParser.parseString(headersJson))
                } catch (e: Throwable) {
                    null
                }
                if (headers != null) {
                    for ((k, v) in headers) {
                        if (!TextUtils.isEmpty(k) && v != null) builder.header(k, v)
                    }
                }
            }
            // 1.37：AVBox 的 OkHttp.client() 已带 OkDns（DoH 竞速）、代理选择器/认证器与 trust-all SSL；
            // 原鱼壳的 OkHttp.selector()/authenticator() 在 AVBox 侧不存在，复用 client() 再改跟随跳转即可。
            val client = OkHttp.client().newBuilder()
                .followRedirects(true).followSslRedirects(true)
                .build()
            val response = client.newCall(builder.build()).execute()
            val body = response.body
            val contentType = response.header("Content-Type") ?: "application/octet-stream"
            val res = if (body != null && body.contentLength() >= 0) {
                NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.lookup(response.code), contentType, body.byteStream(), body.contentLength())
            } else {
                NanoHTTPD.newChunkedResponse(NanoHTTPD.Response.Status.lookup(response.code), contentType, body?.byteStream())
            }
            res.addHeader("Access-Control-Allow-Origin", "*")
            res
        } catch (e: Throwable) {
            NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR, NanoHTTPD.MIME_PLAINTEXT, "webResource fetch failed: " + e.message)
        }
    }
}
