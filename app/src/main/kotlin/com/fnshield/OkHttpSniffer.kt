package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.util.concurrent.ConcurrentHashMap

/**
 * OkHttp 嗅探（取证版）
 *   1) 所有请求 URL + 调用方类#方法（定位“谁在发”）
 *   2) POST/JSON body 指纹（lat/lng/speed/trafficLight/violation…）
 *   3) 表单参数 key=value（命中关键字才落）
 * 只读，不改任何返回值 —— 取证阶段零风险。
 */
object OkHttpSniffer {

    private val seen = ConcurrentHashMap<String, Int>()
    private val fpSeen = ConcurrentHashMap<String, Boolean>()

    private val Q = "\u0022"
    private val KEYS = listOf(
        "latitude", "longitude", Q + "lat" + Q, Q + "lng" + Q,
        "speed", "gpsSpeed", "trafficLight", "redLight", "violation", "overspeed",
        "trafficsafety", "traffic_safety", "regulation"
    )

    fun install(cl: ClassLoader) {
        // 1) Request.url()
        try {
            val c = cl.loadClass("okhttp3.Request")
            XposedBridge.hookAllMethods(c, "url", object : XC_MethodHook() {
                override fun afterHookedMethod(p: MethodHookParam?) {
                    val u = p?.result?.toString() ?: return
                    if (u.length < 10 || u.length > 400) return
                    once("URL", u.substringBefore("?"))
                }
            })
            FnLogger.line("✔ OkHttp Request.url()")
        } catch (t: Throwable) { FnLogger.line("✘ OkHttp.url: " + t.message) }

        // 2) RealCall.execute/enqueue → URL + 调用方
        try {
            val c = cl.loadClass("okhttp3.RealCall")
            for (mn in listOf("execute", "enqueue")) {
                try {
                    XposedBridge.hookAllMethods(c, mn, object : XC_MethodHook() {
                        override fun beforeHookedMethod(p: MethodHookParam?) {
                            val req = p?.args?.getOrNull(0) ?: return
                            val url = try {
                                req.javaClass.getMethod("url").invoke(req)?.toString() ?: ""
                            } catch (e: Throwable) { "" }
                            if (url.isEmpty()) return
                            val caller = Thread.currentThread().stackTrace
                                .firstOrNull { it.className.startsWith("me.ele") || it.className.startsWith("g70") || it.className.startsWith("g60") }
                                ?.let { it.className + "#" + it.methodName }
                            once("CALL:" + mn, url.substringBefore("?") + " \u2190 " + (caller ?: "?"))
                        }
                    })
                } catch (_: Throwable) {}
            }
            FnLogger.line("✔ OkHttp RealCall execute/enqueue")
        } catch (t: Throwable) { FnLogger.line("✘ RealCall: " + t.message) }

        // 3) JSON body：RequestBody.create(MediaType, String)
        try {
            val c = cl.loadClass("okhttp3.RequestBody")
            XposedBridge.hookAllMethods(c, "create", object : XC_MethodHook() {
                override fun afterHookedMethod(p: MethodHookParam?) {
                    val args = p?.args ?: return
                    if (args.size < 2) return
                    val s = args[1] as? String ?: return
                    if (s.length < 20 || s.length > 200000) return
                    val hits = fp(s) ?: return
                    once("JSON:" + hits, hits + " | " + s.take(500))
                }
            })
            FnLogger.line("✔ OkHttp RequestBody.create(MediaType,String)")
        } catch (t: Throwable) { FnLogger.line("✘ RequestBody.create: " + t.message) }

        // 4) 表单：FormBody$Builder.add
        try {
            val c = cl.loadClass("okhttp3.FormBody\u0024Builder")
            XposedBridge.hookAllMethods(c, "add", object : XC_MethodHook() {
                override fun beforeHookedMethod(p: MethodHookParam?) {
                    val a = p?.args ?: return
                    if (a.size < 2) return
                    val k = a[0] as? String ?: return
                    val v = a[1]?.toString() ?: return
                    if (v.length > 300) return
                    if (!k.contains("loc", true) && !k.contains("lat", true) && !k.contains("lng", true)
                        && !k.contains("speed", true) && !k.contains("safe", true) && !k.contains("track", true)) return
                    once("FORM:" + k, k + "=" + v.take(200))
                }
            })
            FnLogger.line("✔ OkHttp FormBody.add")
        } catch (t: Throwable) { FnLogger.line("✘ FormBody.add: " + t.message) }

        FnLogger.line("OkHttpSniffer(取证版) 安装完成")
    }

    private fun fp(s: String): String? {
        val sb = StringBuilder()
        for (k in KEYS) {
            if (s.contains(k, ignoreCase = true)) {
                if (sb.isNotEmpty()) sb.append(',')
                sb.append(k)
            }
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    private fun once(kind: String, value: String) {
        val k = kind + "|" + value
        val n = seen.merge(k, 1) { a, _ -> a + 1 } ?: 1
        if (n == 1) FnLogger.line("[" + kind + "] " + value.take(400))
    }
}
