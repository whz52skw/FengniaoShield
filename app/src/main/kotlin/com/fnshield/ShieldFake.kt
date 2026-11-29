package com.fnshield

import android.location.Location
import android.location.LocationListener
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.util.Timer
import java.util.TimerTask
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 虚拟定位（系统 LocationManager 层）+ 模拟路线 + 遵守交规控速
 * 实现：hook getLastKnownLocation / requestLocationUpdates 两个系统入口
 */
object ShieldFake {
    @Volatile private var fakeLat = 0.0
    @Volatile private var fakeLng = 0.0
    @Volatile private var fakeSpeed = 6.5f
    @Volatile private var simSpeed = 100
    // 真实定位（app 自己请求到的原值，供地图/搜索当基准）
    @Volatile var lastRealLat = 0.0
    @Volatile var lastRealLng = 0.0
    private val listeners = CopyOnWriteArrayList<LocationListener>()

    fun install(cl: ClassLoader) {
        reload()
        hookLastKnown()
        hookRequestUpdates()
        hookAMapGetter(cl)
        FnLogger.line("[Fake] 虚拟定位层已挂")
    }

    fun reload() {
        fakeLat = PrefsHolder.getFakeLat()
        fakeLng = PrefsHolder.getFakeLng()
        simSpeed = PrefsHolder.simSpeed
        fakeSpeed = simSpeed.toFloat()
    }

    fun applyFake(lat: Double, lng: Double) {
        fakeLat = lat; fakeLng = lng
        PrefsHolder.setFakeLat(lat); PrefsHolder.setFakeLng(lng)
        pushFake()
        FnLogger.line("[Fake] 应用假坐标 " + lat + "," + lng)
    }

    /** 假定位是否可用（开关开 + 坐标有效，避免 0,0 跑到海上） */
    private fun fakeValid(): Boolean {
        if (!PrefsHolder.getFakeEnabled()) return false
        val la = PrefsHolder.getFakeLat(); val ln = PrefsHolder.getFakeLng()
        if (Math.abs(la) < 0.0001 && Math.abs(ln) < 0.0001) return false
        return Math.abs(la) <= 90.0 && Math.abs(ln) <= 180.0
    }

    private fun makeLoc(): Location {
        val l = Location("gps")
        l.latitude = fakeLat; l.longitude = fakeLng
        l.speed = fakeSpeed; l.accuracy = 5f
        l.time = System.currentTimeMillis(); l.provider = "gps"
        return l
    }

    private fun pushFake() {
        val loc = makeLoc()
        for (lis in listeners) {
            try { Handler(Looper.getMainLooper()).post { lis.onLocationChanged(loc) } } catch (_: Throwable) {}
        }
    }

    private fun hookLastKnown() {
        try {
            val c = Class.forName("android.location.LocationManager")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "getLastKnownLocation") continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(p: MethodHookParam?) {
                        if (p == null) return
                        val real = p.result as? Location
                        if (real != null && (real.latitude != 0.0 || real.longitude != 0.0)) {
                            lastRealLat = real.latitude; lastRealLng = real.longitude
                        }
                        if (!fakeValid()) return
                        HitLog.hit("假定位-last"); p.result = makeLoc()
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "假定位 getLastKnownLocation 挂载成功 ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ 假定位 last: " + t.message) }
    }

    private fun hookRequestUpdates() {
        try {
            val c = Class.forName("android.location.LocationManager")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "requestLocationUpdates") continue
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun beforeHookedMethod(p: MethodHookParam?) {
                        if (p == null || !fakeValid()) return
                        for (a in p.args) if (a is LocationListener) {
                            if (!listeners.contains(a)) listeners.add(a)
                            HitLog.hit("假定位-updates")
                        }
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "假定位 requestLocationUpdates 挂载成功 ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ 假定位 updates: " + t.message) }
    }

    /** 双保险：高德 AMapLocation 坐标 getter 也拦 */
    private fun hookAMapGetter(cl: ClassLoader) {
        try {
            val c = cl.loadClass("com.amap.api.location.AMapLocation")
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "getLatitude" && m.name != "getLongitude" && m.name != "getSpeed") continue
                val isLat = m.name == "getLatitude"
                val isLng = m.name == "getLongitude"
                if (SmartHook.hookSafe(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(p: MethodHookParam?) {
                        if (p == null) return
                        try {
                            val r = p.result
                            if (isLat && r is Double && r != 0.0) lastRealLat = r
                            if (isLng && r is Double && r != 0.0) lastRealLng = r
                        } catch (_: Throwable) {}
                        if (!fakeValid()) return
                        HitLog.hit("假定位-amap")
                        when {
                            isLat -> p.result = fakeLat
                            isLng -> p.result = fakeLng
                            else -> p.result = if (PrefsHolder.obeyTraffic) fakeSpeed else 40f
                        }
                    }
                })) n++
            }
            FnLogger.line((if (n > 0) "✔ " else "✘ ") + "假定位 AMapLocation getter 挂载成功 ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ 假定位 amap: " + t.message) }
    }

    fun setSimSpeed(kmh: Int) {
        simSpeed = kmh
        fakeSpeed = kmh.toFloat()
        PrefsHolder.setSimSpeed(kmh)
        FnLogger.line("[Fake] 模拟速度 = " + kmh + " km/h")
    }

    /** 对外：关闭虚拟定位（恢复真实定位，所有 hook 放行） */
    fun clearFake() {
        PrefsHolder.setFakeEnabled(false)
        FnLogger.line("[Fake] 已关闭虚拟定位，恢复真实定位")
    }

}