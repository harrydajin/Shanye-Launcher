package com.example.carlauncher.ui

/** 保持外部跳转所使用的分类编号不变，常用页只提供导航。 */
internal object SettingsIndex {
    const val COMMON = 7
    data class Entry(val tab: Int, val sub: Int, val name: String, val detail: String, val terms: String = "")
    private val entries = listOf(
        Entry(1, 0, "桌面布局", "图标、字号和卡片位置", "字体 大小 版式 编辑"),
        Entry(2, 0, "壁纸管理", "日间、夜间和动态壁纸", "背景 图片 照片 视频"),
        Entry(4, 1, "语音助手", "唤醒词和开机启动", "小野 语音识别 回声消除"),
        Entry(3, 2, "音乐卡片", "音乐应用和播放方式", "音源 封面 唱臂"),
        Entry(3, 1, "导航卡片", "地图和导航显示", "高德 百度"),
        Entry(2, 1, "桌面主题", "配色和外观样式", "颜色 导入 深色"),
        Entry(4, 3, "场景助手", "上车习惯、通勤提醒、自动化", "开机 亮屏 蓝牙 导航 联动 自动化 续播 暂停 手机连接 断连 触发 休眠 息屏 延时 执行条件 执行记录 车辆感知 上车 通勤 智能推荐 习惯学习 场景 语音规则"),
        Entry(1, 1, "底栏", "常用应用和快捷操作", "dock 底部"),
        Entry(1, 2, "顶栏", "状态图标和性能数据", "cpu 内存 gpu ram 运行中"),
        Entry(5, 0, "山野工具", "灵动岛、语音、壁纸和车况桥", "安装 更新 语音 车况 OBD ELM327 BLE"),
        Entry(0, 0, "云端服务", "服务地址、连接测试和访问权限", "登录 账号 云端 账户 额度 api key ai 注销"),
        Entry(3, 0, "应用容器", "检查权限、添加首页容器和选择应用", "分屏 虚拟屏幕 Root 授权 开启 诊断"),
        Entry(3, 0, "容器补丁", "内置安装、启用检查和软件下载", "容器系统注入 PaneHook LSPosed Magisk 模块 框架 安装 权限 下载 Root"),
        Entry(2, 2, "歌词", "在线补全、字号和时间轴", "在线歌词 歌词联网 授权"),
        Entry(2, 3, "屏幕", "显示与亮度", "夜间"),
        Entry(4, 0, "系统", "默认桌面和通知使用权", "车机 网络 权限"),
        Entry(4, 2, "插件", "插件管理", "插件 刷新 管理"),
        Entry(6, 0, "本机信息", "设备信息、版本和字体", "root 关于桌面 MiSans"),
        Entry(6, 0, "山野官网", "在浏览器打开或手机扫码", "官方网站 网址 地址 官网二维码"),
        Entry(6, 0, "版本下载", "手机扫码获取完整包", "安装包 下载中心 CNB 扫码下载"),
        Entry(6, 0, "GitHub", "项目主页与源代码", "仓库 源码 地址"),
        Entry(6, 0, "问题反馈", "查看反馈模板和脱敏诊断信息", "Issues 故障 报错 提交问题"),
        Entry(6, 0, "开源许可", "查看 Apache 许可", "协议 License"),
        Entry(1, 2, "顶栏不透明度", "调整状态栏背景", "顶栏透明度 顶部透明度 状态栏透明度"),
        Entry(1, 1, "底栏不透明度", "调整底栏背景", "底栏透明度 底部透明度 Dock透明度"),
        Entry(1, 0, "应用图标", "图标大小与每行数量", "图标尺寸 图标档位 图标大小 应用图标大小"),
        Entry(1, 0, "天气联网", "天气授权、位置和常驻城市", "定位权限 IP定位 天气预报 城市定位"),
        Entry(6, 2, "新版本提醒", "自动检查桌面和工具更新", "更新通知 更新提醒 版本提醒"),
        Entry(4, 1, "离线语音模型", "打开山野语音的模型管理", "离线模型 Sherpa Vosk 语音包 模型下载"),
        Entry(4, 1, "语音唤醒", "打开山野语音的唤醒设置", "唤醒词 你好小野 唤醒设置"),
        Entry(COMMON, 0, "首次设置与权限", "选择默认应用、安装工具和授权", "新手引导 配置向导"),
        Entry(COMMON, 0, "语音麦克风", "语音录音权限", "话筒 麦克风权限"),
        Entry(COMMON, 0, "山野桌面悬浮窗", "允许语音选点面板显示", "桌面悬浮窗权限 浮窗"),
        Entry(COMMON, 0, "灵动岛悬浮窗", "允许显示在其他应用上层", "灵动岛悬浮窗权限 浮窗"),
        Entry(COMMON, 0, "导航应用", "设置默认地图", "默认导航 高德地图 百度地图 导航软件"),
        Entry(4, 0, "默认桌面", "选择主屏幕应用", "主屏应用 更换桌面"),
        Entry(6, 1, "设备适配", "车机兼容性"),
        Entry(6, 1, "边缘滑动分屏", "左右边缘内滑分屏，滑动中间竖条调整比例或恢复全屏", "手势 横滑 多窗口 全屏 悬浮窗 无障碍 免Root 系统分屏"),
        Entry(6, 2, "更新", "桌面版本、更新日志和更新渠道", "升级 检查 版本历史 新功能 更新内容"),
        Entry(6, 2, "版本回退", "恢复上一个桌面版本", "撤销更新 退回上一版 降级 稳定版"),
        Entry(6, 3, "配置管理", "备份、导入和恢复", "导出 重置 回滚"),
        Entry(1, 0, "此壁纸显示桌面时钟", "仅在山野动态壁纸使用中可调", "双时钟 隐藏时间"),
        Entry(1, 0, "极简桌面", "轻点空白处显示或隐藏卡片", "隐藏卡片"),
        Entry(1, 0, "编辑页面布局", "移动、缩放或移除桌面组件", "时钟"),
        Entry(4, 1, "开机自动启动", "桌面启动或亮屏时自动开启唤醒", "语音 开机 自启 自启动 开机自启 开机启动 语音自启动"),
        Entry(3, 2, "音乐应用", "选择默认的播放器", "默认音源")
    )

    fun find(query: String): List<Entry> {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return entries.take(8)
        return entries.filter { entry ->
            val text = listOf(entry.name, entry.detail, entry.terms).joinToString(" ")
            words.all { text.contains(it, ignoreCase = true) }
        }.sortedByDescending {
            when {
                it.name.equals(query.trim(), true) -> 3
                it.name.contains(query.trim(), true) -> 2
                it.terms.contains(query.trim(), true) -> 1
                else -> 0
            }
        }
    }
}
