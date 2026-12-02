package com.github.catvod.net

import com.github.tvbox.osc.util.RegexUtils

import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

import okhttp3.Dns

class OkDns : Dns {

    private val hosts = ConcurrentHashMap<String, String>()

    // 1.34：DoH 多 IP 竞速（MarcoMovie）—— 同一域名解析出多个 IP 时，并发探测取最快者。
    // 每域名缓存 60 秒排序结果，避免每次请求都探测；探测失败/超时则退回原始顺序。
    private val raceCache = ConcurrentHashMap<String, RaceEntry>()
    private data class RaceEntry(val ordered: List<InetAddress>, val at: Long)
    private val raceExecutor = java.util.concurrent.Executors.newCachedThreadPool()

    private fun race(ips: List<InetAddress>, hostname: String): List<InetAddress> {
        if (ips.size <= 1) return ips
        val now = System.currentTimeMillis()
        raceCache[hostname]?.let { if (now - it.at < 60_000) return it.ordered }
        val results = java.util.concurrent.ConcurrentHashMap<InetAddress, Long>()
        val latch = java.util.concurrent.CountDownLatch(ips.size)
        for (ip in ips) {
            raceExecutor.execute {
                val t0 = System.nanoTime()
                try {
                    java.net.Socket().use { s ->
                        s.connect(java.net.InetSocketAddress(ip, 443), 300)
                        results[ip] = System.nanoTime() - t0
                    }
                } catch (e: Exception) {
                    try {
                        java.net.Socket().use { s ->
                            s.connect(java.net.InetSocketAddress(ip, 80), 300)
                            results[ip] = System.nanoTime() - t0
                        }
                    } catch (ignored: Exception) {
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        try {
            latch.await(350, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (ignored: InterruptedException) {
        }
        val ordered = if (results.isEmpty()) ips
        else ips.sortedBy { results[it] ?: Long.MAX_VALUE }
        raceCache[hostname] = RaceEntry(ordered, now)
        return ordered
    }

    fun addAll(hosts: List<String>?) {
        if (hosts == null) return
        for (host in hosts) {
            if (host == null) continue
            val splits = RegexUtils.getPattern("=").split(host, 2)
            if (splits.size == 2) this.hosts[splits[0].trim { it <= ' ' }] = splits[1].trim { it <= ' ' }
        }
    }

    fun clear() {
        hosts.clear()
    }

    private fun get(hostname: String): String {
        val target = hosts[hostname]
        if (target != null) return target
        for ((k, v) in hosts) {
            if (hostname.contains(k)) return v
        }
        return hostname
    }

    @Throws(UnknownHostException::class)
    override fun lookup(hostname: String): List<InetAddress> {
        val dns = dnsOverHttpsProvider?.invoke() ?: Dns.SYSTEM
        // 1.34：DoH/系统解析出多 IP 时竞速排序（最快在前），OkHttp 按顺序建连。
        return race(dns.lookup(get(hostname)), hostname)
    }

    companion object {

        @JvmStatic
        @Volatile
        var dnsOverHttpsProvider: (() -> Dns?)? = null
    }
}
