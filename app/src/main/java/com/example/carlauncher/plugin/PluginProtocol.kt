package com.example.carlauncher.plugin

/**
 * 桌面插件协议（当前 v2，向后兼容 v1 数据型组件）。
 *
 * 设计取舍：插件**不往桌面里塞 UI**，只声明"我有哪些卡"并推送数据，卡片由桌面
 * 用自己的设计体系画。这样主题、字号、日夜色板永远统一，插件也不用跟着桌面改版；
 * 反过来插件崩了/卸了，桌面只是少一张卡，不会被一块外来 View 拖死。
 *
 * 三个动作（全部是显式广播，插件侧只认自己包名）：
 *
 * ```
 * 桌面 → 插件  ACTION_QUERY   插件收到后应回一条 register（或在启动时主动发）
 * 插件 → 桌面  ACTION_PLUGIN  op=register  带 manifest（我有哪些卡）
 * 插件 → 桌面  ACTION_PLUGIN  op=update    带 card（某张卡现在的数据）
 * 插件 → 桌面  ACTION_PLUGIN  op=bye       插件要退出/停用了，把卡撤掉
 * 插件 → 桌面  ACTION_CLICK  用户点了某张卡（桌面发给插件，插件自己决定干什么）
 * ```
 *
 * v2 新增（全部可选，v1 插件零改动可用）：
 * - manifest 的 card 可声明 `buttons: [{id,label}]`（最多 3 个），灵动岛组件页会渲染成按钮；
 * - card 数据可带 `badge`（紧凑徽标，≤ 8 字）、`progress`（0..1 进度）、`link`（深链 URI）；
 * - ACTION_CLICK 附带 `action`（按钮 id，缺省是整卡点击）与 `uri`（深链目标）；
 *   没有按钮、插件的 v1 接收器只读 `card_id`，多出的 extra 会被自动忽略。
 *
 * 发现方式：插件在 manifest 里给接收器声明 [ACTION_QUERY] 的 intent-filter，
 * 桌面用 PackageManager.queryBroadcastReceivers 找到所有声明者，再逐个发 QUERY。
 * 桌面侧 <queries> 已声明这条 action，否则 Android 11+ 看不到插件包。
 *
 * 约束（宿主会校验，超了直接丢）：
 * - manifest ≤ 16 KB，单条 card 数据 ≤ 8 KB，卡片最多 8 张/插件
 * - id 只允许 `[A-Za-z0-9_.-]{1,32}`：它会进布局 key（`plugin:<pkg>/<id>`），
 *   不能带 `; | ,` 这些布局串的分隔符
 * - 图标 PNG ≤ 48 KB，单色最佳（桌面不强制 tint）
 */
object PluginProtocol {

    /** v3：收起态常驻位 pinned + 清单声明 settings 自动表单；旧 v1/v2 插件零改动兼容 */
    const val PROTOCOL_VERSION = 3

    /** 插件 → 桌面：注册 / 数据 / 注销 */
    const val ACTION_PLUGIN = "com.example.carlauncher.PLUGIN"

    /** 桌面 → 插件：把你的清单再报一遍（插件接收器必须声明这个 action 才会被发现） */
    const val ACTION_QUERY = "com.example.carlauncher.PLUGIN_QUERY"

    /** 桌面 → 插件：用户点了卡片 / 卡片上的按钮 / 卡片深链 */
    const val ACTION_CLICK = "com.example.carlauncher.PLUGIN_CLICK"

    /** 桌面 → 支持开机自启且已开启的插件：开机/桌面恢复时唤醒自己 */
    const val ACTION_BOOT = "com.example.carlauncher.PLUGIN_BOOT"

    /** 桌面 → 插件：同步插件管理页里的配置（当前支持 key=autostart） */
    const val ACTION_CONFIG = "com.example.carlauncher.PLUGIN_CONFIG"

    /** 插件 → 桌面：插件自己的开关变化（同步回插件管理页） */
    const val ACTION_SETTING = "com.example.carlauncher.PLUGIN_SETTING"

    const val EXTRA_KEY = "key"
    const val EXTRA_VALUE = "value"
    const val KEY_AUTOSTART = "autostart"

    const val OP_REGISTER = "register"
    const val OP_UPDATE = "update"
    const val OP_BYE = "bye"

    const val EXTRA_OP = "op"
    const val EXTRA_PKG = "pkg"
    const val EXTRA_MANIFEST = "manifest"
    const val EXTRA_CARD = "card"
    const val EXTRA_CARD_ID = "card_id"
    /** v2：按钮 id；缺省表示整卡点击 */
    const val EXTRA_ACTION = "action"
    /** v2：深链 URI（来自卡片数据的 link 字段） */
    const val EXTRA_URI = "uri"

    const val MIN_PROTOCOL_VERSION = 1

    const val MAX_MANIFEST_BYTES = 16 * 1024
    const val MAX_CARD_BYTES = 8 * 1024
    const val MAX_CARDS_PER_PLUGIN = 8
    const val MAX_SETTINGS_PER_PLUGIN = 8
    const val MAX_BUTTONS_PER_CARD = 3
    const val MAX_ICON_BYTES = 48 * 1024
    const val MAX_BADGE_CHARS = 8
    const val MAX_LINK_CHARS = 256
    const val MAX_PINNED_CHARS = 20

    /** 布局 key 前缀：完整形式 `plugin:<pkg>/<id>` */
    const val KEY_PREFIX = "plugin:"

    fun keyOf(pkg: String, id: String): String = "$KEY_PREFIX$pkg/$id"

    fun isPluginKey(key: String): Boolean = key.startsWith(KEY_PREFIX)

    // 这些键仍承载顶栏、灵动岛和插件心跳。页面布局不能再把它们当作可放置的卡片。
    private val statusOnly = setOf(
        keyOf("com.example.carlauncher", "uptime"),
        keyOf("com.example.carlauncher", "memory"),
        keyOf("com.example.carlauncher.traffic", "traffic"),
        keyOf("com.shanoye.voice", "status"),
        keyOf("com.shanoye.island", "island"),
        keyOf("com.shanoye.island", "status") // 旧版灵动岛
    )

    fun isStatusOnly(key: String): Boolean = key in statusOnly

    fun isPageCard(key: String): Boolean = isPluginKey(key) && !isStatusOnly(key)

    /** `plugin:pkg/id` → (pkg, id)；格式不对返回 null */
    fun parseKey(key: String): Pair<String, String>? {
        if (!isPluginKey(key)) return null
        val body = key.removePrefix(KEY_PREFIX)
        val slash = body.indexOf('/')
        if (slash <= 0 || slash == body.lastIndex) return null
        if (body.indexOf('/', slash + 1) >= 0) return null
        return body.substring(0, slash) to body.substring(slash + 1)
    }
}