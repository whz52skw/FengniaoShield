package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import java.util.concurrent.ConcurrentHashMap

/**
 * Anet（饿了么自研网络层）路径嗅探
 *
 * 为什么不用 anetwork.channel.Request：它是接口（acc=0x0601），XposedBridge.hookMethod 对抽象方法
 * 直接抛 "Cannot hook abstract methods"，外层 try/catch 把异常吃掉，日志却照样打 ✔ —— 纯空转（终审 J 的 D/F）。
 * 真正的请求对象是具体类 me.ele.android.network.entity.Request（63 方法，getPath/getApi 都是 String 返回、有方法体）。
 *
 * 只嗅探不拦截：违规口径要靠这份路径清单在真机上定位（今天所有违规端点都只有注解字面量，没有 const-string 参照）。
 */
object AnetworkSniffer {

    private val seen = ConcurrentHashMap<String, Int>()
    private const val MAX_UNIQUE = 220

    fun install(cl: ClassLoader) {
        val n = hookPath(cl, "getPath") + hookPath(cl, "getApi")
        FnLogger.line("✔ ANET 路径嗅探 挂载成功 " + n + " 个 [me.ele.android.network.entity.Request]")
    }

    private fun hookPath(cl: ClassLoader, name: String): Int {
        return try {
            val c = cl.loadClass("me.ele.android.network.entity.Request")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != name) continue
                if (m.parameterTypes.isNotEmpty()) continue
                if (SmartHook.hookSafe(m, "ANET-" + name, object : XC_MethodHook() {
                    override fun afterHookedMethod(p: MethodHookParam?) {
                        val u = p?.result as? String ?: return
                        if (u.length < 2 || u.length > 400) return
                        if (seen.size >= MAX_UNIQUE && !seen.containsKey(u)) return
                        val k = seen.merge(u, 1) { a, _ -> a + 1 } ?: 1
                        if (k == 1) FnLogger.line("[ANET] " + u)
                    }
                })) n++
            }
            n
        } catch (t: Throwable) {
            FnLogger.line("✘ ANET " + name + ": " + t.message)
            0
        }
    }
}
