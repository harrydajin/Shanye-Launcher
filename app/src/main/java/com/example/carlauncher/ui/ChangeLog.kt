package com.example.carlauncher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.carlauncher.BuildConfig
import com.example.carlauncher.net.CommunityReleases
import com.example.carlauncher.net.Updater
import com.example.carlauncher.theme.LocalTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Plain text only. Release copy is not HTML and cannot launch links or actions in the car. */
internal object ChangeLog {
    data class Line(val text: String, val title: String = "", val heading: Boolean = false)
    private val file = Regex("""release-v([0-9]{1,8}(?:\.[0-9]{1,8}){2})\.md""")
    private val link = Regex("""!?\[([^\]]*)\]\([^)]*\)""")
    fun versions(names: List<String>, current: String): List<String> {
        val older = names.mapNotNull { file.matchEntire(it)?.groupValues?.get(1) }
            .distinct().filter { CommunityReleases.newer(current, it) }
            .sortedWith(compareByDescending<String> { it.substringBefore('.').toInt() }
                .thenByDescending { it.substringAfter('.').substringBefore('.').toInt() }
                .thenByDescending { it.substringAfterLast('.').toInt() })
        return listOf(current) + older
    }
    // 兼容早期加粗标题和后来的纯文字发布说明。带标题时以标题为准。
    fun forTool(markdown: String, topic: String): List<Line> {
        val keywords = when (topic) {
            "语音" -> listOf("语音", "Sherpa", "Vosk", "唤醒", "Voice-update-")
            "壁纸" -> listOf("壁纸", ".mpkg", "场景渲染")
            "车况" -> listOf("车况", "OBD")
            else -> listOf(topic)
        }
        return lines(markdown).filter { entry ->
            !entry.heading && keywords.any { it in entry.title.ifBlank { entry.text } }
        }.map { if (it.title.isBlank()) it.copy(title = topic) else it }
    }

    fun lines(markdown: String): List<Line> = markdown.take(16000).lineSequence().mapNotNull { raw ->
        val s = raw.filter { !it.isISOControl() && it !in '\u202a'..'\u202e' }.trim()
        if (s.isBlank() || s.startsWith("[下载安装]") || s.startsWith("![") ||
            s.startsWith("## 山野桌面 ") || s == "---") return@mapNotNull null
        val heading = s.startsWith('#')
        val body = link.replace(s.trimStart('#').trim().removePrefix("- ").removePrefix("* "), "$1")
        val title = if (body.startsWith("**")) body.drop(2).substringBefore("**", "") else ""
        val text = (if (title.isNotBlank()) body.drop(title.length + 4) else body)
            .replace("**", "").replace("`", "").trim().take(600)
        if (title.isBlank() && text.isBlank()) null else Line(text, title.take(90), heading)
    }.take(80).toList()
}

@Composable
internal fun ChangeLogSetting(available: Updater.Info?) {
    val current = BuildConfig.VERSION_NAME
    var open by remember { mutableStateOf(false) }
    val next = available?.takeIf { it.versionName.isNotBlank() }
    SettingRow("更新日志", when {
        next == null -> "当前版本 $current · 查看本次和历史版本的变化，离线可用"
        next.source.isBlank() -> "发现 ${next.versionName} · 点此联网查看新版本说明，当前版本 $current"
        else -> "发现 ${next.versionName} · 先看新版本说明，当前版本 $current"
    }, "查看", next != null) { open = true }
    if (open) ChangeLogDialog(current, next) { open = false }
}

@Composable
private fun ChangeLogDialog(current: String, next: Updater.Info?, dismiss: () -> Unit) {
    val assets = LocalContext.current.assets
    val t = LocalTokens.current
    val versions by produceState(listOf(current), current) {
        value = withContext(Dispatchers.IO) {
            val names = runCatching { assets.list("release-notes")?.toList() }.getOrNull().orEmpty()
            ChangeLog.versions(names, current)
        }
    }
    // A server can reuse the same versionName with a higher build number. Keep that tab separate.
    var selected by remember(next) { mutableStateOf(if (next == null) current else "") }
    val preview = selected.isEmpty() && next != null
    var retry by remember { mutableIntStateOf(0) }
    var remoteCopy by remember(next) { mutableStateOf<String?>(null) }
    val listState = key(selected) { rememberLazyListState() }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.widthIn(max = 840.dp).fillMaxWidth(.91f).fillMaxHeight(.86f)
            .clip(RoundedCornerShape(24.dp)).background(t.surface.copy(alpha = 1f)).padding(horizontal = 24.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text("更新日志", Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                    color = t.textPrimary, fontSize = 23.sp)
                if (listState.canScrollForward) Text("向上滑动查看更多", Modifier.padding(end = 12.dp),
                    color = t.textSecondary, fontSize = 13.sp)
                TextButton(onClick = dismiss) { Text("关闭", color = t.accent, fontSize = 16.sp) }
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (v in (if (next != null) listOf("") + versions else versions)) {
                    val active = v == selected
                    Text(when (v) {
                        "" -> "新版本  ${next?.versionName.orEmpty().take(32)}"
                        current -> "当前  $current"
                        else -> v
                    }, modifier = Modifier.clip(RoundedCornerShape(14.dp))
                        .background(if (active) t.accent else t.textSecondary.copy(alpha = .09f))
                        .clickable(role = Role.Tab) { selected = v }
                        .padding(horizontal = 17.dp, vertical = 12.dp),
                        fontSize = 16.sp, color = if (active) t.onAccent else t.textSecondary,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                }
            }
            Spacer(Modifier.height(8.dp))
            key(selected, retry, next) {
                var entries by remember { mutableStateOf<List<ChangeLog.Line>?>(null) }
                var failed by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    val saved = remoteCopy
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            when {
                                !preview -> assets.open("release-notes/release-v$selected.md")
                                    .bufferedReader().use { it.readText() }
                                next == null -> ""
                                next.source.isNotBlank() -> next.note
                                else -> saved ?: CommunityReleases.releaseNotes(next.versionName)
                            }
                        }
                    }
                    failed = result.isFailure
                    if (preview) remoteCopy = result.getOrNull()
                    entries = ChangeLog.lines(result.getOrNull().orEmpty())
                }
                val rows = entries
                when {
                    rows == null -> Text("正在读取更新日志…", Modifier.padding(top = 20.dp), color = t.textSecondary)
                    rows.isEmpty() -> {
                        Text(when {
                            failed && preview -> "暂时无法读取公开更新日志，可切换到当前版本或稍后重试。"
                            preview -> "发布者未填写新版本说明。"
                            else -> "此版本没有内置更新日志。"
                        }, Modifier.padding(top = 20.dp), color = t.textSecondary, fontSize = 16.sp)
                        if (failed && preview) TextButton(onClick = { retry++ }) { Text("重新读取", color = t.accent) }
                    }
                    else -> LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState, contentPadding = PaddingValues(bottom = 20.dp)) {
                        items(rows) { line ->
                            if (line.heading) {
                                Text(line.title + line.text, Modifier.padding(top = 13.dp, bottom = 5.dp),
                                    color = t.accent, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                            } else Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                                Box(Modifier.padding(top = 9.dp).size(6.dp)
                                    .background(t.accent, RoundedCornerShape(3.dp)))
                                Spacer(Modifier.width(12.dp))
                                Text(buildAnnotatedString {
                                    if (line.title.isNotBlank()) {
                                        withStyle(SpanStyle(color = t.textPrimary, fontWeight = FontWeight.SemiBold)) {
                                            append(line.title)
                                        }
                                        append("　")
                                    }
                                    append(line.text)
                                }, color = t.textSecondary, fontSize = 16.sp, lineHeight = 25.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
