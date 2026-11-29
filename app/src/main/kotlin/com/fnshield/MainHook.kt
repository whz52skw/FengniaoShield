package com.fnshield

import android.util.Log
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage

/** FnShield 最终版 */
class MainHook : IXposedHookLoadPackage {
    companion object {
        @Volatile var nationMode = false
    }
    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "me.ele.hbdteam") return
        PrefsHolder.classLoader = lpparam.classLoader
        FnLogger.init()
        FnLogger.line("进程启动: " + lpparam.processName)

        val nation = try { com.fnshield.BuildConfig.NATION_MODE } catch (t: Throwable) { false }
        nationMode = nation
        initPrefs(lpparam)
        if (!nation) {
            try { GpsTrustHooks.install() } catch (t: Throwable) { Log.e("FnShield", "GpsTrust: " + t) }
            try { NormandyHooks.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "Normandy: " + t) }
            try { ModelHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Model: " + t) }
        } else FnLogger.line("整合版模式：定位相关层已停用")
        try { SafetyHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Safety: " + t) }
        try { EvidenceHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Evidence: " + t) }
        try { BehaviorHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Behavior: " + t) }
        try { PunchHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Punch: " + t) }
        try { SpeedClampHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Speed: " + t) }
        try { GapHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Gap: " + t) }
        if (nation) {
            try { ShieldFake.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "Fake: " + t) }
            try { ShieldFloat.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "Float: " + t) }
            try { ShieldMap.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "Map: " + t) }
        }
        try { SignatureBypass.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "SigBypass: " + t) }
        try { ShieldProbe.install() } catch (t: Throwable) { Log.e("FnShield", "Probe: " + t) }
        if (!nation) {
            try { PkgHook.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "PkgHook: " + t) }
        } else FnLogger.line("整合版：兜底层停用(不碰地图数据链)")
        try { UpdateBlockerHooks.install() } catch (t: Throwable) { Log.e("FnShield", "Update: " + t) }
        if (!nation) {
            try { LocationObserver2.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "LocObs2: " + t) }
            try { LocationObserver.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "LocObs: " + t) }
        }
        try { AccsSniffer.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "Accs: " + t) }
        try { AnetworkSniffer.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "ANet: " + t) }
        try { CrashLogger.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "Crash: " + t) }
        // MtopChoke 已停用：红队证实 apiName 只存在于 @POST 注解里、没有 const-string 引用，
        // 而 MtopRequest.getApiName 有 44 处调用点，改假名会误伤登录/定位。请求走 ele 自研 anetwork。
        FnLogger.line("[停用] MtopChoke（注解式端点，改 apiName 会误伤登录/定位）")
        try { OkHttpSniffer.install(lpparam.classLoader) } catch (t: Throwable) { Log.e("FnShield", "OkHttp: " + t) }
        if (lpparam.processName == "me.ele.hbdteam") WatchdogHeartbeat.start()
        FnLogger.line("全部层挂载完成（最终版）")
    }

    private fun initPrefs(lpparam: XC_LoadPackage.LoadPackageParam) {
        try {
            val atCls = Class.forName("android.app.ActivityThread")
            val app = atCls.getMethod("currentApplication").invoke(null)
            if (app != null) {
                PrefsHolder.init(app as android.content.Context)
                return
            }
        } catch (t: Throwable) { }
        try {
            XposedHelpers.findAndHookMethod("android.app.Application", lpparam.classLoader, "onCreate", object : XC_MethodHook() {
                override fun afterHookedMethod(p: MethodHookParam?) {
                    val a = p?.thisObject as? android.app.Application ?: return
                    try { PrefsHolder.init(a) } catch (t: Throwable) {}
                }
            })
        } catch (t: Throwable) { }
    }
}
