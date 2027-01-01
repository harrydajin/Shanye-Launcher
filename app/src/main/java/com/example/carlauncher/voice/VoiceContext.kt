package com.example.carlauncher.voice

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import com.example.carlauncher.data.MediaRepo
import com.example.carlauncher.nav.GeoLookup
import com.example.carlauncher.nav.NavPick
import com.example.carlauncher.nav.NavStateRepo
import com.example.carlauncher.net.AppEndpoints
import kotlin.math.roundToInt

/** Session state belongs to the car, not to a shared relay or a cloud account. */
internal object VoiceContext {
    private val conversation = Conversation(SystemClock::elapsedRealtime)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("voice_dialog", Context.MODE_PRIVATE)
    private fun enabled(ctx: Context) = prefs(ctx).getBoolean("remember", true)
    fun clear() = conversation.clear()

    fun control(ctx: Context, command: FollowUp.Control): VoiceIntent.Reply {
        val edit = prefs(ctx).edit()
        val said = when (command) {
            FollowUp.Control.RESET -> { clear(); "已清空这段对话" }
            FollowUp.Control.DISABLE -> { clear(); edit.putBoolean("remember", false); "已关闭对话记忆" }
            FollowUp.Control.ENABLE -> { edit.putBoolean("remember", true); "已开启对话记忆" }
            FollowUp.Control.BRIEF -> { edit.putString("style","brief"); "以后我会简短回答" }
            FollowUp.Control.DETAILED -> { edit.putString("style","detailed"); "以后我会讲得详细一些" }
            FollowUp.Control.DEFAULT -> { edit.remove("style"); "已恢复默认回答风格" }
            FollowUp.Control.FORGET_ALL -> { clear(); edit.remove("style"); "已清空对话和回答偏好" }
        }
        edit.apply()
        return VoiceIntent.Reply(said, "ok", speakText = said)
    }

    fun history(ctx: Context): List<Conversation.Turn> =
        if (enabled(ctx)) conversation.recent(AppEndpoints.authEpoch) else emptyList()

    fun remember(ctx: Context, epoch: Long, text: String, reply: VoiceIntent.Reply,
                 cloud: Boolean, places: List<String>) {
        if (epoch != AppEndpoints.authEpoch || !enabled(ctx) || FollowUp.control(text) != null) return
        if (reply.endSession) { clear(); return }
        if (!cloud && (reply.say in setOf("query_fail","service_unavailable","unsupported","reply_fail","wake","no_speech") ||
            "歌词" in text || "验证码" in text || VoiceIntentRules.vehicleQueryKind(text) != null)) return
        if (reply.say == "reply_fail" && reply.speakText == null) return
        conversation.add(epoch, text, reply.text, places)
    }

    fun body(ctx: Context, text: String, turns: List<Conversation.Turn>): ByteArray {
        val state = mutableMapOf<String, Any>()
        val t = FollowUp.clean(text)
        fun wants(vararg words: String) = words.any { it in t }
        if (enabled(ctx)) {
            if (wants("音乐","听的","播放","歌","唱","专辑","这首","这曲","艺人","乐队","作曲","作词")) {
                val song = MediaRepo.state.value
                if (song.available && song.title.isNotBlank())
                    state["media"] = Conversation.clean(listOf(song.title, song.artist).filter { it.isNotBlank() }.joinToString(" · "), 120)
            }
            if (wants("音量","声音","静音","响度"))
                VoiceVolume.confirmedPercent()?.let { state["volume"] = it }
            if (wants("导航","路线","终点","目的地","还有多","到达","车程","开多久")) {
                val nav = NavStateRepo.state.value
                if (nav.active) state["route"] = Conversation.clean(VoiceQueryFormat.navSpeech(nav), 120)
            }
            if (NavPick.visible && (FollowUp.question(t) || wants("这个","那里","这里","地点","附近","那里","那家","第","候选","选的","这家","景点"))) {
                val names = NavPick.items.take(5).map { Conversation.clean(it.name, 60) }.filter { it.isNotBlank() }
                if (names.isNotEmpty()) state["choices"] = names
                NavPick.focusedItem?.let { state["selected"] = Conversation.clean(it.name, 120) }
            }
        }
        return Conversation.payload(text.trim(), turns, state, prefs(ctx).getString("style", null))
    }

    /** Immutable snapshot before leaving the main thread. Never send device coordinates to AI. */
    data class DistanceQuery(val names: List<String>, val hits: List<GeoLookup.Hit>, val farthest: Boolean)
    fun distanceQuery(text: String, history: List<Conversation.Turn>): DistanceQuery? {
        val normalized = FollowUp.clean(text)
        val inList = NavPick.visible && !NavPick.loading && !NavPick.showingRoute
        val follow = inList && NavPick.distanceTopic.take(normalized, SystemClock.elapsedRealtime())
        if (!follow && (!FollowUp.distanceQuestion(text) || VoiceIntentRules.isNavQuery(text) ||
                !FollowUp.distanceReference(normalized))) return null
        val items = if (NavPick.visible) NavPick.items else emptyList()
        val names = if (NavPick.visible) items.map { it.name } else history.lastOrNull()?.places.orEmpty()
        if (names.isEmpty()) return null
        val index = FollowUp.ordinal(text) ?: when {
            "最后一个" in text -> names.lastIndex
            "哪" in text || "最近" in text -> null
            NavPick.focusedItem != null -> NavPick.focusedIndex
            names.size > 1 -> -1
            else -> 0
        }
        if (NavPick.visible && index != null && index in items.indices && index != NavPick.focusedIndex && !NavPick.showingRoute)
            NavPick.preselect(index)
        val relevant = if (index != null) listOfNotNull(names.getOrNull(index)) else names
        if (inList && relevant.isNotEmpty()) NavPick.distanceTopic.mark(SystemClock.elapsedRealtime())
        return DistanceQuery(relevant, if (index != null) listOfNotNull(items.getOrNull(index)) else items,
            "远" in text && "多远" !in text)
    }

    /** Use fresh fixes only. Android and map POIs may use different datums, so do
     * not claim street-level precision or rank destinations with close distances. */
    fun compare(ctx: Context, query: DistanceQuery, current: () -> Boolean): Pair<String,List<String>> {
        fun unknown(s: String) = s to emptyList<String>()
        if (query.names.isEmpty()) return unknown("你想问哪个地点的距离？")
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
            ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED) return unknown("请先授权定位，才能比较距离。")
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val fix = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) in 0L..120_000_000_000L &&
                it.hasAccuracy() && it.accuracy <= 300f && (it.latitude != 0.0 || it.longitude != 0.0) }
            .maxByOrNull { it.elapsedRealtimeNanos } ?: return unknown("暂时没有可靠定位，无法判断距离。")
        val hits = query.hits.ifEmpty {
            query.names.map { name ->
                if (!current()) return unknown("查询已取消")
                val results = GeoLookup.lookupList(name, limit = 3).hits
                results.singleOrNull { it.name == name } ?: results.singleOrNull()?.takeIf { name in it.name }
                ?: return unknown("没有唯一匹配到$name，请说一下具体地点。")
            }
        }
        val distances = hits.map { hit ->
            if (hit.lat !in -90.0..90.0 || hit.lon !in -180.0..180.0 || (hit.lat == 0.0 && hit.lon == 0.0))
                return unknown("缺少可靠的地点坐标，暂时无法判断距离。")
            val out = FloatArray(1)
            Location.distanceBetween(fix.latitude, fix.longitude, hit.lat, hit.lon, out)
            hit.name to out[0]
        }.sortedBy { it.second }.let { if (query.farthest) it.reversed() else it }
        val (name, meters) = distances.first()
        if (distances.size > 1 && kotlin.math.abs(distances[1].second - meters) < 2000f)
            return unknown("这几个地点的直线距离比较接近，建议查看地图路线。")
        val label = when { distances.size == 1 -> ""; query.farthest -> "较远，"; else -> "较近，" }
        val distance = if (meters < 2000) "就在附近，具体距离请看地图" else "直线距离约" + (meters / 1000f).roundToInt() + "公里"
        return Conversation.clean(name, 60) + label + distance to listOf(name)
    }
}
