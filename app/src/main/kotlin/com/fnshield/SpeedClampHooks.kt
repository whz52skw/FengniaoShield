package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge

/**
 * 速度钳制层（red-c 红队 V3_red.md 定案）
 *
 * 数据证据（red-d V5_red23.md 复核，单位已证死）：
 *   classes6.dex ProbufUtils.adaptToLocationInfo @5039548 指令原文：
 *     @005a getSpeed()D（op 0x6e）→ @005d move-result-wide（0x0b）→ @005e double-to-int（0x8a，向零截断）
 *     → @005f mul-int/lit8 v1, v1, #10（[01da 0a01]，op 0xda）→ @0061 Builder.setSpeed(I)（0x6e）
 *     同方法 @0068 是 double-to-int（0x8a），bearing 乘 10 在 @0069，两者不同指令。
 *   即打卡轨迹 tag6 存的是 ((int)m/s) * 10，源值单位是米每秒，全链无 ×3.6。
 *
 * 阈值取 3.8 m/s = 13.68 km/h：
 *   - 全国电动自行车限速 25 km/h = 6.94 m/s，城市严管口径 15 km/h = 4.17 m/s，3.8 落在两者下方
 *   - 客户端 Java 侧超速判定（dx0.g 均速、SpeedDetector、ProbufUtils tag6）全部拿不到超速值
 *   - 位置、时间、精度、里程字段一个不动，到达/送达/抢单不受影响
 */
object SpeedClampHooks {

    /** 单位：米每秒。3.8 m/s = 13.68 km/h */
    private const val MAX = 3.8f

    private var hits = 0L

    fun install() {
        try {
            val cl = PrefsHolder.classLoader
            val cls = cl.loadClass("android.location.Location")
            var n = 0
            for (m in cls.declaredMethods) {
                if (m.name != "getSpeed") continue
                if (m.returnType != Float::class.javaPrimitiveType) continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        val v = param.result as? Float ?: return
                        if (v > MAX) {
                            param.result = MAX
                            hits++
                            if (hits <= 5 || hits % 200 == 0L) {
                                FnLogger.line("[钳制] 车速 " + v + " -> " + MAX + " 第" + hits + "次")
                            }
                            HitLog.hit("速度钳制")
                        }
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "速度钳制 Location.getSpeed ×" + n + " 上限=" + MAX + "m/s (=13.68km/h)")
        } catch (t: Throwable) { FnLogger.line("✘ 速度钳制: " + t.message) }

        // mSpeed 字段全 dex 引用 0 处（hook-audit C 报告 5.4 已核），不再做无用反射。
    }
}
