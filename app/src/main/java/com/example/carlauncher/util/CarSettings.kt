package com.example.carlauncher.util

import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * 打开系统设置页。
 *
 * 默认按设备能力探测结果依次尝试：已安装的厂商车机设置 → AOSP 设置首页 →
 * 标准 ACTION_SETTINGS。厂商候选只在该包真实存在时才进入列表，不再把某一台
 * 车机的私有组件写死在核心流程里；任意一步失败都会继续回退。
 */
object CarSettings {

    /** @return 是否真的拉起了一个设置页 */
    fun open(ctx: Context): Boolean {
        for (target in DeviceProfile.settingsTargets(ctx)) {
            val ok = runCatching {
                ctx.startActivity(
                    Intent().setComponent(target.component)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.isSuccess
            if (ok) return true
        }
        return runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
    }
}