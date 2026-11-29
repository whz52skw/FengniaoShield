package com.fnshield

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge

/** 通用智能拦截器 + 反向开关（对标 location.patch） */
object SmartHook {
    /** 按返回类型拦截：对象返回放行，避免 NPE */
    fun apply(p: XC_MethodHook.MethodHookParam, rt: Class<*>) {
        when {
            rt == Void.TYPE -> p.result = null
            rt == java.lang.Boolean.TYPE -> p.result = false
            rt == Integer.TYPE -> p.result = 0
            rt == java.lang.Long.TYPE -> p.result = 0L
            rt == java.lang.Float.TYPE -> p.result = 0f
            rt == java.lang.Double.TYPE -> p.result = 0.0
            rt == java.lang.Short.TYPE -> p.result = 0.toShort()
            rt == java.lang.Byte.TYPE -> p.result = 0.toByte()
            else -> Unit
        }
    }

    /**
     * 单条安全挂载：抽象/接口方法跳过，单条失败不拖垮同类其它方法。
     * 为什么要有它：之前每个 hook 循环都是 try 包住整个 for，且 setAccessibility 抛一次异常就中止整类，
     * 第四轮终审 F 的 B2 就是这么漏的（40 个站点挂在 interface/abstract 上，一条失败连带同类的活钩子全废）。
     */
    fun hookSafe(m: java.lang.reflect.Method, tag: String, h: XC_MethodHook): Boolean {
        return try {
            if (java.lang.reflect.Modifier.isAbstract(m.modifiers)) {
                FnLogger.dbgOnce("abs:" + m.declaringClass.name + "#" + m.name + "#" + tag,
                    "跳过抽象/接口方法 " + m.declaringClass.name + "#" + m.name + " [" + tag + "]")
                false
            } else {
                XposedBridge.hookMethod(m, h)
                true
            }
        } catch (t: Throwable) {
            FnLogger.line("✘ 单条挂载失败 " + m.declaringClass.name + "#" + m.name + " [" + tag + "]: " + t.message)
            false
        }
    }

    /**
     * 同 hookSafe，但没有调用方提供的 tag：用 类#方法 当 tag。
     * 给那些"原本直接 XposedBridge.hookMethod、循环里一个异常就整类中止"的老站点用。
     */
    fun hookSafe(m: java.lang.reflect.Method, h: XC_MethodHook): Boolean =
        hookSafe(m, m.declaringClass.name + "#" + m.name, h)

    /** 全类拦截（primitive only） */
    fun hookClass(cl: ClassLoader, cn: String, tag: String, pred: (String) -> Boolean = { true }) {
        try {
            val c = cl.loadClass(cn)
            var n = 0
            for (m in c.declaredMethods) {
                if (!pred(m.name)) continue
                if (m.name == "<init>" || m.name == "<clinit>") continue
                val rt = m.returnType
                if (rt != Void.TYPE && !rt.isPrimitive) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(p: MethodHookParam?) {
                        if (p == null) return
                        HitLog.hit(tag)
                        SmartHook.apply(p, rt)
                    }
                })) n++
            }
            HitLog.register(tag)
            FnLogger.line("✔ " + cn + " 挂载成功 " + n + " 方法 [" + tag + "]")
        } catch (t: Throwable) { FnLogger.line("✘ " + cn + ": " + t.message) }
    }

    /** 指定方法拦截（void 置空 / 基本类型置零）；对象返回自动跳过，避免 NPE */
    fun hookMethod(cl: ClassLoader, cn: String, mn: String, tag: String) {
        try {
            val c = cl.loadClass(cn)
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != mn) continue
                if (m.name == "<init>" || m.name == "<clinit>") continue
                val rt = m.returnType
                if (rt != Void.TYPE && !rt.isPrimitive) continue
                if (hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(p: MethodHookParam?) {
                        if (p == null) return
                        HitLog.hit(tag)
                        SmartHook.apply(p, rt)
                    }
                })) n++
            }
            HitLog.register(tag)
            FnLogger.line("✔ " + cn + "." + mn + " 挂载成功 " + n + " 个 [" + tag + "]")
        } catch (t: Throwable) { FnLogger.line("✘ " + cn + "." + mn + ": " + t.message) }
    }

    /** boolean 方法统一返回 true（通过/成功类） */
    fun hookTrueMethod(cl: ClassLoader, cn: String, mn: String, tag: String) {
        try {
            val c = cl.loadClass(cn)
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != mn) continue
                if (m.name == "<init>" || m.name == "<clinit>") continue
                // 只碰 boolean：同名非 boolean 方法被写 true 会触发 ClassCastException
                if (m.returnType != java.lang.Boolean.TYPE) continue
                if (SmartHook.hookSafe(m, tag, object : XC_MethodHook() {
                    override fun beforeHookedMethod(p: MethodHookParam?) {
                        if (p == null) return
                        HitLog.hit(tag)
                        p.result = true
                    }
                })) n++
            }
            HitLog.register(tag)
            FnLogger.line("✔ " + cn + "." + mn + " →true [" + tag + "] ×" + n)
        } catch (t: Throwable) { FnLogger.line("✘ " + cn + "." + mn + ": " + t.message) }
    }
}
