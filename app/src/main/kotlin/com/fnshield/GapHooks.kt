package com.fnshield

/**
 * 缺口层（第五轮 verify-e 零参照排查 + 第六轮终审 H-8 收敛后的最终形态）。
 *
 * 只保留"吞了不会卡流程"的出口。曾经挂在这里、现在全部移除的东西与理由：
 *  - jd0.j（佩戴头盔检查结果上传 / 拍照上传回调）：jd0.j 的 a/b/d/f/g 是 static synthetic 转发器，唯一调用方是
 *    jd0/b#call@2307896、jd0/c#call@2307964、jd0/d#call@2308032、jd0/e#call@2308100、jd0/i#call@2308380，
 *    全是 Rx Observable.create 的 OnSubscribe 体。吞掉 = 上传没有终止事件 = 拍照流程永久等待。
 *  - me.ele.hb.hbcamera.upload.x（抓拍图上传，55 方法里 34 个返回 rx.c，含通用 uploadFile）：
 *    改空流会把整条到店/送达拍照上传打死。11-28 两台真机违规统计里"未戴头盔"= 0 次，动它零收益高风险。
 *  - hd0.a#onSpeedingCheck / onSpeedingDetection（相机抓拍超速回调）：与拍照流程共用等待链，同一风险面。
 *  - jd0.a / iv0.c / hbcamera.upload.h 本身是 interface(acc=0x0401 code=0)，ART 上挂不上，本来就不应挂。
 * 底色：违规可以清零，但不能以跑不了单为代价。
 */
object GapHooks {
    fun install() {
        val cl = PrefsHolder.classLoader

        // 骑手端 UT 埋点出口：ex0.a#sendEvent(Ljava/util/Map;)V @1998060，virtual acc=0x0001。
        // EVENTID 19999/19997/2001/2101 等玩手机/分心事件走这里。fire-and-forget，吞掉不影响任何 UI 状态机。
        SmartHook.hookMethod(cl, "ex0.a", "sendEvent", "UT埋点")

        FnLogger.line("缺口层已安装：UT埋点出口（相机抓拍链一律不动）")
    }
}
