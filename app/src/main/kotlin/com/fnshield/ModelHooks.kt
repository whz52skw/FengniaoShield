package com.fnshield

/** 违规判定模型层（对标 location.patch 的 QC/打卡/逆行/安全判定） */
object ModelHooks {
    fun install() {
        val cl = PrefsHolder.classLoader
        // ① 头盔/工服/口罩 QC 判定模型
        SmartHook.hookClass(cl, "me.ele.qc.v3.model.QcJudgeModel", "合规QC判定")
        // ② 打卡检测请求：isBeaconSuccess → true（通过检测）
        // 只保留一个来源：hookClass 会对同类所有 boolean 也写 false，与 hookTrueMethod 的 true 互相打架
        // （终审 F 的 B1：Xposed 逆序 + returnEarly 让后注册的 false 赢，true 从未生效）。这里留 true 一侧。
        SmartHook.hookTrueMethod(cl, "me.ele.hb.ai.punch.DetectRequest", "isBeaconSuccess", "打卡检测-成功")
        // ③ 逆行规则模型（getMonitorPeriod/Rules 数值归零 = 无逆行判定）
        SmartHook.hookClass(cl, "me.ele.hb.ai.hbbehavior.model.RetrogradeRules", "逆行规则")
        // ④ 阿里安全检测结果：isHit → true（表示已命中/通过，阻断安全处置链）
        // 同上：EvalResult 只留 isHit→true，不再叠加整类 false（B1 双钩）。
        SmartHook.hookTrueMethod(cl, "com.alibaba.security.client.smart.core.model.EvalResult", "isHit", "安全检测-命中")
        // ⑤ 地图模型类不再无脑拦截（会导致地图空白）。
        // HBMistLocation 只有 <init>/getLocationChanged()Z/setLocationChanged(Z)V，startsWith("is") 命中 0 个（终审 H-5）；
        // 而且强改 getLocationChanged()=false 会让地图判定"位置没变"而停止刷新，所以整行删除、不再挂。
        FnLogger.line("违规模型层挂载完成")
    }
}
