package com.fnshield

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 日志落盘：按当前进程包名分目录
 *   蜂鸟进程  → /sdcard/Android/data/me.ele.hbdteam/files/fnshield_logs/
 *   模块进程  → /sdcard/Android/data/com.fnshield/files/fnshield_logs/
 * 直写失败时回退到 Context.getExternalFilesDir(null)/fnshield_logs（保证 11-28 那种静默丢日志不再发生）
 */
object FnLogger {

    @Volatile private var dir: File? = null
    @Volatile private var tag = ""
    @Volatile private var fails = 0
    private val onceKeys = ConcurrentHashMap<String, Boolean>()

    fun init() {
        try {
            val raw = try { File("/proc/self/cmdline").readText() } catch (t: Throwable) { "" }
            val pkg = raw.substringBefore(":").trim().trimEnd('\u0000')
            val base = if (pkg.contains(".")) pkg else "com.fnshield"
            val d = File("/sdcard/Android/data/" + base + "/files/fnshield_logs")
            d.mkdirs()
            dir = d
            tag = "[" + base + "]"
            write("模块已加载 pid=" + android.os.Process.myPid() + " 目录=" + d.absolutePath)
        } catch (t: Throwable) {
            Log.e("FnShield", "日志初始化失败: " + t)
            initFromApp()
        }
    }

    /** 直写不行时用应用自己的外部目录（一定可写） */
    fun initFromApp() {
        if (dir != null) return
        try {
            val app = android.app.AndroidAppHelper.currentApplication() ?: return
            val d = File(app.getExternalFilesDir(null), "fnshield_logs")
            d.mkdirs()
            if (!d.isDirectory) return
            dir = d
            tag = "[" + app.packageName + "]"
            write("模块已加载(回退) pid=" + android.os.Process.myPid() + " 目录=" + d.absolutePath)
        } catch (t: Throwable) { Log.e("FnShield", "回退目录失败: " + t) }
    }

    private val lock = Any()

    fun write(msg: String) {
        synchronized(lock) {
            try {
                var d = dir
                if (d == null) { initFromApp(); d = dir }
                if (d == null) return
                val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                val f = File(d, "fnshield_" + stamp + ".log")
                val line = "[" + time + "] " + msg + "\n"
                FileOutputStream(f, true).use { it.write(line.toByteArray(Charsets.UTF_8)) }
                fails = 0
            } catch (t: Throwable) {
                Log.d("FnShield", "日志写盘失败: " + t)
                if (++fails >= 5) { dir = null; fails = 0; initFromApp() }
            }
        }
    }

    fun line(msg: String) {
        Log.d("FnShield", msg)
        write(msg)
    }

    /** 同 key 只落一次，避免刷爆日志 */
    fun dbgOnce(key: String, msg: String) {
        if (onceKeys.putIfAbsent(key, true) != null) return
        line("[一次] " + msg)
    }
}
