package com.example.carlauncher.scene

import android.os.SystemClock
import com.example.carlauncher.nav.NavPick

/** One short-lived, reviewable draft. Never dispatch any of its actions during this conversation. */
internal object SceneVoice {
    private const val TTL = 60_000L
    private data class Draft(val event: SceneEvent, val index: Int, val rule: SceneRule, val delete: Boolean = false,
        val removeAction: SceneAction? = null, val revision: Long = SceneAssistant.revision, val at: Long = SystemClock.elapsedRealtime())
    private var draft: Draft? = null
    private var lastSaved: Draft? = null
    private var epoch = -1L
    fun reset() { draft = null; lastSaved = null }
    private fun valid(d: Draft?) = d != null && SceneAssistant.revision == d.revision && SystemClock.elapsedRealtime() - d.at in 0L..TTL

    private fun summary(event: SceneEvent, rule: SceneRule) =
        listOf(event.title, rule.limits(), rule.actions.joinToString("、") { it.title }).filter { it.isNotEmpty() }.joinToString("，")

    private fun review(d: Draft): String {
        draft = d
        val prior = SceneAssistant.all(d.event).getOrNull(d.index)
        val prefix = when {
            d.delete -> "将删除"
            d.removeAction != null -> "移除提醒，保留"
            prior?.enabled == true -> "将替换原规则。"
            else -> "新规则。"
        }
        val confirm = if (d.delete || d.removeAction != null) "确认删除" else "确认保存"
        return prefix + summary(d.event, d.rule) + "。请说“" + confirm + "”或“取消”。"
    }

    private fun stage(proposal: SceneGrammar.Proposal): String {
        val (event, rule) = proposal
        val rules = SceneAssistant.all(event)
        val same = rules.indexOfFirst { it.time == rule.time && it.enabled }
        if (same >= 0 && rules[same] == rule) return "这条自动化已经启用。"
        val index = when {
            same >= 0 -> same
            !rules.first().enabled && rules.first().actions in listOf(event.suggested, emptySet<SceneAction>()) &&
                rules.first().time == SceneTime.ALL && rules.first().copy(restoreTrip = false).limits().isBlank() -> 0
            else -> rules.size
        }
        if (index > SceneSlots.MAX) return "这个场景的时段已满，请先整理规则。"
        if (rules.drop(1).withIndex().any { (i, existing) ->
                i + 1 != index && existing.enabled && existing.time.overlaps(rule.time)
            }) return "和已有时段重叠了，请在场景助手里调整。"
        return review(Draft(event, index, rule))
    }

    private fun active() = SceneEvent.values().flatMap { event ->
        SceneAssistant.all(event).mapIndexedNotNull { i, rule -> if (rule.enabled) Draft(event, i, rule) else null }
    }
    private fun listRules(): String {
        val all = active()
        val learned = SceneTips.saved.map { it.time.label + " 上车时，" + (SceneTips.action(it) ?: "应用不可用") }
        val total = learned.size + all.size
        val summary = (learned + all.take(3).map { summary(it.event, it.rule) }).take(3).joinToString("。")
        val prefix = if (SceneAssistant.isPaused()) "自动执行已暂停。" else ""
        val night = if (SceneAssistant.quietNight) "夜间不续播。" else ""
        return prefix + night + when {
            total == 0 -> "还没有启用场景规则。"
            total > 3 -> "共有${total}条，前三条是$summary。其余可在场景助手查看。"
            else -> "已启用${total}条。$summary。"
        }
    }
    private fun deletion(t: String): String? {
        val target = when (t) {
            "以后不用提醒我回家了", "以后不要提醒我回家", "删除回家提醒", "取消回家提醒" -> SceneAction.HOME_HINT
            "以后不用提醒我去公司了", "以后不要提醒我去公司", "删除去公司提醒", "取消去公司提醒" -> SceneAction.WORK_HINT
            else -> null
        }
        val name = t.removePrefix("删除").removePrefix("取消").removeSuffix("的自动化")
            .removeSuffix("自动化").removeSuffix("场景规则").removeSuffix("场景").removeSuffix("规则")
        val event = SceneEvent.values().find { it.title == name || it.title.removeSuffix("时") == name } ?: when (name) {
            "导航开始", "导航时" -> SceneEvent.NAV_START
            "导航结束" -> SceneEvent.NAV_END
            "蓝牙连接" -> SceneEvent.CONNECT
            "蓝牙断开" -> SceneEvent.DISCONNECT
            "开机" -> SceneEvent.BOOT
            "亮屏" -> SceneEvent.WAKE
            else -> null
        }
        if (target == null && (!(t.startsWith("删除") || t.startsWith("取消")) ||
                !(t.endsWith("自动化") || t.endsWith("规则") || t.endsWith("场景")))) return null
        val matches = active().filter { if (target != null) target in it.rule.actions else event == it.event }
        if (matches.isEmpty()) return "没有找到对应的已启用规则。"
        if (matches.size > 1) return "找到多个时段，请在场景助手里选择要删除的规则。"
        val d = matches.single()
        return if (target != null && d.rule.actions.size > 1)
            review(d.copy(rule = d.rule.copy(actions = d.rule.actions - target), removeAction = target))
        else review(d.copy(delete = true))
    }

    private val cloudPrefix = Regex("^(?:请|帮我)?(?:用|让)(?:AI|ai|人工智能)(?:帮我)?(?:创建|设置|添加)(?:一个)?(?:场景|自动化)")
    fun cloudQuery(raw: String): String? {
        val t = SceneGrammar.clean(raw)
        return if (cloudPrefix.containsMatchIn(t)) cloudPrefix.replaceFirst(t, "") else null
    }
    fun cloudDraft(phrase: String?, account: Long): String {
        reset()
        epoch = account
        val proposed = phrase?.takeIf { it.length <= 90 }?.let { SceneGrammar.parse(it) }
            ?: return "没有得到可验证的规则，未做改动。请直接说上车时间和要执行的动作。"
        return "AI建议。" + stage(proposed)
    }

    fun handle(raw: String, account: Long, picking: Boolean = NavPick.visible): String? {
        if (account != epoch) { reset(); epoch = account }
        val t = SceneGrammar.clean(raw)
        val pending = draft
        val confirm = t in listOf("确认保存", "保存规则", "确认保存规则", "确认删除", "确认删除规则")
        if (pending != null && t in listOf("取消", "取消保存", "取消删除", "算了", "不用了", "不要保存", "取消规则")) {
            reset()
            return "已取消，没有改动。"
        }
        if (confirm) {
            if (picking) {
                reset()
                return if (pending == null) null else "正在选点，草稿已取消。"
            }
            reset()
            if (pending == null || !valid(pending)) return "没有有效的待确认规则，请重新说一遍。"
            val removing = pending.delete || pending.removeAction != null
            if (removing != ("删除" in t)) return "确认内容不一致，已取消。"
            if (pending.delete) SceneAssistant.remove(pending.event, pending.index)
            else SceneAssistant.save(pending.event, pending.rule, pending.index)
            if (!removing) lastSaved = pending.copy(revision = SceneAssistant.revision, at = SystemClock.elapsedRealtime())
            return (if (removing) "已删除。" else "已保存，下次满足条件时生效。") +
                if (SceneAssistant.isPaused()) "目前自动执行已暂停。" else ""
        }
        if (pending != null && t in listOf("确认", "好的", "是", "是的", "可以", "对") && !picking)
            return if (valid(pending)) review(pending) else "草稿已过期。"
        if (t.contains("改成") || t.contains("改为")) {
            val base = pending ?: lastSaved
            if (base != null && (t.contains("刚才") || t.contains("时间") || t.startsWith("改"))) {
                reset()
                if (!valid(base) || base.delete || base.removeAction != null) return "草稿已失效，请重新创建。"
                val new = SceneGrammar.adjust(t, base.rule) ?: return "没有识别新的时段或延时，请重新创建。"
                if (SceneAssistant.variants(base.event).withIndex().any { (i, other) ->
                        i + 1 != base.index && other.enabled && other.time.overlaps(new.time)
                    }) return "与已有时段重叠，未修改。"
                return review(Draft(base.event, base.index, new))
            }
        }
        reset()
        val shortcut = SceneGoal.values().find { t == "开启" + it.voice || t == "关闭" + it.voice }
        if (shortcut != null) {
            if (picking) return "请先完成或取消选点，再调整场景。"
            return SceneAssistant.setGoal(shortcut, t.startsWith("开启"))
        }
        when (t) {
            "关闭场景提示", "开启场景提示" -> {
                val on = t.startsWith("开启")
                SceneTips.allow(on)
                return if (on) "已开启场景提示。" else "已关闭场景提示，已设置的功能照常执行。"
            }
            "采纳上车建议", "接受上车建议", "采纳场景建议", "忽略上车建议", "忽略这条场景建议", "忽略场景建议" -> {
                if (picking) return "请先完成或取消选点。"
                val offer = SceneTips.voiceOffer() ?: return "没有刚刚展示的上车建议，可以在场景助手里查看。"
                if (!t.startsWith("忽略")) return SceneTips.adopt(offer)
                SceneTips.ignore(offer)
                return "以后不再推荐这一项。"
            }
            "关闭上车学习", "停止学习上车习惯" -> {
                SceneTips.learn(false)
                return "已停止学习，已经采纳的习惯仍会执行。"
            }
            "我现在有哪些自动化", "有哪些自动化", "我有哪些自动化", "查看自动化", "查看场景规则", "我有哪些场景", "场景助手有哪些规则" -> return listRules()
            "今天先不要执行", "今天不要执行", "今天暂停自动化", "今天先暂停自动化", "今天暂停场景助手" -> {
                if (SceneAssistant.paused) return "自动执行已长期暂停。"
                SceneAssistant.skipToday()
                return "今天暂停自动执行和学习，明天恢复。"
            }
            "暂停自动化", "暂停场景助手", "恢复自动化", "恢复场景助手" -> {
                val pause = t.startsWith("暂停")
                SceneAssistant.pauseAutomation(pause)
                return if (pause) "已暂停自动执行和学习。" else "已恢复自动执行。"
            }
            "以后晚上不要主动播放音乐", "晚上不要自动播放音乐", "以后晚上不要自动播放音乐", "夜间不要自动续播",
            "取消夜间不续播", "晚上允许自动播放音乐" -> {
                val quiet = "不要" in t
                SceneAssistant.night(quiet)
                return if (quiet) "已设置，傍晚六点到次日早上六点，场景助手不再主动续播。" else "已取消夜间续播限制。"
            }
            "采纳通勤建议", "接受通勤建议", "忽略通勤建议" -> {
                val offer = SceneHabits.offered?.takeIf { SceneHabits.mode == Learning.SUGGEST && it.time.includes(java.time.LocalDateTime.now()) }
                    ?: return "当前没有通勤建议。"
                if (t.startsWith("忽略")) { SceneHabits.ignore(offer); return "已忽略这条建议。" }
                return SceneAssistant.adopt(offer)
            }
        }
        deletion(t)?.let { return it }
        if (SceneGrammar.ignitionRequest(t))
            return "目前没有点火或挡位信号，熄火断电后无法执行。可以设置下次上车时的动作。"
        if (!SceneGrammar.candidate(t)) return null
        if (picking) return "请先完成或取消选点，再设置场景。"
        val proposal = SceneGrammar.parse(t)
        return if (proposal != null) stage(proposal)
            else "还不能确定这条规则，没有执行。可以说“每天早上上车播放音乐”，或说“用AI创建场景”再描述需求。"
    }
}
