package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * ACCS 数据嗅探 + 上行指纹
 * 能力：
 *   1) 打 Message.data / build() 报文的 tag/serviceId/长度/明文预览
 *   2) 自动 gunzip，再扫「lat/lng/speed/trafficLight/violation」等关键字
 *   3) 命中就整段落日志（截 400 字），用于明天跑单时直接指认“哪条报文带违规证据”
 */
object AccsSniffer {

    private val seen = ConcurrentHashMap<String, Int>()
    private val fpSeen = ConcurrentHashMap<String, Boolean>()

    private val Q = "\u0022"

    private val KEYS = listOf(
        "latitude", "longitude", Q + "lat" + Q, Q + "lng" + Q, "lat=", "lng=",
        "speed", "gpsSpeed", "trafficLight", "redLight", "violation", "overspeed",
        "traffic_safety", "trafficsafety", "regulation", "hbnavi"
    )

    fun install(cl: ClassLoader) {
        try {
            val msgCls = cl.loadClass("com.taobao.accs.data.Message")
            var n = 0
            for (mn in listOf("buildData", "compressData")) {
                try {
                    XposedBridge.hookAllMethods(msgCls, mn, object : XC_MethodHook() {
                        override fun afterHookedMethod(p: MethodHookParam?) {
                            val msg = p?.thisObject ?: return
                            dumpMessage(msg)
                        }
                    })
                    n++
                } catch (_: Throwable) {}
            }
            FnLogger.line("✔ ACCS buildData/compressData(" + n + ")")

            try {
                XposedBridge.hookAllMethods(msgCls, "build", object : XC_MethodHook() {
                    override fun afterHookedMethod(p: MethodHookParam?) {
                        val r = p?.result as? ByteArray ?: return
                        if (r.size == 0 || r.size > 60000) return
                        val msg = p?.thisObject
                        val tag = msg?.let { safeField(it, "tag") } ?: ""
                        val sid = msg?.let { safeField(it, "serviceId") } ?: ""
                        val key = "BUILD:" + tag + ":" + sid + ":" + r.size
                        val c = seen.merge(key, 1) { x, _ -> x + 1 } ?: 1
                        if (c == 1) {
                            val preview = ascii(r).take(200)
                            FnLogger.line("[ACCS] build tag=" + tag + " sid=" + sid + " len=" + r.size + " data=" + preview)
                        }
                        fingerprint(tag, sid, r, "build")
                    }
                })
                FnLogger.line("✔ ACCS Message.build()")
            } catch (t: Throwable) { FnLogger.line("✘ build: " + t.message) }

        } catch (t: Throwable) { FnLogger.line("✘ ACCS: " + t.message) }

        FnLogger.line("AccsSniffer(指纹版) 安装完成")
    }

    private fun safeField(obj: Any, name: String): String {
        return try { (XposedHelpers.getObjectField(obj, name) as? String) ?: "" } catch (t: Throwable) { "" }
    }

    private fun dumpMessage(msg: Any) {
        try {
            val data = XposedHelpers.getObjectField(msg, "data") as? ByteArray ?: return
            if (data.isEmpty()) return
            val tag = safeField(msg, "tag")
            val sid = safeField(msg, "serviceId")
            val type = try { XposedHelpers.getIntField(msg, "type") } catch (t: Throwable) { -1 }
            val key = "DATA:" + tag + ":" + sid + ":" + data.size
            val c = seen.merge(key, 1) { x, _ -> x + 1 } ?: 1
            if (c == 1) {
                FnLogger.line("[ACCS] data tag=" + tag + " sid=" + sid + " type=" + type + " len=" + data.size + " => " + ascii(data).take(240))
            }
            fingerprint(tag, sid, data, "data")
        } catch (t: Throwable) {}
    }

    private fun ascii(b: ByteArray): String =
        String(b, Charsets.UTF_8).replace(Regex("[^\\x20-\\x7e\\u4e00-\\u9fa5]"), ".")

    /** 解 gzip + 关键字指纹，命中一次落一条 */
    private fun fingerprint(tag: String, sid: String, raw: ByteArray, from: String) {
        try {
            var body = raw
            if (raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
                body = try {
                    GZIPInputStream(ByteArrayInputStream(raw)).use { it.readBytes() }
                } catch (t: Throwable) { raw }
            }
            val s = String(body, Charsets.UTF_8)
            val hits = StringBuilder()
            for (k in KEYS) {
                if (s.contains(k, ignoreCase = true)) {
                    if (hits.isNotEmpty()) hits.append(',')
                    hits.append(k)
                }
            }
            if (hits.isEmpty()) return
            val key = sid + "|" + hits
            if (fpSeen.putIfAbsent(key, true) != null) return
            FnLogger.line("[上行指纹] from=" + from + " sid=" + sid + " tag=" + tag + " 命中=" + hits + " len=" + body.size + " body=" + s.take(400))
        } catch (t: Throwable) {}
    }
}
