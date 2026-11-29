package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 取证层（Evidence）
 * 目的：把“违规到底从哪条上行通道出的手机”用日志钉死，而不是靠猜。
 *
 * 观察（不改结果）：Normandy 四条 WebServer 上行、打卡轨迹 service 实现层、hbbehavior 行为上报。
 * 底线：违规可以清零，但不能让跑单流程（到店/送达拍照、打卡上传）卡死 —— 相机抓拍链一律不动。
 * 阻断（默认开）：up_raw 原始传感器+GPS、backFlow 场景采样、driftdata 融合定位采样 —— 三条都是安全大脑判超速/闯红灯/分心的原料。
 *   返回 Z 的 uploadSensorData 一律回 true（假装成功），避免调用方当失败无限重试把队列撑爆。
 * 不阻断：打卡轨迹 traceBatch*（到店/打卡靠它）、异常单上传 uploadShippingOrders。
 */
object EvidenceHooks {

    // 阻断开关（明天真机跑单前按需调整）
    private const val BLOCK_SENSOR_UPLOAD = true    // uploadSensorData -> /sys/normandy/.../up_raw/v2
    private const val BLOCK_SAMPLING_SCENE = true   // uploadSamplingSceneData -> /lab.aiot_gateway/sys/data/backFlow
    private const val BLOCK_SAMPLING_LOC = true     // uploadSamplingLocationData -> driftdata.upload（融合定位采样）

    private val cnt = ConcurrentHashMap<String, Int>()

    fun install() {
        val cl = PrefsHolder.classLoader

        // ---------- 1) Normandy 采样上行 ----------
        obs(cl, "me.ele.normandie.sampling.api.WebServer",
            { it == "uploadSensorData" || it == "uploadSamplingLocationData" || it == "uploadSamplingSceneData" || it == "uploadShippingOrders" },
            "采样上行")
        if (BLOCK_SENSOR_UPLOAD) dropBoolean(cl, "me.ele.normandie.sampling.api.WebServer", "uploadSensorData", "阻断-原始传感器上行")
        if (BLOCK_SAMPLING_SCENE) dropVoid(cl, "me.ele.normandie.sampling.api.WebServer", "uploadSamplingSceneData", "阻断-场景采样")
        if (BLOCK_SAMPLING_LOC) dropVoid(cl, "me.ele.normandie.sampling.api.WebServer", "uploadSamplingLocationData", "阻断-定位采样")

        // ---------- 2) 打卡轨迹（只看不拦） ----------
        // PunchApi 是 Retrofit 接口（8 方法 acc=0x0401 code=0），动态代理没有方法体可挂 —— 终审 H-1。
        // 改挂真实调用方：service/impl 下的实现类（TraceServiceImpl#getObservable @5025340 等）。
        obs(cl, "me.ele.punchingservice.service.impl.TraceServiceImpl", { it.contains("bservable") }, "打卡轨迹")
        obs(cl, "me.ele.punchingservice.service.impl.TraceServiceImplV4", { it.contains("bservable") }, "打卡轨迹v4")
        obs(cl, "me.ele.punchingservice.service.impl.DeviceServiceImpl", { it == "device" }, "打卡设备")
        obs(cl, "me.ele.punchingservice.service.impl.LoginServiceImpl", { it == "login" }, "打卡登录")

        // ---------- 3) 行为上报（PIZZA） ----------
        obs(cl, "me.ele.hb.ai.hbbehavior.network.a", { it == "b" || it == "c" || it == "d" }, "行为上报")

        // ---------- 4) 语音/安全侧 rpc 包装 ----------
        // network.a / network.b 都是 Retrofit 接口（acc=0x0401 code=0），实现由动态代理生成、dex 里没有类可挂，
        // 终审 H-2 判这两行是 0 挂载死钩，已删。真实发包点是 OverSpeedManager.v/w（void，SafetyHooks 已直接吞），
        // 上层 RiderSafeApi.d / PizzaApi.c 也已被空流接管，实际覆盖面不变。

        FnLogger.line("取证层已挂载：sensor阻断=" + BLOCK_SENSOR_UPLOAD + " scene阻断=" + BLOCK_SAMPLING_SCENE + " loc阻断=" + BLOCK_SAMPLING_LOC)
    }

    private fun obs(cl: ClassLoader, cls: String, pred: (String) -> Boolean, tag: String) {
        try {
            val c = cl.loadClass(cls)
            var n = 0
            for (m in c.declaredMethods) {
                if (!pred(m.name)) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        val k = tag + "#" + m.name
                        val i = (cnt[k] ?: 0) + 1
                        cnt[k] = i
                        if (i <= 3 || i % 20 == 0) {
                            FnLogger.line("[取证] " + tag + " " + m.name + "(" + sig(m) + ") 参数=" + args(param) + " 第" + i + "次")
                        }
                        HitLog.hit(tag)
                    }
                })) n++
            }
            FnLogger.line("✔ 取证 " + cls + " 挂载成功 " + n + " 方法 [" + tag + "]")
        } catch (t: Throwable) { FnLogger.line("✘ 取证 " + cls + ": " + t.message) }
    }

    /** 布尔返回：假装上传成功（服务端认为收到，实际没发） */
    private fun dropBoolean(cl: ClassLoader, cls: String, name: String, tag: String) {
        try {
            val c = cl.loadClass(cls)
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != name) continue
                if (m.returnType != java.lang.Boolean.TYPE) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        FnLogger.line("[阻断] " + tag + " " + m.name + "(" + sig(m) + ") 参数=" + args(param))
                        HitLog.hit(tag)
                        param.result = true
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "阻断 " + cls + "." + name + " 挂载成功 ×" + n + " [" + tag + "]")
        } catch (t: Throwable) { FnLogger.line("✘ 阻断 " + cls + "." + name + ": " + t.message) }
    }

    /** void 返回：直接吞掉 */
    private fun dropVoid(cl: ClassLoader, cls: String, name: String, tag: String) {
        try {
            val c = cl.loadClass(cls)
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != name) continue
                if (m.returnType != Void.TYPE) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        FnLogger.line("[阻断] " + tag + " " + m.name + "(" + sig(m) + ") 参数=" + args(param))
                        HitLog.hit(tag)
                        param.result = null
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "阻断 " + cls + "." + name + " 挂载成功 ×" + n + " [" + tag + "]")
        } catch (t: Throwable) { FnLogger.line("✘ 阻断 " + cls + "." + name + ": " + t.message) }
    }

    private fun sig(m: Method): String = m.parameterTypes.joinToString(",") { it.simpleName }

    private fun sz(v: Any?): Int = try {
        (v!!.javaClass.getMethod("size").invoke(v) as? Int) ?: -1
    } catch (t: Throwable) { -1 }

    private fun args(param: XC_MethodHook.MethodHookParam): String {
        val a = param.args ?: return "-"
        val sb = StringBuilder()
        for (i in a.indices) {
            if (i > 0) sb.append('|')
            val v = a[i]
            when (v) {
                null -> sb.append("null")
                is ByteArray -> sb.append("bytes=").append(v.size)
                is String -> sb.append("str=").append(v.length)
                is java.util.Collection<*> -> sb.append("list=").append(sz(v))
                is java.util.Map<*, *> -> sb.append("map=").append(sz(v))
                else -> sb.append(v.javaClass.simpleName)
            }
        }
        return sb.toString()
    }
}
