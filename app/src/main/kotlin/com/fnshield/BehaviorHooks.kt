package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.util.concurrent.ConcurrentHashMap

/**
 * 行为上报层（V1 交叉验证后新增）
 *
 * 证伪出来的真实链路（字节码证据见 _work/reports/v2/V1_report.md）：
 *   超速/分心：SpeedDetector.g -> detector.a.a -> xf0.a.d/e -> com.tmall.android.dai.DAI.runCompute("jarvis_255006"/"jarvis_260005")
 *              —— 由阿里 DAI SDK 在 dex 外自己发包，不走 okhttp，不看 PIZZA host。
 *   逆行：     RetrogradeManager.k/q -> hbbehavior.network.a.b/c -> network.b.k0() 入队真发（URL key = PIZZA，eventCode=risk_detect_knight_retrograde）。
 *              另有 retrograde.a.h(Map,Map) 走 network.a.d。
 *
 * 所以只挂 okhttp / 只挂 RiderSafeApi 一定会漏。这里做两件事：
 *   1) 观察所有 DAI.runCompute 的 task 名（明天跑单后日志能直接看出违规走哪个 task）
 *   2) 吞掉已知的违规 task 与逆行三分支
 */
object BehaviorHooks {

    private const val BLOCK_DAI = true
    private const val BLOCK_RETRO = true

    // 已知的违规 task（V1 报告：SpeedDetector 走 255006，分心走 260005；其余先观察不拦）
    private val DAI_BLOCK = setOf("jarvis_255006", "jarvis_260005")

    private val cnt = ConcurrentHashMap<String, Int>()

    fun install() {
        hookDai()
        if (BLOCK_RETRO) hookRetro()
        hookDistract()
        hookOverSpeedV2()
    }

    /**
     * 超速第二条上行线（verify-b V4_recheck.md 【1-修正】）：
     *   cx0.a.f() @1824732 把 dx0.f.o()/dx0.h.t()/dx0.c.z() 加进 detector 并 start
     *   → dx0.a.i @1910152 @003d 虚派发 → dx0.f.a(PointModel) @1915376
     *   → dx0.e.run @1914968 → dx0.f.n @1915328 → lambda$doDetect$0 @1915612
     *   → new dx0.g(List) → dx0.g.f()V @1917704
     *   → @003b d(List)D 算均速 → @004e getLimitSpeed() → @0060 fx0.a.e(String,D,I,D,List,List)
     *   → k0(...) → @POST /xtop/xtop.aiot.lab.beacon.iOverSpeed.uploadOverSpeedInfo/1.0
     * dx0.g.f()V 无参 void acc=0x0002，吞掉即断整条第二条线。
     */
    private fun hookOverSpeedV2() {
        try {
            val c = PrefsHolder.classLoader.loadClass("dx0.g")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "f") continue
                if (m.parameterTypes.isNotEmpty()) continue
                if (m.returnType != Void.TYPE) continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        param.result = null
                        HitLog.hit("超速上传-中断")
                        val i = (cnt["osv2"] ?: 0) + 1
                        cnt["osv2"] = i
                        if (i <= 3 || i % 10 == 0) FnLogger.line("[阻断] 超速上传 dx0.g.f 第" + i + "次")
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "超速上传阻断 dx0.g.f ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ 超速上传阻断: " + t.message) }
    }

    /**
     * 分心/玩手机：dx0.h$b.run()V @1918424 → @003c fx0.a.f → @008d invoke-interface fx0.b.d(JSONObject)
     * fx0.a.f @2045636 请求体字段已实测：pointSource / knightId / pageName / utEvents / speedPoints，
     * 整体包进 "request" 键，实体是 UsePhoneRecordModel。
     * 这是 v20 完全没碰到的活线（red-c 证据：fx0.a 五个方法全返回 network.b，被 isPrimitive 判断跳过）
     * run()V 全 dex 只有一处实现，直接吞掉最省。
     */
    private fun hookDistract() {
        try {
            val c = PrefsHolder.classLoader.loadClass("dx0.h\u0024b")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "run") continue
                if (m.parameterTypes.isNotEmpty()) continue
                if (m.returnType != Void.TYPE) continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        param.result = null
                        HitLog.hit("分心上传-中断")
                        val i = (cnt["distract"] ?: 0) + 1
                        cnt["distract"] = i
                        if (i <= 3 || i % 10 == 0) FnLogger.line("[阻断] 分心上传 dx0.h\u0024b.run 第" + i + "次")
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "分心上传阻断 dx0.h\u0024b.run ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ 分心上传: " + t.message) }
    }

    private fun hookDai() {
        try {
            val cl = PrefsHolder.classLoader
            val dai = cl.loadClass("com.tmall.android.dai.DAI")
            var n = 0
            for (m in dai.declaredMethods) {
                if (m.name != "runCompute") continue
                val pts = m.parameterTypes
                if (pts.size < 3) continue
                if (pts[0] != String::class.java) continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        val task = param.args[0] as? String ?: ""
                        val map = param.args[1] as? Map<*, *>
                        val k = "dai#" + task
                        val i = (cnt[k] ?: 0) + 1
                        cnt[k] = i
                        if (i <= 3 || i % 20 == 0) {
                            FnLogger.line("[取证] DAI.runCompute task=" + task + " keys=" + (map?.size ?: -1) + " 第" + i + "次")
                        }
                        HitLog.hit("DAI计算")
                        if (BLOCK_DAI && DAI_BLOCK.contains(task)) {
                            param.result = null
                            HitLog.hit("阻断-DAI违规")
                            FnLogger.line("[阻断] DAI.runCompute task=" + task + " keys=" + (map?.size ?: -1))
                        }
                    }
                })) n++
            }
            FnLogger.line("✔ DAI.runCompute 监听 " + n + " 个重载 [取证+阻断]" + if (BLOCK_DAI) " 黑名单=" + DAI_BLOCK else " 只观察")
        } catch (t: Throwable) { FnLogger.line("✘ DAI.runCompute: " + t.message) }
    }

    /** 逆行：RetrogradeManager.k/q 与 retrograde.a.h 在源头吞掉（void，安全） */
    private fun hookRetro() {
        val cl = PrefsHolder.classLoader
        for (pair in listOf(
            Triple("me.ele.hb.ai.hbbehavior.retrograde.RetrogradeManager", "k", "逆行-检测k"),
            Triple("me.ele.hb.ai.hbbehavior.retrograde.RetrogradeManager", "q", "逆行-检测q"),
            Triple("me.ele.hb.ai.hbbehavior.retrograde.a", "h", "逆行-上报h")
        )) {
            try {
                val c = cl.loadClass(pair.first)
                var n = 0
                for (m in c.declaredMethods) {
                    if (m.name != pair.second) continue
                    if (m.returnType != Void.TYPE) continue
                    if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam?) {
                            if (param == null) return
                            HitLog.hit(pair.third)
                            param.result = null
                        }
                    })) n++
                }
                FnLogger.line((if (n > 0) "✔ " else "✘ ") + "逆行阻断 " + pair.first + "." + pair.second + " ×" + n)
            } catch (t: Throwable) { FnLogger.line("✘ 逆行 " + pair.first + "." + pair.second + ": " + t.message) }
        }
        // 原这里有一段"只数不挂"的空循环（终审 J 的 F-1：n++ 却不挂钩，日志看着像挂了），已删。
        // 逆行出口的真实拦截在上面的 pair 列表里（RetrogradeManager.k/q + retrograde.a.h，全部 void 直接吞）。
    }
}
