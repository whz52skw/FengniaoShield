package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.util.concurrent.ConcurrentHashMap

/**
 * 打卡扩展包（PunchExtra）证据剥离层
 *
 * 依据 sink-b 的 V2_sinks.md（每条都有 code_off）：
 *   闯红灯：native setRunRedLight(ZDID)V 判定 → HBNaviManager$e.run @3478200 insn@192
 *           → PunchExtraDataManager.addWaitForGreenLight @4978692 → 随打卡包 traceBatchV4 上行，服务端判闯红灯。
 *   玩手机：Ldx0/h;->y()V @1920924 @0087 const-string "upr" → PunchingService.putExtraGeneralData @4922156。
 *   HAR/分心：Ln60/d$a;->onSuccess([Ljava/lang/Object;)V @5672804 @00bc const-string "har"，同一入口。
 *   门禁：isStarted() 判定在上游 putExtraGeneralData @0022（[106e a048 0000] invoke-virtual PunchManager->isStarted()Z，
 *         @0026 if-eqz :0031，@0031 return v3；v3 由 @0008 const/4 置 0），所以非打卡态根本不写，
 *         这也是此前测试全绿、一跑单就冒违规的原因。
 *   等灯块：CustomLocationListener.generateExtra @4775020
 *         @010a getWaitForGreenLightList → @010e isEmpty → @0111 move-result
 *         → @0112 if-nez v11, +0x78 → @018a return-object（正常出口）
 *         空表 = 整块 @0114..@0187 跳过；非空表才 setLig_s(@0121) + APFAnswers.p(@0163) + clearWaitForGreenLight(@0187)。
 *
 * 这里只剥“违规证据”这几个 key，打卡/到店/里程主链一行不动 —— 因为整包掐掉会连到达/送达/抢单一起废。
 */
object PunchHooks {

    private const val STRIP = true

    /**
     * 精确匹配的真实 key（red-d V5_red23.md 逐条带 code_off）：
     *   "upr"    @1920924 dx0.h.y() 写 UsePhoneRecordModel（骑行玩手机证据）
     *   "har"    @5672804 n60.d$a.onSuccess 写 HarResultModel（行为识别证据）
     *   "green" / "waitforgreen" 语义 key，等灯证据走 addWaitForGreenLight，双保险
     * 不碰 fuseloc / mppdr / mscl：这三条与到店判定、融合定位相关，剥掉会连主链一起伤。
     */
    private val KEYS_EXACT = listOf("upr", "har")

    private val seen = ConcurrentHashMap<String, Int>()

    fun install() {
        val cl = PrefsHolder.classLoader
        val cn = "me.ele.punchingservice.extra.PunchExtraDataManager"
        try {
            val c = cl.loadClass(cn)
            // 1) 等灯证据入口：直接吞
            hookVoid(c, "addWaitForGreenLight", "等灯-闯红灯证据")
            // 2) 读取处返回空表，双保险
            run {
                var n = 0
                for (m in c.declaredMethods) {
                    if (m.name != "getWaitForGreenLightList") continue
                    if (m.returnType != java.util.List::class.java) continue
                    if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam?) {
                            if (param == null) return
                            if (!STRIP) return
                            param.result = java.util.ArrayList<Any>()
                            HitLog.hit("等灯-空表")
                        }
                    })) n++
                }
                FnLogger.line((if (n > 0) "✔ " else "✘ ") + "等灯证据 空表 ×" + n)
            }
            // 3) 通用 put：打 key、按黑名单剥
            run {
                var n = 0
                for (m in c.declaredMethods) {
                    if (m.name != "putExtraData") continue
                    val pts = m.parameterTypes
                    if (pts.size != 2 || pts[0] != String::class.java) continue
                    if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam?) {
                            if (param == null) return
                            val k = param.args[0] as? String ?: return
                            val lk = k.lowercase()
                            val i = (seen[lk] ?: 0) + 1
                            seen[lk] = i
                            if (i <= 2 || i % 100 == 0) {
                                FnLogger.line("[取证] PunchExtra.put key=" + k + " val=" + (param.args[1]?.javaClass?.simpleName ?: "null") + " 第" + i + "次")
                            }
                            if (!STRIP) return
                            if (KEYS_EXACT.contains(lk)) {
                                param.result = java.lang.Boolean.TRUE
                                HitLog.hit("打卡证据剥离")
                                FnLogger.line("[阻断] PunchExtra.put key=" + k + " 已剥")
                                return
                            }
                        }
                    })) n++
                }
                FnLogger.line((if (n > 0) "✔ " else "✘ ") + "PunchExtra.put 剥离 ×" + n + " 精确=" + KEYS_EXACT)
            }
        } catch (t: Throwable) { FnLogger.line("✘ PunchExtra: " + t.message) }

        // 4) 第二层：容器本体。putExtraData @002b 最终落到 PunchExtraGeneralData.put(String,Object)Z @4980184，
        //    这里再拦一次，防止别的调用方绕过 PunchExtraDataManager 直接写容器。
        try {
            val c = PrefsHolder.classLoader.loadClass("me.ele.punchingservice.extra.PunchExtraGeneralData")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "put") continue
                val pts = m.parameterTypes
                if (pts.size != 2 || pts[0] != String::class.java) continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        if (!STRIP) return
                        val k = param.args[0] as? String ?: return
                        if (KEYS_EXACT.contains(k.lowercase())) {
                            param.result = java.lang.Boolean.TRUE
                            HitLog.hit("打卡证据剥离-容器")
                            FnLogger.line("[阻断] GeneralData.put key=" + k + " 已剥")
                        }
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "GeneralData.put 剥离 ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ GeneralData.put: " + t.message) }

        // 5) 第三层：序列化出口。toJson()Lcom/alibaba/fastjson/JSONObject; 出包前把违规 key 摘掉。
        try {
            val c = PrefsHolder.classLoader.loadClass("me.ele.punchingservice.extra.PunchExtraGeneralData")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "toJson") continue
                if (m.parameterTypes.isNotEmpty()) continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        if (!STRIP) return
                        @Suppress("UNCHECKED_CAST")
                        val map = param.result as? MutableMap<Any?, Any?> ?: return
                        var removed = 0
                        for (k in KEYS_EXACT) {
                            if (map.remove(k) != null) removed++
                        }
                        if (removed > 0) {
                            HitLog.hit("打卡证据剥离-toJson")
                            FnLogger.line("[阻断] GeneralData.toJson 摘除 " + removed + " 个违规 key")
                        }
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "GeneralData.toJson 摘除 ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ GeneralData.toJson: " + t.message) }
    }

    private fun hookVoid(c: Class<*>, name: String, tag: String) {
        var n = 0
        for (m in c.declaredMethods) {
            if (m.name != name) continue
            if (m.returnType != Void.TYPE) continue
            if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam?) {
                    if (param == null) return
                    if (!STRIP) return
                    param.result = null
                    HitLog.hit(tag)
                }
            })) n++
        }
        FnLogger.line((if (n > 0) "✔ " else "✘ ") + tag + " " + name + " ×" + n)
    }
}
