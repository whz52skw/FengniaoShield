package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.util.concurrent.ConcurrentHashMap

/**
 * MTop 网关咽喉：违规类上行请求一律改名丢弃。
 *
 * 为什么是这里（而不是 RiderSafeApi）：
 * 11-28 的 dex 字符串里，违规/超速/分心/头盔的真实上报口是 xTop(MTop) 接口，不是 Retrofit 的 RiderSafeApi：
 *   /xtop/xtop.aiot.lab.beacon.iOverSpeed.uploadOverSpeedInfo/1.0
 *   /xtop/xtop.aiot.lab.beacon.iDistractedDriving.uploadDistractedDrivingInfo/1.0
 *   /xtop/xtop.aiot.lab.beacon.helmet.uploadHelmetDataCollectionV2/1.0
 *   /lpd_cs.delivery/mtee/mteeservice/overspeed/upload
 *   /alsc-lpd-omp-plan-control-prod/mtee/knight/invokeKnightOverSpeedMteeEvent
 *   /xtop/xtop.aiot.lab.beacon.knight.device.report.event/1.0
 * 这些请求最终都会变成 mtopsdk.mtop.domain.MtopRequest.apiName，由 SDK 统一签名发送。
 * 把 apiName 改成不存在的名字，请求还会发出去，但服务端按签名/接口校验直接判非法 —— 违规证据落不了库，
 * 客户端只拿到一个错误回调，也不会像“劫持返回值”那样把业务逻辑卡死。
 *
 * 同时这里是最好的取证点：每个 apiName 第一次出现都落日志，明天跑单就能看到“违规那一刻到底发了哪个接口”。
 */
object MtopChoke {

    /** apiName 命中即丢（全部小写比较）。只打“上传”类，绝不碰 query/getConfig，否则本地阈值没了、语音播报也跟着废 */
    private val BLOCK = listOf(
        "uploadoverspeedinfo",
        "uploaddistracteddrivinginfo",
        "uploadhelmetdatacollection",
        "overspeed/upload",
        "mteeservice/overspeed/upload",
        "invokeknightoverspeedmtee",
        "knight.device.report",
        "driftdata.upload",
        "violation/upload",
        "trafficsafety/upload"
    )

    private const val DROP_NAME = "mtop.fnshield.dropped"

    private val seen = ConcurrentHashMap<String, Int>()
    private val blockCnt = ConcurrentHashMap<String, Int>()

    private fun hit(name: String): Boolean {
        val low = name.lowercase()
        for (k in BLOCK) if (low.contains(k)) return true
        return false
    }

    fun install(cl: ClassLoader) {
        var ok = 0
        try {
            val rc = cl.loadClass("mtopsdk.mtop.domain.MtopRequest")

            // 主闸：SDK 真正取值去签名/拼 URL 时用 getApiName，这里改结果最稳（字段直写也拦得住）
            try {
                XposedBridge.hookAllMethods(rc, "getApiName", object : XC_MethodHook() {
                    override fun afterHookedMethod(p: MethodHookParam?) {
                        val name = p?.result as? String ?: return
                        if (name.isEmpty() || name == DROP_NAME) return
                        val c = seen.merge(name, 1) { a, _ -> a + 1 } ?: 1
                        if (c == 1) FnLogger.line("[MTOP] " + name)
                        if (!hit(name)) return
                        val b = blockCnt.merge(name, 1) { a, _ -> a + 1 } ?: 1
                        HitLog.hit("MTop-违规上行")
                        if (b <= 3 || b % 20 == 0) FnLogger.line("[MTOP-拦截] " + name + " ×" + b + " → " + DROP_NAME)
                        p.result = DROP_NAME
                    }
                })
                ok++
            } catch (t: Throwable) { FnLogger.line("✘ MtopRequest.getApiName: " + t.message) }

            // 旁路：有些代码直接写字段，setApiName 只是日志
            try {
                XposedBridge.hookAllMethods(rc, "setApiName", object : XC_MethodHook() {
                    override fun beforeHookedMethod(p: MethodHookParam?) {
                        val name = p?.args?.getOrNull(0) as? String ?: return
                        if (name.isEmpty()) return
                        if (hit(name)) FnLogger.dbgOnce("mtopset:" + name, "[MTOP-设名] " + name)
                    }
                })
                ok++
            } catch (t: Throwable) {}
        } catch (t: Throwable) {
            FnLogger.line("✘ MtopChoke: " + t.message)
        }
        FnLogger.line("✔ MtopChoke 安装(" + ok + ") 拦截规则 " + BLOCK.size + " 条")
    }
}
