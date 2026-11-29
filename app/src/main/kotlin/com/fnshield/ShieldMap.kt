package com.fnshield

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import org.json.JSONArray
import org.json.JSONObject

/**
 * 地图（借 app 自带 SelectLocateActivity 叠加 FnShield UI）
 * 功能：开启 / 收藏 / 收藏夹 / 搜索 / 设置（速度滑块）
 */
object ShieldMap {
    private const val ACT = "me.ele.im.location.SelectLocateActivity"
    private const val UI_TAG = "FnShieldMapUI"
    @Volatile private var openBtn: TextView? = null

    fun install(cl: ClassLoader) {
        try {
            XposedHelpers.findAndHookMethod(ACT, cl, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(p: MethodHookParam?) {
                    val act = p?.thisObject as? Activity ?: return
                    try { overlay(act) } catch (t: Throwable) { FnLogger.line("[Map] 叠加失败: " + t.message) }
                }
            })
            FnLogger.line("[Map] SelectLocateActivity 叠加 hook 已挂")
        } catch (t: Throwable) { FnLogger.line("[Map] 挂载失败: " + t.message) }
    }

    fun open(act: Activity) {
        try {
            act.startActivity(Intent().setClassName(act, ACT))
            FnLogger.line("[Map] 打开地图")
        } catch (t: Throwable) { toast(act, "打开地图失败: " + t.message); FnLogger.line("[Map] 打开失败: " + t.message) }
    }

    private fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    /** 落盘调试日志（读得到的真实数据） */
    private fun dbg(act: Activity, msg: String) {
        try {
            val dir = act.getExternalFilesDir(null) ?: act.filesDir
            val f = java.io.File(dir, "fnshield_dbg.log")
            java.io.FileOutputStream(f, true).use {
                it.write(("[" + java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date()) + "] " + msg + "\n").toByteArray())
            }
        } catch (_: Throwable) {}
    }

    private fun overlay(act: Activity) {
        val decor = act.window?.decorView as? ViewGroup ?: return
        if (decor.findViewWithTag<View>(UI_TAG) != null) return
        val root = FrameLayout(act).apply { tag = UI_TAG; isClickable = false }

        val top = TextView(act).apply {
            text = "FnShield，点击这里可跳转下一单"
            textSize = 16f; setTextColor(Color.parseColor("#222222")); setTypeface(typeface, Typeface.BOLD)
            setBackgroundColor(Color.parseColor("#F5F5F5")); gravity = Gravity.CENTER
            setPadding(dp(act,10), dp(act,10), dp(act,10), dp(act,10))
        }
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act,56), Gravity.TOP))

        val bottom = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE)
            setPadding(dp(act,4), dp(act,6), dp(act,4), dp(act,6))
        }
        for (label in listOf("开启", "收藏", "收藏夹", "搜索")) {
            val color = when (label) {
                "开启" -> "#2FA36B"; "收藏" -> "#C0392B"; "收藏夹" -> "#E67E22"; "搜索" -> "#8E44AD"; else -> "#16A085"
            }
            val btn = TextView(act).apply {
                text = label; textSize = 15f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                background = GradientDrawable().apply { cornerRadius = dp(act,8).toFloat(); setColor(Color.parseColor(color)) }
                layoutParams = LinearLayout.LayoutParams(0, dp(act,44), 1f).apply { setMargins(dp(act,3), 0, dp(act,3), 0) }
                setOnClickListener { onClickBtn(act, label) }
            }
            if (label == "开启") {
                openBtn = btn
                if (PrefsHolder.getFakeEnabled()) setBtnState(act, true)
            }
            bottom.addView(btn)
        }
        root.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        val ver = TextView(act).apply {
            text = "Version: " + BuildConfig.VERSION_NAME + "    速度: " + PrefsHolder.simSpeed + " km/h"
            textSize = 13f; setTextColor(Color.parseColor("#333333")); setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER; setBackgroundColor(Color.parseColor("#E8F5E9"))
            setPadding(dp(act,8), dp(act,4), dp(act,8), dp(act,4))
        }
        root.addView(ver, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(act,58) })

        decor.addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        hideNativeTitleBar(act, decor)
        startPollCamera(act)
        FnLogger.line("[Map] 地图 UI 叠加完成")
    }

    private fun onClickBtn(act: Activity, label: String) {
        when (label) {
            "开启" -> { if (PrefsHolder.getFakeEnabled()) doStop(act) else doOpen(act) }
            "收藏" -> askFavorite(act)
            "收藏夹" -> showFavorites(act)
            "搜索" -> askSearch(act)
            else -> {}
        }
    }

    // ============ 速度滑块 ============
    private fun askSpeed(act: Activity) {
        try {
            val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(act,16), dp(act,12), dp(act,16), dp(act,12)) }
            val label = TextView(act).apply { text = "模拟速度：" + PrefsHolder.simSpeed + " km/h"; textSize = 16f; setTextColor(Color.BLACK) }
            val bar = SeekBar(act).apply {
                max = 149; progress = PrefsHolder.simSpeed - 1
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) { label.text = "模拟速度：" + (progress + 1) + " km/h" }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            box.addView(TextView(act).apply { text = "模拟路线速度设置"; textSize = 18f; setTypeface(typeface, Typeface.BOLD); setTextColor(Color.BLACK) })
            box.addView(TextView(act).apply { text = "默认 100 km/h，请勿设置过大速度值"; textSize = 12f; setTextColor(Color.GRAY) })
            box.addView(label); box.addView(bar)
            AlertDialog.Builder(act).setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定") { _, _ ->
                    val v = bar.progress + 1
                    PrefsHolder.setSimSpeed(v)
                    ShieldFake.setSimSpeed(v)
                    toast(act, "速度已设置为 " + v + " km/h")
                    FnLogger.line("[Map] 速度=" + v)
                }.show()
        } catch (t: Throwable) { toast(act, "设置失败: " + t.message) }
    }

    // ============ 收藏 ============
    private fun askFavorite(act: Activity) {
        try {
            val et = EditText(act).apply { hint = "请输入备注（可选）"; inputType = InputType.TYPE_CLASS_TEXT }
            AlertDialog.Builder(act)
                .setTitle("收藏位置")
                .setMessage("是否收藏当前位置？")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("确定收藏") { _, _ ->
                    val lat = PrefsHolder.getFakeLat(); val lng = PrefsHolder.getFakeLng()
                    if (lat == 0.0 && lng == 0.0) { toast(act, "请先在地图上选点"); return@setPositiveButton }
                    addFavorite(et.text.toString().ifEmpty { "未命名" }, lat, lng)
                    toast(act, "收藏成功！")
                }.show()
        } catch (t: Throwable) { toast(act, "收藏失败: " + t.message) }
    }

    private fun addFavorite(note: String, lat: Double, lng: Double) {
        val arr = JSONArray(PrefsHolder.getFavorites())
        arr.put(JSONObject().put("note", note).put("lat", lat).put("lng", lng))
        PrefsHolder.setFavorites(arr.toString())
        FnLogger.line("[Map] 收藏 " + note + " " + lat + "," + lng)
    }

    private fun showFavorites(act: Activity) {
        try {
            val arr = JSONArray(PrefsHolder.getFavorites())
            if (arr.length() == 0) { toast(act, "收藏夹是空的"); return }
            val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(act,12), dp(act,8), dp(act,12), dp(act,8)) }
            var dlgRef: AlertDialog? = null
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val note = o.optString("note", "未命名")
                val la = o.optDouble("lat", 0.0); val ln = o.optDouble("lng", 0.0)
                val idx = i
                val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(act,8), 0, dp(act,8)) }
                row.addView(TextView(act).apply {
                    text = note + "\n" + String.format("%.6f,%.6f", la, ln)
                    textSize = 14f; setTextColor(Color.BLACK)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { doOpenAt(act, la, ln); dlgRef?.dismiss() }
                })
                row.addView(TextView(act).apply {
                    text = "删除"; textSize = 13f; setTextColor(Color.RED); setPadding(dp(act,10), 0, 0, 0)
                    setOnClickListener {
                        // 实时刷新：删完重建列表
                        val cur = JSONArray(PrefsHolder.getFavorites())
                        val nxt = JSONArray()
                        for (k in 0 until cur.length()) { if (k != idx) nxt.put(cur.getJSONObject(k)) }
                        PrefsHolder.setFavorites(nxt.toString())
                        toast(act, "已删除")
                        dlgRef?.dismiss()
                        showFavorites(act)
                    }
                })
                box.addView(row)
            }
            val sv = ScrollView(act).apply { addView(box) }
            dlgRef = AlertDialog.Builder(act).setTitle("收藏夹 (" + arr.length() + "个)").setView(sv).setPositiveButton("关闭", null).create()
            dlgRef.show()
        } catch (t: Throwable) { toast(act, "读取收藏夹失败: " + t.message) }
    }

    // ============ 搜索（反射 app 自带高德 PoiSearch） ============
    private fun askSearch(act: Activity) {
        try {
            val et = EditText(act).apply { hint = "输入地址或地点名称"; inputType = InputType.TYPE_CLASS_TEXT }
            AlertDialog.Builder(act)
                .setTitle("搜索位置")
                .setView(et)
                .setNegativeButton("取消", null)
                .setPositiveButton("搜索") { _, _ ->
                    val kw = et.text.toString().trim()
                    if (kw.isEmpty()) { toast(act, "请输入关键词"); return@setPositiveButton }
                    poiSearch(act, kw)
                }.show()
        } catch (t: Throwable) { toast(act, "搜索失败: " + t.message) }
    }

    private fun poiSearch(act: Activity, keyword: String) {
        try {
            val cl = act.javaClass.classLoader
            val poiCls = Class.forName("com.amap.api.services.poisearch.PoiSearch", false, cl)
            val queryCls = Class.forName("com.amap.api.services.poisearch.PoiSearch\$Query", false, cl)
            val query = queryCls.getConstructor(String::class.java, String::class.java).newInstance(keyword, "")
            try { queryCls.getMethod("setPageSize", Int::class.javaPrimitiveType).invoke(query, 20) } catch (_: Throwable) {}
            // 搜索中心 = 真实定位（拿不到用当前设定点），范围 50km
            val la = if (ShieldFake.lastRealLat != 0.0) ShieldFake.lastRealLat else PrefsHolder.getFakeLat()
            val ln = if (ShieldFake.lastRealLng != 0.0) ShieldFake.lastRealLng else PrefsHolder.getFakeLng()
            if (la != 0.0 || ln != 0.0) {
                try {
                    val latLngCls = Class.forName("com.amap.api.services.core.LatLonPoint", false, cl)
                    val latLng = latLngCls.getConstructor(Double::class.javaPrimitiveType, Double::class.javaPrimitiveType).newInstance(la, ln)
                    try { queryCls.getMethod("setLocation", latLngCls).invoke(query, latLng) } catch (_: Throwable) {}
                    try { queryCls.getMethod("setDistance", Int::class.javaPrimitiveType).invoke(query, 50000) } catch (_: Throwable) {}
                    FnLogger.line("[Map] 搜索中心 " + la + "," + ln + " 50km")
                } catch (t: Throwable) { FnLogger.line("[Map] 设中心失败: " + t.message) }
            }
            val search = poiCls.getConstructor(Context::class.java, queryCls).newInstance(act, query)
            val lisCls = Class.forName("com.amap.api.services.poisearch.PoiSearch\$OnPoiSearchListener", false, cl)
            val proxy = java.lang.reflect.Proxy.newProxyInstance(cl, arrayOf(lisCls)) { _, m, args ->
                if (m.name == "onPoiSearched" && args != null && args.isNotEmpty()) {
                    try {
                        val result = args[0]
                        val pois = result.javaClass.getMethod("getPois").invoke(result) as List<*>
                        val list = ArrayList<Array<Any>>()
                        for (poi in pois) {
                            if (poi == null) continue
                            try {
                                val title = poi.javaClass.getMethod("getTitle").invoke(poi) as String
                                val addr = poiAddr(poi)
                                var dist = 0f
                                try { dist = poi.javaClass.getMethod("getDistance").invoke(poi) as Float } catch (_: Throwable) {}
                                val llp = poi.javaClass.getMethod("getLatLonPoint").invoke(poi)
                                val la = llp.javaClass.getMethod("getLatitude").invoke(llp) as Double
                                val ln = llp.javaClass.getMethod("getLongitude").invoke(llp) as Double
                                list.add(arrayOf(title, addr, dist, la, ln))
                            } catch (_: Throwable) {}
                        }
                        list.sortBy { (it[2] as Float) }
                        Handler(Looper.getMainLooper()).post { showSearchResult(act, keyword, list) }
                    } catch (t: Throwable) { FnLogger.line("[Map] 解析搜索结果失败: " + t.message) }
                }
                null
            }
            poiCls.getMethod("setOnPoiSearchListener", lisCls).invoke(search, proxy)
            poiCls.getMethod("searchPOIAsyn").invoke(search)
            toast(act, "搜索中…")
            FnLogger.line("[Map] 搜索 " + keyword)
        } catch (t: Throwable) {
            toast(act, "搜索失败(需网络): " + t.message)
            FnLogger.line("[Map] 搜索异常: " + t.message)
        }
    }

    /** 隐藏蜂鸟原生标题栏（发送位置/发送）+ 原生搜索框：按 id/文字精确藏，不误伤列表 */
    private fun hideNativeTitleBar(act: Activity, decor: ViewGroup) {
        try {
            // 1) 标准 ActionBar
            try { act.actionBar?.hide() } catch (_: Throwable) {}
            val abId = act.resources.getIdentifier("action_bar", "id", "android")
            if (abId != 0) try { act.findViewById<View>(abId)?.visibility = View.GONE } catch (_: Throwable) {}

            // 2) 标题文字「发送位置」「发送」：只藏文字本身，绝不往上藏容器（避免误伤列表/地图）
            for (v in findTextViews(decor, listOf("发送位置", "发送"))) {
                v.visibility = View.GONE
            }

            // 3) 原生搜索栏：按 id 精确藏（tool_bar 是最外层，含搜索框+城市）
            var hid = 0
            for (idName in listOf("tool_bar", "search_address_container", "search_view", "edit_search_view", "city_divider_view")) {
                val id = act.resources.getIdentifier(idName, "id", act.packageName)
                if (id != 0) {
                    try {
                        val v = act.findViewById<View>(id)
                        if (v != null && v.visibility != View.GONE) { v.visibility = View.GONE; hid++ }
                    } catch (_: Throwable) {}
                }
            }
            if (hid > 0) FnLogger.line("[Map] 已隐藏原生搜索栏(" + hid + ")")
        } catch (t: Throwable) { FnLogger.line("[Map] 隐藏标题栏失败: " + t.message) }
    }

    private fun findEditTexts(root: View): List<View> {
        val out = ArrayList<View>()
        fun walk(v: View) {
            if (v is EditText) out.add(v)
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return out
    }

    private fun findTextViews(root: View, texts: List<String>): List<View> {
        val out = ArrayList<View>()
        fun walk(v: View) {
            if (v is TextView) {
                val t = v.text?.toString() ?: ""
                if (texts.any { t.contains(it) }) out.add(v)
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return out
    }

    /** 取 POI 的「省市区镇」地址 */
    private fun poiAddr(poi: Any): String {
        val sb = StringBuilder()
        for (m in listOf("getProvinceName", "getCityName", "getAdcodeName", "getTownship")) {
            try {
                val s = poi.javaClass.getMethod(m).invoke(poi) as? String
                if (!s.isNullOrEmpty() && !sb.contains(s)) sb.append(s)
            } catch (_: Throwable) {}
        }
        if (sb.isEmpty()) {
            try { (poi.javaClass.getMethod("getSnippet").invoke(poi) as? String)?.let { if (it.isNotEmpty()) sb.append(it) } } catch (_: Throwable) {}
        }
        return sb.toString()
    }

    private fun showSearchResult(act: Activity, keyword: String, list: List<Array<Any>>) {
        try {
            if (list.isEmpty()) { toast(act, "没搜到「" + keyword + "」"); return }
            val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(act,12), dp(act,8), dp(act,12), dp(act,8)) }
            for (item in list) {
                val title = item[0] as String
                val addr = item[1] as String
                val dist = item[2] as Float
                val la = item[3] as Double
                val ln = item[4] as Double
                val tail = if (dist > 0f) "  [" + String.format("%.1fkm", dist / 1000.0) + "]" else ""
                box.addView(TextView(act).apply {
                    text = title + (if (addr.isNotEmpty()) "\n" + addr else "") + tail
                    textSize = 14f; setTextColor(Color.BLACK); setPadding(0, dp(act,8), 0, dp(act,8))
                    setOnClickListener { doOpenAt(act, la, ln) }
                })
            }
            val sv = ScrollView(act).apply { addView(box) }
            AlertDialog.Builder(act).setTitle("搜索「" + keyword + "」").setView(sv).setPositiveButton("关闭", null).show()
        } catch (t: Throwable) { toast(act, "显示结果失败: " + t.message) }
    }

    // ============ 开启 / 指定点 ============
    private fun doOpen(act: Activity) {
        var lat = PrefsHolder.getFakeLat(); var lng = PrefsHolder.getFakeLng()
        if (lat == 0.0 && lng == 0.0) {
            val c = mapCenter(act)
            if (c != null) { lat = c.first; lng = c.second; FnLogger.line("[Map] 用地图中心 " + lat + "," + lng) }
            else { toast(act, "请先在地图上点一下选点"); return }
        }
        PrefsHolder.setFakeLat(lat); PrefsHolder.setFakeLng(lng)
        dbg(act, "doOpen: lat=" + lat + " lng=" + lng + " mapCenter=" + (mapCenter(act) != null))
        PrefsHolder.setFakeEnabled(true)
        ShieldFake.applyFake(lat, lng)
        setBtnState(act, true)
        toast(act, "已开启虚拟定位")
        FnLogger.line("[Map] 开启虚拟定位 " + lat + "," + lng)
    }

    /** 开启=锁定点（停止模拟路线），停止=回真实定位 */
    private fun doStop(act: Activity) {
        ShieldFake.clearFake()
        setBtnState(act, false)
        toast(act, "已恢复真实定位")
        FnLogger.line("[Map] 停止虚拟定位，恢复真实")
    }

    private fun setBtnState(act: Activity, running: Boolean) {
        openBtn?.post {
            openBtn?.text = if (running) "停止" else "开启"
            openBtn?.background = GradientDrawable().apply {
                cornerRadius = dp(act, 8).toFloat()
                setColor(Color.parseColor(if (running) "#C0392B" else "#2FA36B"))
            }
        }
    }

    /** 定时轮询地图中心（800ms）：拖动/列表/搜索移动地图后自动捕获中心点，且不覆盖 app 自己的监听 */
    private fun startPollCamera(act: Activity) {
        try {
            val r = object : Runnable {
                override fun run() {
                    try {
                        val amap = findAmap(act)
                        if (amap == null) {
                            dbg(act, "poll: findAmap=null")
                        } else {
                            val cam = amap.javaClass.getMethod("getCameraPosition").invoke(amap)
                            if (cam == null) { dbg(act, "poll: cam=null") }
                            else {
                                // CameraPosition.target / LatLng.latitude,longitude 都是 public 字段，不是方法
                                val target = cam.javaClass.getField("target").get(cam)
                                if (target == null) { dbg(act, "poll: target=null") }
                                else {
                                    val la = (target.javaClass.getField("latitude").get(target) as? Number)?.toDouble() ?: 0.0
                                    val ln = (target.javaClass.getField("longitude").get(target) as? Number)?.toDouble() ?: 0.0
                                    dbg(act, "poll: center=" + la + "," + ln)
                                    if (Math.abs(la) > 0.0001 || Math.abs(ln) > 0.0001) {
                                        PrefsHolder.setFakeLat(la); PrefsHolder.setFakeLng(ln)
                                    }
                                }
                            }
                        }
                    } catch (t: Throwable) { dbg(act, "poll err: " + t.message) }
                    try { act.window?.decorView?.postDelayed(this, 800) } catch (_: Throwable) {}
                }
            }
            act.window?.decorView?.postDelayed(r, 800)
            FnLogger.line("[Map] 地图中心轮询已启动")
        } catch (t: Throwable) { FnLogger.line("[Map] 轮询失败: " + t.message) }
    }

    /** 找 AMap：从 View 树里找 MapView（com.amap.api.maps.MapView）再 getMap() */
    private fun findAmap(act: Activity): Any? {
        try {
            val decor = act.window?.decorView
            if (decor != null) {
                val r = findMapViewAmap(decor)
                if (r != null) return r
            }
        } catch (_: Throwable) {}
        // 兜底：反射 Activity 字段
        try {
            var cls: Class<*>? = act.javaClass
            var depth = 0
            while (cls != null && depth < 6) {
                for (f in cls.declaredFields) {
                    try {
                        f.isAccessible = true
                        val v = f.get(act) ?: continue
                        if (v.javaClass.name == "com.amap.api.maps.AMap") return v
                    } catch (_: Throwable) {}
                }
                cls = cls.superclass; depth++
            }
        } catch (_: Throwable) {}
        return null
    }

    /** 递归：任何 View 只要有 getMap() 且返回 AMap，就是 MapView */
    private fun findMapViewAmap(v: View): Any? {
        try {
            try {
                val m = v.javaClass.getMethod("getMap")
                val amap = m.invoke(v)
                if (amap != null && amap.javaClass.name == "com.amap.api.maps.AMap") return amap
            } catch (_: Throwable) {}
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val r = findMapViewAmap(v.getChildAt(i))
                    if (r != null) return r
                }
            }
        } catch (_: Throwable) {}
        return null
    }

    private fun mapCenter(act: Activity): Pair<Double, Double>? {
        try {
            var cls: Class<*>? = act.javaClass
            var depth = 0
            while (cls != null && depth < 6) {
                for (f in cls.declaredFields) {
                    try {
                        f.isAccessible = true
                        val v = f.get(act) ?: continue
                        val n = v.javaClass.name
                        if (v.javaClass.name == "com.amap.api.maps.AMap") {
                            val cam = v.javaClass.getMethod("getCameraPosition").invoke(v) ?: continue
                            val target = cam.javaClass.getField("target").get(cam) ?: continue
                            val la = (target.javaClass.getField("latitude").get(target) as? Number)?.toDouble() ?: 0.0
                            val ln = (target.javaClass.getField("longitude").get(target) as? Number)?.toDouble() ?: 0.0
                            if (Math.abs(la) > 0.0001 || Math.abs(ln) > 0.0001) return la to ln
                        }
                    } catch (_: Throwable) {}
                }
                cls = cls.superclass; depth++
            }
        } catch (_: Throwable) {}
        // 兜底：用最后已知真实位置
        try {
            val lm = act.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
            val l = lm?.getLastKnownLocation(android.location.LocationManager.GPS_PROVIDER)
                ?: lm?.getLastKnownLocation(android.location.LocationManager.NETWORK_PROVIDER)
            if (l != null) return l.latitude to l.longitude
        } catch (_: Throwable) {}
        return null
    }

    private fun doOpenAt(act: Activity, lat: Double, lng: Double) {
        PrefsHolder.setFakeLat(lat); PrefsHolder.setFakeLng(lng)
        dbg(act, "doOpenAt: lat=" + lat + " lng=" + lng)
        PrefsHolder.setFakeEnabled(true)
        ShieldFake.applyFake(lat, lng)
        setBtnState(act, true)
        toast(act, "已设为定位点")
        FnLogger.line("[Map] 设为定位点 " + lat + "," + lng)
    }

    fun toast(c: Context, msg: String) {
        try { Handler(Looper.getMainLooper()).post { Toast.makeText(c, msg, Toast.LENGTH_SHORT).show() } } catch (_: Throwable) {}
    }
}
