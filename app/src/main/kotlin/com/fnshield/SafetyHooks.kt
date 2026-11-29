package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge

/**
 * 安全屏蔽 v2（真机 10.11.1 全链）
 * 拦截规则：void → null；boolean → false；int/long/float/double → 0；对象 → 放行（防 NPE）
 * 特殊：上传 API 返回 rx.c（RxJava1 Observable）→ 返回 c.empty() 空流
 */
object SafetyHooks {

    fun install() {
        val nationLite = try { com.fnshield.BuildConfig.NATION_MODE } catch (t: Throwable) { false }
        val cl = PrefsHolder.classLoader
        dumpApi(cl, "me.ele.hb.biz.voiceservice.network.RiderSafeApi")
        dumpApi(cl, "me.ele.hb.biz.voiceservice.network.PizzaApi")

        // ============ 1) 超速 ============
        hookAll(cl, "me.ele.punchingservice.utils.PunchingConfigUtil", "超速总开关", { it.contains("Speeding") || it == "isOpenSpeedingDetection" })
        // SpeedDetector\u00242#onSuccess 是 AI 判定结果回调：吞掉会让检测链没有终止事件（终审 I 的 E 项），已删；
        // 超速上行由 OverSpeedManager.v/w 源头吞 + dx0.g.f 出口吞双层覆盖。
        // OverSpeedManager 全类（混淆方法名 b..w：f=位置入口 g=超速点计算 o=上报 s/t/u/v/w=上传）
        hookAll(cl, "me.ele.hb.biz.voiceservice.OverSpeedManager", "超速管理器", { true })
        hookAll(cl, "me.ele.hb.biz.voiceservice.OverSpeedManager\u0024a", "超速行为回调", { true })
        hookAll(cl, "me.ele.hb.biz.voiceservice.OverSpeedManager\u0024b", "超速检测回调", { true })
        hookAll(cl, "me.ele.hb.biz.voiceservice.OverSpeedManager\u0024c", "超速内部", { true })
        hookAll(cl, "me.ele.hb.overspeed.floatwindow.HBFloatWindowManager", "超速悬浮窗", { it.contains("Speed") })
        // 超速配置下发 getOverSpeedConfigDetailModelList() 返回 List（对象返回，钩不上，终审 H-6 判 0 挂载），已删；
        // 配置类本身仍由 PkgHook A 组把 primitive getter 归零。
        hookClassTrue(cl, "me.ele.hb.biz.voiceservice.model.OverSpeedUploadModel", "isBroadcast", "超速播报标记")

        // ============ 2) 闯红灯（10.11.1 点杀版·修复蓝点bug） ============
        // ★蓝点修复：mj0.a / jj0.c / jj0.e / jj0.s / jj0.j / jj0.i 移除全类拦截
        //   mj0.a 红绿灯管理器: 15方法14个是地图/UI回调(CameraPosition/Marker/倒计时/绿灯通知)
        //   jj0.c: 12个static void 全是地图渲染(多边形图层/热力图/动态marker/导航位置)
        //   jj0.e/s 事件回调、jj0.j/i 地图卡片(Lmagex) —— 全类拦截=干死小蓝点+地名
        hookAll(cl, "jj0.d", "闯红灯判定上报", { it == "o" || it == "h" || it == "j" || it == "p" || it == "q" || it == "r" })
        hookAll(cl, "jj0.q", "闯红灯上报", { it == "a" || it == "d" || it == "e" || it == "f" || it == "g" || it == "h" })
        hookAll(cl, "jj0.u", "闯红灯工具判定", { it == "c" || it == "d" || it == "e" || it == "f" || it == "g" || it == "h" || it == "i" || it == "j" || it == "k" || it == "l" })
        // 判定模型
        hookAll(cl, "me.ele.hb.trafficsafety.model.MoveStateChangeResult", "闯红灯判定结果", { true })
        hookAll(cl, "me.ele.hb.trafficsafety.model.SceneConfig4MNN", "闯红灯MNN", { true })
        hookAll(cl, "me.ele.hb.trafficsafety.model.FusedLocationResultModel", "闯红灯融合定位", { true })
        hookAll(cl, "me.ele.hb.biz.engine.navi.model.HBNaviTrafficLightState", "红绿灯状态", { true })
        hookAll(cl, "me.ele.hb.biz.order.magex.dynamicmap.workcenter.l\u0024g", "闯红灯事件", { mn ->
            mn.contains("RedLight") || mn.contains("TrafficLight") || mn.contains("GreenLight")
        })

        // ============ 3) 违规语音播报静音 ============
        hookAll(cl, "me.ele.hb.voice.spi.mist.actions.ReplayInvoker", "语音播报-违规", { true })
        hookAll(cl, "me.ele.hb.voice.spi.mist.actions.v2.ReplayInvokers", "语音播报-违规v2", { true })
        hookAll(cl, "me.ele.hb.voice.spi.mist.actions.v2.HelmetReplayInvokers", "语音播报-头盔", { true })

        // ============ 4) 头盔守护 ============
        // 头盔只堵上行出口，采集与相机 UI 一律不动：吞 onCameraOpened/状态回调会把状态机挂死在“检测中”，
        // 而 11-28 两台真机“未戴头盔”= 0 次，冒挂死风险换零收益不值（终审 I 的 E 项）。
        hookMethod(cl, "xy0.b\u0024b", "run", "头盔任务run")
        hookMethod(cl, "xy0.b", "f", "头盔任务f")
        // 相机抓拍上传（jd0.j 系）不再吞：它和"到店/送达拍照"共用链路，吞掉 Rx 回调会让上传永远没有终止事件，
        // 直接把拍照流程卡死。11-28 两台真机违规里"未戴头盔"= 0 次，动它没有收益只有风险（终审 H-8 一并收敛）。
        hookMethod(cl, "g70.d", "o", "头盔数据上报")

        // ============ 5) 分心驾驶 ============
        // SpeedDetector.n(Long)Z 是初始化方法（体内注册 addBehaviorStateCallback / addNormandieDataCallback /
        // DevaiSystemLocation，并写字段）。写 true 会整段跳过初始化再谎报成功（终审 H-4），已删。
        // 分心链改由 BehaviorHooks 的 dx0.h$b.run / dx0.g.f / fx0.a 与 GapHooks 的 ex0.a.sendEvent 在出口吞。
        // SpeedDetector\u00242#onError 同属异步回调，吞掉会让请求永远等不到结果，已删。
        // 只吞本端写入/收尾方法：w(J)=计时、x()/y()=写 "upr" 证据、a(PointModel)=喂点、g(Z)=开关、z()=收尾。
        // b(xtop.b)=发请求、m(HBCommonResponse)=响应回调，吞它们等于让 Rx 链没有结果，已排除。
        hookAll(cl, "dx0.h", "分心驾驶上报器", { it == "g" || it == "z" || it == "w" || it == "y" || it == "a" || it == "x" })
        // fx0.a 的 7 个方法里 5 个返回 Lme/ele/android/network/b;（请求构造器）、1 个返回 String、
        // 只有 <init> 是 void —— 全被对象返回闸门跳过，挂上去等于 0 挂载，已删（不是漏，是不存在可挂点）。
        // 真正的发送在 dx0.g.f / dx0.h$b.run（BehaviorHooks 已吞），构造器本身不改结果。
        // UsePhoneConfigModel 的 getter 全是 D/I（getLimitSpeed/getTouchMinMs/...）。把阈值归零属于"改判定参数"，
        // 语义未知（可能反而让判定更容易触发），且它与违规上行的堵截无关，已删，保留服务端下发的真实配置。

        // ============ 6) 上传口（返回 rx.c 的空流拦截） ============
        hookRxApi(cl, "me.ele.hb.biz.voiceservice.network.RiderSafeApi", "上传口-RiderSafe", { it == "d" || it == "c" })
        hookRxApi(cl, "me.ele.hb.biz.voiceservice.network.PizzaApi", "上传口-Pizza", { it == "c" })
        // OverSpeedManager\u00247/\u00248 是 Rx 订阅者，onSuccess/onFailure 被吞＝上传永远没结果（终审 I 的 E 项），已删。
        // 真正的发包点是下面 v/w 两个 void，源头一刀就够。
        // 最内层确定性开关：两个真正发包的 void 方法直接吞掉（不依赖 RxJava 混淆工厂，也不会 NPE）
        hookMethod(cl, "me.ele.hb.biz.voiceservice.OverSpeedManager", "v", "超速上报-v")
        hookMethod(cl, "me.ele.hb.biz.voiceservice.OverSpeedManager", "w", "超速上报-w")
        // 采集点布尔兜底：即便上报没被掐死，点位也不带“超速”标记（dex 证据：OverSpeedPointModel.isOverSpeed()Z 是违规布尔落点）
        hookClassTrue(cl, "me.ele.hb.biz.voiceservice.model.OverSpeedPointModel", "isOverSpeed", "超速点位标记")
        // 真 RPC 代理接口 a/b 是 Retrofit 接口（acc=0x0401 code=0），实现由动态代理生成，dex 里没有类可挂，
        // 终审 H-2 判这两行是 0 挂载死钩，已删。真实发包点 OverSpeedManager.v/w 是 void，上面已直接吞；
        // 上层 RiderSafeApi.d / PizzaApi.c 已被空流接管，实际覆盖面不变。
        // iv0.b\u0024d#successCallback/failureCallback 是超速通报的结果回调，吞掉会让通报流程等不到结果，已删。

        FnLogger.line("安全屏蔽v2: 超速全链+闯红灯全链+播报静音+头盔+分心 已安装（挂载数见上行 ✔ 行）")
    }

    /** boolean 方法返回 true */
    private fun hookBoolTrue(cl: ClassLoader, className: String, method: String, tag: String) {
        try {
            val c = cl.loadClass(className)
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != method) continue
                if (m.returnType != java.lang.Boolean.TYPE) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        HitLog.hit(tag)
                        param.result = true
                    }
                })) n++
            }
            FnLogger.line("✔ " + className + "." + method + "() →true [" + tag + "] 挂载成功 ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ " + className + "." + method + ": " + t.message) }
    }

    /** 指定方法返回 false（isOverSpeed 等） */
    private fun hookClassTrue(cl: ClassLoader, className: String, method: String, tag: String) {
        try {
            val c = cl.loadClass(className)
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != method || m.returnType != java.lang.Boolean.TYPE) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        HitLog.hit(tag)
                        param.result = false
                    }
                })) n++
            }
            FnLogger.line("✔ " + className + "." + method + "() →false [" + tag + "] 挂载成功 ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ " + className + "." + method + ": " + t.message) }
    }

    /** 上传 API：按方法“真实返回类型”构造空流，构造不出来就把真实类型打到日志（不再假拦） */
    private fun hookRxApi(cl: ClassLoader, className: String, tag: String, pred: (String) -> Boolean) {
        try {
            val c = cl.loadClass(className)
            val sb = StringBuilder()
            var n = 0
            var built = 0
            for (m in c.declaredMethods) {
                if (!pred(m.name)) continue
                val rt = m.returnType
                val fac = findEmptyFactory(rt)
                sb.append(m.name).append('/').append(rt.simpleName).append(' ')
                val mName = m.name
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        HitLog.hit(tag)
                        if (fac == null) {
                            FnLogger.dbgOnce("rx:" + tag + ":" + mName, "[上传口] " + tag + " " + mName + " 返回类型无空工厂 rt=" + rt.name + " 已放行")
                            return
                        }
                        try {
                            fac.isAccessible = true
                            val v = fac.invoke(null)
                            if (v != null) param.result = v
                        } catch (t: Throwable) {
                            FnLogger.dbgOnce("rxerr:" + tag + ":" + mName, "[上传口] " + tag + " " + mName + " 造空失败: " + t)
                        }
                    }
                })) {
                    n++
                    if (fac != null) built++
                }
            }
            FnLogger.line("✔ " + className + " 挂载成功 " + n + " 上传方法 [" + tag + "] 可造空=" + built + "/" + n + " 签名=" + sb)
        } catch (t: Throwable) { FnLogger.line("✘ " + className + ": " + t.message) }
    }

    /**
     * 在返回类型自身/父类/接口里找“0 参静态工厂”。
     * 两轮：先按 RxJava 习惯名（empty/never/none/nothing），再退化为“任何 0 参静态且返回类型可赋值给 rt”。
     * 为什么要有第二轮：app 的 RxJava 被 ProGuard 混淆过，实测 Lrx/c;（rx.Observable）的空流工厂被改名成 y() -> Lrx/c;，
     * 按名字找永远找不到 —— 这就是 11-28 上传口空转（空流=false）的根因。
     */
    private fun findEmptyFactory(rt: Class<*>): java.lang.reflect.Method? {
        val names = setOf("empty", "never", "none", "nothing")
        val loose = ArrayList<java.lang.reflect.Method>()
        var c: Class<*>? = rt
        var guard = 0
        while (c != null && guard < 6) {
            for (m in c.declaredMethods) {
                if (!java.lang.reflect.Modifier.isStatic(m.modifiers)) continue
                if (m.parameterTypes.isNotEmpty()) continue
                if (!rt.isAssignableFrom(m.returnType)) continue
                if (m.returnType == Void.TYPE) continue
                if (names.contains(m.name)) return m
                loose.add(m)
            }
            c = c.superclass
            guard++
        }
        if (loose.isEmpty()) {
            for (i in rt.interfaces) {
                val r = findEmptyFactory(i)
                if (r != null) return r
            }
        }
        val pick = loose.firstOrNull { it.name.length <= 3 } ?: loose.firstOrNull()
        if (pick != null) FnLogger.line("[上传口] 混淆工厂 = " + rt.name + "." + pick.name + "()（按名字没找到，退化匹配）")
        return pick
    }

    /** 把目标类的全部方法签名落日志（拿到真实返回类型，静态分析对不上时以它为准） */
    private fun dumpApi(cl: ClassLoader, className: String) {
        try {
            val c = cl.loadClass(className)
            val ms = c.declaredMethods
            val sb = StringBuilder()
            for (m in ms.take(80)) {
                sb.append(m.name).append('(').append(m.parameterTypes.size).append(")->").append(m.returnType.simpleName).append(' ')
            }
            FnLogger.line("[API面] " + className + " 方法数=" + ms.size + " : " + sb)
        } catch (t: Throwable) { FnLogger.line("✘ dumpApi " + className + ": " + t.message) }
    }

    private fun applyResult(p: XC_MethodHook.MethodHookParam, rt: Class<*>) {
        when {
            rt == Void.TYPE -> p.result = null
            rt == java.lang.Boolean.TYPE -> p.result = false
            rt == Integer.TYPE -> p.result = 0
            rt == java.lang.Long.TYPE -> p.result = 0L
            rt == java.lang.Float.TYPE -> p.result = 0f
            rt == java.lang.Double.TYPE -> p.result = 0.0
            rt == java.lang.Short.TYPE -> p.result = 0.toShort()
            rt == java.lang.Byte.TYPE -> p.result = 0.toByte()
            rt == java.lang.Character.TYPE -> p.result = '\u0000'
            else -> return
        }
    }

    private fun hookAll(cl: ClassLoader, className: String, tag: String, pred: (String) -> Boolean) {
        try {
            val c = cl.loadClass(className)
            var n = 0
            for (m in c.declaredMethods) {
                if (!pred(m.name)) continue
                // 构造器与静态初始化一律不吞：吞掉会让对象处于半初始化状态，
                // 之前 S03 吞掉 OverSpeedManager.<init>、S06 吞掉 <clinit> 就是这么埋的雷。
                if (m.name == "<init>" || m.name == "<clinit>") continue
                val rt = m.returnType
                if (rt != Void.TYPE && rt.isPrimitive.not()) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        HitLog.hit(tag)
                        applyResult(param, rt)
                    }
                })) n++
            }
            HitLog.register(tag)
            FnLogger.line("✔ " + className + " 挂载成功 " + n + " 方法 [" + tag + "]")
        } catch (t: Throwable) { FnLogger.line("✘ " + className + ": " + t.message) }
    }

    private fun hookMethod(cl: ClassLoader, className: String, method: String, tag: String) {
        try {
            val c = cl.loadClass(className)
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != method) continue
                if (m.name == "<init>" || m.name == "<clinit>") continue
                val rt = m.returnType
                if (rt != Void.TYPE && rt.isPrimitive.not()) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam?) {
                        if (param == null) return
                        HitLog.hit(tag)
                        applyResult(param, rt)
                    }
                })) n++
            }
            FnLogger.line("✔ " + className + "." + method + "() 挂载成功 " + n + " 个")
        } catch (t: Throwable) { FnLogger.line("✘ " + className + "." + method + ": " + t.message) }
    }
}
