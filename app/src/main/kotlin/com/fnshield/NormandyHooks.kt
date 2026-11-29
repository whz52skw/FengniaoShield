package com.fnshield

import de.robv.android.xposed.XC_MethodHook

/**
 * Normandy 安全采样系统拦截（闯红灯/路口超速/行为违规的数据源）
 * ★修复版：按返回类型智能拦截（防 NPE）
 */
object NormandyHooks {

    fun install(cl: ClassLoader) {
        // 第一层：采集源头
        hookAll(cl, "me.ele.normandie.predict.gather.DataGatheringManager", "采样-启动采集",
            listOf("startAllDataGathering", "startGatheringForIoDetector", "startGatheringForModelPredict"))

        // 第二层：上传出口已统一收到 EvidenceHooks（BLOCK_* 三个常量），这里不再重复挂钩，
        // 否则同一方法会同时被 return false 与 return true 两层 before 钩住，谁生效取决于钩子顺序。

        // 第三层：检测/推理（只拦 void/boolean，对象返回放行）
        hookAll(cl, "me.ele.normandie.predict.iodetector.DetectorManager", "采样-IO检测",
            listOf("startDetector", "initDetector"))
        // 推理结果出口真名是 sendInferResult(IF)V @4201460（void，吞掉即播报/上报不上行）。
        // 原写的 inferenceResult 在 dex 里根本不存在（终审 H-3），已改。
        // startInferece(...)Z @4198908 是启动函数，写 false 会跳过内部初始化，不动。
        hookAll(cl, "me.ele.normandie.predict.inference.InferenceManager", "采样-推理",
            listOf("sendInferResult"))

        // 采样入口（samplingWithSceneId 是 void）
        hookAll(cl, "me.ele.normandie.sampling.NormandyApi", "采样-入口",
            listOf("samplingWithSceneId"))

        hookSmartCollectors(cl)
        FnLogger.line("Normandy 三层拦截(智能类型版) 已安装（挂载数见上行 ✔ 行）")
    }

    private fun applyResult(p: XC_MethodHook.MethodHookParam, rt: Class<*>) {
        when {
            rt == Void.TYPE -> p.result = null
            rt == java.lang.Boolean.TYPE -> p.result = false
            rt == Integer.TYPE -> p.result = 0
            rt == java.lang.Long.TYPE -> p.result = 0L
            rt == java.lang.Float.TYPE -> p.result = 0f
            rt == java.lang.Double.TYPE -> p.result = 0.0
            else -> return
        }
    }

    private fun hookAll(cl: ClassLoader, className: String, tag: String, methods: List<String>) {
        try {
            val c = cl.loadClass(className)
            var n = 0
            for (mn in methods) {
                for (m in c.declaredMethods) {
                    if (m.name != mn) continue
                    val rt = m.returnType
                    if (rt != Void.TYPE && rt.isPrimitive.not()) continue   // 对象返回放行
                    if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                            override fun beforeHookedMethod(p: MethodHookParam?) {
                                if (p == null) return
                                HitLog.hit(tag)
                                applyResult(p, rt)
                            }
                        })) n++
                }
            }
    
        FnLogger.line("✔ " + className + " 挂载成功 " + n + " 方法 [" + tag + "]")
        } catch (t: Throwable) { FnLogger.line("✘ " + className + ": " + t.message) }
    }

    /** 对标 location.patch 的采样全链（10.11.1 真身）。只挂一次，放在 install 里调。 */
    private fun hookSmartCollectors(cl: ClassLoader) {
        SmartHook.hookClass(cl, "me.ele.normandie.sampling.collector.DataCollectorManager", "采样-采集器", { mn ->
            mn.startsWith("start") || mn.startsWith("stop") || mn.startsWith("sampling") ||
            mn.contains("Sampling") || mn.contains("Predict") || mn.contains("Upload") ||
            mn.contains("Gather") || mn.contains("Gnss") || mn.contains("Nmea") ||
            mn == "getGpsLocations" || mn == "getHorizontalBehaviorStateList4OverSpeed" ||
            mn == "getIoDetectorStateList4OverSpeed" || mn == "addBehaviorStateCallback" ||
            mn == "registerNormandieDataCall" || mn == "saveInfoOpr" || mn == "initNormandie" ||
            mn == "updateMetaData" || mn == "sendPredictDataToCallback" ||
            mn == "sendIODetectorResultToCallback" || mn == "addNormandieDataCallback" ||
            mn == "addNormandieIoTDataCallback" || mn == "removeAllNormandieDataCallback"
        })
        SmartHook.hookClass(cl, "me.ele.normandie.sampling.NormandyApi", "采样-API")
        SmartHook.hookClass(cl, "me.ele.normandie.datagathering.sensor.ChangedSensorListener", "采样-传感器")
        // GpsSensorCallback / GnssNemaCallback / SensorChangeCallback 三个都是 interface（acc=0x0401 code=0，
        // 分别只有 onGpsSensorCallbackError+onLocationChange / onNmeaReceived / onSensorDataChange），
        // ART 上挂不上，第五轮 B2 已列为死钩，这里删除。真实回调注册点由 DataCollectorManager（上面那一组）覆盖。
        // PredictedDataListener 摘除（其 onLocationChange 断跑单中心位置链，patch 也不拦此接口）
    }
}