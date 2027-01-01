package com.example.carlauncher.ui

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.carlauncher.net.AccountAutoLogin
import com.example.carlauncher.net.AccountClient
import com.example.carlauncher.net.AccountProfile
import com.example.carlauncher.net.AccountResult
import com.example.carlauncher.net.AppEndpoints
import com.example.carlauncher.net.AutoLoginResult
import com.example.carlauncher.net.PasswordLoginResult
import com.example.carlauncher.net.QrLoginSession
import com.example.carlauncher.net.QrPollResult
import com.example.carlauncher.net.QrStartResult
import com.example.carlauncher.net.ServiceConfigRules
import com.example.carlauncher.net.ServiceMode
import com.example.carlauncher.net.ServiceProbe
import com.example.carlauncher.net.ServiceSecretStore
import com.example.carlauncher.net.ToolInstaller
import com.example.carlauncher.net.Updater
import com.example.carlauncher.theme.LocalTokens
import com.example.carlauncher.theme.themeShapes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「设置 → 云端服务」：账号密码 / 手机扫码登录。
 *
 * 云端语音、内容资源、地理查询、自建更新与工具统一跟随账号登录会话授权；
 * 退出登录会撤销服务端会话并清除本机令牌，不保留任何内置凭证。
 * 自建服务放在下方配置区域，只显示用户自己填写的地址。
 */
@Composable
fun AccountCenterSection() {
    val ctx = LocalContext.current
    val t = LocalTokens.current
    val scope = rememberCoroutineScope()

    var revision by remember { mutableIntStateOf(0) }
    var verifyTick by remember { mutableIntStateOf(0) }
    var verifying by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf<AccountProfile?>(null) }
    var verifyMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var loggingIn by remember { mutableStateOf(false) }
    var tokenDraft by remember { mutableStateOf("") }
    var usernameDraft by remember {
        mutableStateOf(ServiceSecretStore.readRememberedUsername(ctx))
    }
    var passwordDraft by remember {
        mutableStateOf(ServiceSecretStore.readRememberedPassword(ctx))
    }
    var rememberPassword by remember {
        mutableStateOf(ServiceSecretStore.hasRememberedPassword(ctx))
    }
    var loginMethod by remember(revision) { mutableStateOf("password") }
    var autoLoginChecked by remember { mutableStateOf(false) }
    var probeBusy by remember { mutableStateOf(false) }
    var probeResult by remember { mutableStateOf<String?>(null) }
    var qrSession by remember { mutableStateOf<QrLoginSession?>(null) }
    var qrAutoStarted by remember { mutableStateOf(false) }
    var qrStarting by remember { mutableStateOf(false) }
    var qrMessage by remember { mutableStateOf<String?>(null) }
    var qrRemaining by remember { mutableIntStateOf(0) }

    val prefs = remember(revision) { AppEndpoints.serviceSettings(ctx) }
    val mode = prefs.mode
    var showAdvanced by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(mode != ServiceMode.CUSTOM) }
    var connecting by remember { mutableStateOf(false) }
    var connectError by remember { mutableStateOf<String?>(null) }
    var quickDraft by remember(revision) { mutableStateOf(prefs.customVoiceBase.ifBlank { prefs.customContentBase }) }
    var checkedAccess by remember { mutableStateOf<Pair<String, ServiceProbe.Access>?>(null) }
    val hasRuntime = remember(revision) { AppEndpoints.hasRuntimeAccountToken(ctx) }
    val hasCredential = remember(revision) { AppEndpoints.hasAccountCredential(ctx) }
    val loginBase = remember(revision, mode) { AccountClient.loginBase(ctx) }
    var access by remember(revision, loginBase) { mutableStateOf<ServiceProbe.Access?>(null) }
    var manualLogin by remember(revision, loginBase) { mutableStateOf(false) }
    var probeTick by remember { mutableIntStateOf(0) }
    val configured = mode == ServiceMode.CUSTOM && loginBase.isNotBlank()
    val canPasswordLogin = configured && !hasCredential && (access == ServiceProbe.Access.REQUIRED || manualLogin)
    val qrAvailable = canPasswordLogin
    LaunchedEffect(revision, loginBase, hasCredential, probeTick) {
        if (!configured || hasCredential) return@LaunchedEffect
        val checked = checkedAccess
        checkedAccess = null
        if (checked != null && checked.first == loginBase) {
            access = checked.second
            return@LaunchedEffect
        }
        val epoch = AppEndpoints.authEpoch
        val voice = AppEndpoints.voiceBase(ctx).isNotBlank()
        access = null
        val detected = withContext(Dispatchers.IO) { ServiceProbe.access(ctx, loginBase, voice) }
        if (epoch == AppEndpoints.authEpoch && loginBase == AccountClient.loginBase(ctx) && access == null) access = detected
    }
    val activeLoginMethod = when {
        !hasCredential && loginMethod == "qr" && qrAvailable -> "qr"
        canPasswordLogin -> "password"
        qrAvailable -> "qr"
        else -> ""
    }
    var voiceDraft by remember { mutableStateOf(prefs.customVoiceBase) }
    var contentDraft by remember { mutableStateOf(prefs.customContentBase) }
    var geoDraft by remember { mutableStateOf(prefs.customGeoBase) }
    var releaseDraft by remember { mutableStateOf(prefs.customReleaseBase) }
    LaunchedEffect(revision) {
        val saved = AppEndpoints.serviceSettings(ctx)
        voiceDraft = saved.customVoiceBase
        contentDraft = saved.customContentBase
        geoDraft = saved.customGeoBase
        releaseDraft = saved.customReleaseBase
    }

    val resetCloudStates: () -> Unit = {
        Updater.state.value = Updater.state.value.copy(
            checked = false,
            remote = null,
            hasUpdate = false,
            text = "服务配置已更新，点一下重新检查"
        )
        ToolInstaller.resetStates()
    }

    val startQr: () -> Unit = start@{
        if (qrStarting || !qrAvailable || loginMethod != "qr") return@start
        val epoch = AppEndpoints.authEpoch
        qrStarting = true
        qrMessage = null
        qrSession = null
        scope.launch {
            val model = runCatching { android.os.Build.MODEL }.getOrDefault("").trim()
            val qrBase = AccountClient.activeBase(ctx)
            val result = withContext(Dispatchers.IO) {
                AccountClient.startQr(ctx, model.ifBlank { "Android 设备" }, "android", qrBase)
            }
            if (epoch != AppEndpoints.authEpoch || loginMethod != "qr" || qrBase != AccountClient.loginBase(ctx)) {
                qrStarting = false
                return@launch
            }
            when (result) {
                is QrStartResult.Ok -> {
                    qrSession = result.session
                    qrRemaining = result.session.expiresIn
                }
                is QrStartResult.Error -> {
                    qrSession = null
                    qrMessage = result.message
                }
            }
            qrStarting = false
        }
    }

    // 只有用户明确选择扫码才向服务器申请二维码。
    LaunchedEffect(activeLoginMethod, qrAvailable, revision) {
        if (!qrAvailable || activeLoginMethod != "qr") {
            qrSession = null
            qrMessage = null
            qrAutoStarted = false
            return@LaunchedEffect
        }
        if (!qrAutoStarted) {
            qrAutoStarted = true
            startQr()
        }
    }

    LaunchedEffect(qrSession) {
        val session = qrSession ?: return@LaunchedEffect
        qrRemaining = session.expiresIn
        var failures = 0
        var nextPoll = 0L
        val startedAt = System.currentTimeMillis()
        while (true) {
            delay(1000)
            val elapsed = ((System.currentTimeMillis() - startedAt) / 1000L).toInt()
            val remain = (session.expiresIn - elapsed).coerceAtLeast(0)
            qrRemaining = remain
            if (remain <= 0) {
                qrSession = null
                qrMessage = "二维码已过期，请重新获取"
                break
            }
            val now = System.currentTimeMillis()
            if (now < nextPoll) continue
            nextPoll = now + session.pollIntervalMs
            val epoch = AppEndpoints.authEpoch
            when (val result = withContext(Dispatchers.IO) { AccountClient.pollQr(ctx, session) }) {
                is QrPollResult.Pending -> failures = 0
                is QrPollResult.Approved -> {
                    val liveMode = AppEndpoints.serviceMode(ctx)
                    val expectedBase = if (liveMode == ServiceMode.OFFLINE) {
                        AppEndpoints.defaultServerBase()
                    } else {
                        AccountClient.activeBase(ctx)
                    }
                    if (!session.base.equals(expectedBase.trimEnd('/'), ignoreCase = true)) {
                        qrSession = null
                        qrMessage = "服务配置已变更，请重新获取二维码"
                    } else if (!AppEndpoints.completeLogin(ctx, epoch, session.base, result.token)) {
                        qrSession = null
                        qrMessage = "登录会话保存失败，请重试"
                    } else {
                        ServiceSecretStore.saveRememberedUsername(ctx, result.profile.username)
                        ServiceSecretStore.clearRememberedPassword(ctx)
                        rememberPassword = false
                        passwordDraft = ""
                        profile = result.profile
                        verifyMessage = null
                        statusMessage = null
                        qrMessage = null
                        qrSession = null
                        resetCloudStates()
                        revision++
                        Toast.makeText(ctx, "已通过手机确认登录，云端服务已跟随此账号", Toast.LENGTH_LONG).show()
                    }
                    break
                }
                is QrPollResult.Expired -> {
                    qrSession = null
                    qrMessage = "二维码已过期，请重新获取"
                    break
                }
                is QrPollResult.Rejected -> {
                    qrSession = null
                    qrMessage = result.message
                    break
                }
                is QrPollResult.Unreachable -> {
                    failures++
                    qrMessage = result.message
                    if (failures >= 3) {
                        qrSession = null
                        qrMessage = "${result.message}，请检查网络后重试"
                        break
                    }
                }
            }
        }
    }

    LaunchedEffect(mode, hasCredential, revision) {
        if (hasCredential || mode == ServiceMode.OFFLINE || autoLoginChecked) return@LaunchedEffect
        val savedUser = ServiceSecretStore.readRememberedUsername(ctx)
        val savedPass = ServiceSecretStore.readRememberedPassword(ctx)
        if (savedUser.isBlank() || savedPass.isBlank()) return@LaunchedEffect
        autoLoginChecked = true
        loggingIn = true
        statusMessage = null
        val result = withContext(Dispatchers.IO) { AccountAutoLogin.tryAutoLogin(ctx) }
        loggingIn = false
        when (result) {
            is AutoLoginResult.LoggedIn -> {
                usernameDraft = ""
                passwordDraft = ""
                rememberPassword = true
                profile = null
                verifyMessage = null
                resetCloudStates()
                revision++
                Toast.makeText(ctx, "已使用记住的账号自动登录", Toast.LENGTH_LONG).show()
            }
            is AutoLoginResult.Failed -> {
                statusMessage = result.message
                if (!ServiceSecretStore.hasRememberedPassword(ctx)) {
                    rememberPassword = false
                    passwordDraft = ""
                }
            }
            is AutoLoginResult.Skipped -> {
                if (AppEndpoints.hasAccountCredential(ctx)) {
                    showAdvanced = AppEndpoints.serviceMode(ctx) == ServiceMode.CUSTOM
                    resetCloudStates()
                    revision++
                }
            }
        }
    }

    LaunchedEffect(revision, verifyTick) {
        if (mode == ServiceMode.OFFLINE || !AppEndpoints.hasAccountCredential(ctx)) {
            profile = null
            verifying = false
            verifyMessage = null
            return@LaunchedEffect
        }
        verifying = true
        verifyMessage = null
        val verifyEpoch = AppEndpoints.authEpoch
        val verifyToken = AppEndpoints.accountToken(ctx)
        val verifyBase = if (mode == ServiceMode.CUSTOM) AccountClient.activeBase(ctx) else AppEndpoints.defaultServerBase()
        val result = withContext(Dispatchers.IO) {
            if (verifyToken.isBlank() || verifyBase.isBlank()) null
            else AccountClient.verify(ctx, verifyBase, verifyToken)
        }
        // 验证期间切换了账号或服务：丢弃旧会话的验证结果，避免误清刚保存的新令牌。
        if (verifyEpoch != AppEndpoints.authEpoch || verifyToken != AppEndpoints.accountToken(ctx)) {
            verifying = false
            return@LaunchedEffect
        }
        when (result) {
            is AccountResult.Ok -> profile = result.profile
            is AccountResult.Rejected -> {
                profile = null
                verifyMessage = result.message
                // 会话已失效但本机记住了密码时，清除失效会话并触发一次自动登录
                if (!autoLoginChecked && ServiceSecretStore.hasRememberedPassword(ctx)) {
                    AppEndpoints.clearAccountToken(ctx)
                    autoLoginChecked = false
                    resetCloudStates()
                    revision++
                }
            }
            is AccountResult.Unreachable -> {
                profile = null
                verifyMessage = result.message
            }
            null -> profile = null
        }
        verifying = false
    }

    val doPasswordLogin: (String, String, Boolean) -> Unit = login@{ rawUsername, rawPassword, remember ->
        if (loggingIn) return@login
        val username = rawUsername.trim()
        val password = rawPassword
        if (username.isEmpty() || password.isEmpty()) {
            statusMessage = "请输入账号和密码"
            return@login
        }
        val loginEpoch = AppEndpoints.authEpoch
        val base = AccountClient.loginBase(ctx)
        loggingIn = true
        statusMessage = null
        scope.launch {
            val model = runCatching { android.os.Build.MODEL }.getOrDefault("").trim()
            val result = withContext(Dispatchers.IO) {
                AccountClient.loginWithPassword(
                    ctx, base, username, password, model.ifBlank { "Android 设备" }, "android"
                )
            }
            when (result) {
                is PasswordLoginResult.Ok -> {
                    if (!AppEndpoints.completeLogin(ctx, loginEpoch, base, result.token)) {
                        statusMessage = "登录会话保存失败，请重试"
                    } else {
                        ServiceSecretStore.saveRememberedUsername(ctx, username)
                        if (remember) {
                            val saved = ServiceSecretStore.saveRememberedPassword(ctx, password)
                            if (!saved) {
                                Toast.makeText(ctx, "登录成功，但记住密码保存失败", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            ServiceSecretStore.clearRememberedPassword(ctx)
                        }
                        rememberPassword = remember && ServiceSecretStore.hasRememberedPassword(ctx)
                        usernameDraft = ""
                        passwordDraft = ""
                        profile = result.profile
                        verifyMessage = null
                        resetCloudStates()
                        revision++
                        Toast.makeText(ctx, "登录成功，云端服务已跟随此账号", Toast.LENGTH_LONG).show()
                    }
                }
                is PasswordLoginResult.Rejected -> statusMessage = result.message
                is PasswordLoginResult.Unreachable -> statusMessage = result.message
            }
            loggingIn = false
        }
    }

    val login: () -> Unit = { doPasswordLogin(usernameDraft, passwordDraft, rememberPassword) }

    val switchLoginMethod: (String) -> Unit = { method ->
        if (method != activeLoginMethod) {
            loginMethod = method
            statusMessage = null
            qrMessage = null
            qrSession = null
            qrAutoStarted = false
        }
    }

    val logout: () -> Unit = logout@{
        val token = AppEndpoints.accountToken(ctx)
        val liveMode = AppEndpoints.serviceMode(ctx)
        val base = if (liveMode == ServiceMode.CUSTOM) {
            AccountClient.activeBase(ctx)
        } else {
            AppEndpoints.defaultServerBase()
        }
        // 主动退出登录：清本机会话、撤销服务端会话并清除记住的密码；账号保留作为下次登录记忆
        AppEndpoints.clearAccountToken(ctx)
        AppEndpoints.setServiceMode(ctx, ServiceMode.OFFLINE)
        ServiceSecretStore.clearRememberedPassword(ctx)
        tokenDraft = ""
        usernameDraft = ServiceSecretStore.readRememberedUsername(ctx)
        passwordDraft = ""
        rememberPassword = false
        loginMethod = "password"
        autoLoginChecked = false
        statusMessage = null
        verifyMessage = null
        profile = null
        probeResult = null
        showAdvanced = false
        qrSession = null
        qrMessage = null
        qrAutoStarted = false
        resetCloudStates()
        revision++
        if (token.isNotBlank() && base.isNotBlank()) {
            scope.launch {
                withContext(Dispatchers.IO) { AccountClient.logout(ctx, base, token) }
            }
        }
        Toast.makeText(ctx, "已退出登录，本机登录会话已清除", Toast.LENGTH_LONG).show()
    }

    val saveCustom: () -> Unit = save@{
        if (connecting) return@save
        if (listOf(voiceDraft, contentDraft, geoDraft, releaseDraft).all { it.isBlank() } ||
            !ServiceConfigRules.validateDrafts(voiceDraft, contentDraft, geoDraft, releaseDraft)) {
            Toast.makeText(
                ctx,
                "请至少填写一个 HTTPS 地址，各项需使用同一主机和端口",
                Toast.LENGTH_LONG
            ).show()
            return@save
        }
        if (tokenDraft.isNotBlank() && listOf(voiceDraft, contentDraft, geoDraft, releaseDraft)
                .any { it.isNotBlank() && !it.trim().startsWith("https://", true) }) {
            Toast.makeText(ctx, "使用登录令牌的服务地址需要 HTTPS", Toast.LENGTH_LONG).show()
            return@save
        }
        if (!AppEndpoints.saveServiceSettings(
                ctx, ServiceMode.CUSTOM, voiceDraft, contentDraft, geoDraft, releaseDraft
            )
        ) {
            Toast.makeText(ctx, "保存失败，请重试", Toast.LENGTH_LONG).show()
            return@save
        }
        showAdvanced = false
        editing = false
        connectError = null
        usernameDraft = ServiceSecretStore.readRememberedUsername(ctx)
        passwordDraft = ""
        rememberPassword = false
        autoLoginChecked = true
        var tokenOk = true
        if (tokenDraft.isNotBlank()) {
            ServiceSecretStore.clearRememberedPassword(ctx)
            tokenOk = AppEndpoints.setAccountToken(ctx, tokenDraft.trim())
            if (tokenOk) tokenDraft = ""
        }
        profile = null
        verifyMessage = null
        probeResult = null
        statusMessage = if (tokenOk) null else "地址已保存，但登录会话保存失败"
        qrSession = null
        qrMessage = null
        qrAutoStarted = false
        resetCloudStates()
        revision++
        Toast.makeText(
            ctx,
            if (!tokenOk) "地址已保存，但登录会话保存失败"
            else if (checkedAccess?.second == ServiceProbe.Access.REQUIRED && !AppEndpoints.hasAccountCredential(ctx))
                "云端已连接，请登录车机账号" else "云端配置已保存",
            Toast.LENGTH_LONG
        ).show()
    }

    val resetToAccountService: () -> Unit = {
        editing = true
        checkedAccess = null
        connectError = null
        val liveMode = AppEndpoints.serviceMode(ctx)
        val token = AppEndpoints.accountToken(ctx)
        val logoutBase = if (liveMode == ServiceMode.CUSTOM) AccountClient.activeBase(ctx) else ""
        AppEndpoints.resetServiceSettings(ctx)
        if (liveMode == ServiceMode.CUSTOM) {
            AppEndpoints.clearAccountToken(ctx)
            ServiceSecretStore.clearRememberedPassword(ctx)
            if (token.isNotBlank() && logoutBase.isNotBlank()) {
                scope.launch {
                    withContext(Dispatchers.IO) { AccountClient.logout(ctx, logoutBase, token) }
                }
            }
        }
        tokenDraft = ""
        usernameDraft = ServiceSecretStore.readRememberedUsername(ctx)
        passwordDraft = ""
        rememberPassword = false
        loginMethod = "password"
        autoLoginChecked = false
        profile = null
        statusMessage = null
        verifyMessage = null
        probeResult = null
        showAdvanced = false
        qrSession = null
        qrMessage = null
        qrAutoStarted = false
        resetCloudStates()
        revision++
        Toast.makeText(
            ctx,
            "已切换为仅本地，已清除服务地址和登录信息",
            Toast.LENGTH_LONG
        ).show()
    }

    val extensionBase = remember(revision, com.example.carlauncher.data.AppRepository.version.intValue) {
        com.example.carshared.LocalExtensions.cloud(ctx)
    }
    val connect: (String, Boolean) -> Unit = connect@{ raw, extension ->
        if (connecting || loggingIn || probeBusy) return@connect
        val base = ServiceConfigRules.quickBase(raw)
        if (base == null) {
            connectError = "请填写域名，例如 cloud.example.com。分路径部署请用高级设置。"
            return@connect
        }
        val epoch = AppEndpoints.authEpoch
        val startRevision = revision
        connecting = true
        connectError = null
        scope.launch {
            val policy = withContext(Dispatchers.IO) { ServiceProbe.access(ctx, base, true) }
            connecting = false
            if (revision != startRevision || epoch != AppEndpoints.authEpoch ||
                (!extension && raw != quickDraft) ||
                (extension && raw != com.example.carshared.LocalExtensions.cloud(ctx))) return@launch
            connectError = when (policy) {
                ServiceProbe.Access.DIRECT, ServiceProbe.Access.REQUIRED -> null
                ServiceProbe.Access.DENIED -> "服务器拒绝访问，请联系管理员。原配置未改动。"
                ServiceProbe.Access.UNREACHABLE -> "连接失败，请检查网络、域名和 HTTPS 证书。原配置未改动。"
                else -> "未识别到山野云端，请核对域名或使用高级设置。原配置未改动。"
            }
            if (connectError != null) return@launch
            voiceDraft = base
            contentDraft = base
            geoDraft = base
            releaseDraft = prefs.customReleaseBase.takeIf { !extension && base != extensionBase && it.isNotBlank() && ServiceConfigRules.sameHttpsOrigin(it, base) }.orEmpty()
            tokenDraft = ""
            checkedAccess = if (hasCredential && loginBase == base) null else base to policy
            saveCustom()
        }
    }
    Column {
        Column {
            if (extensionBase != null && !hasCredential && (mode != ServiceMode.CUSTOM ||
                    prefs.customVoiceBase != extensionBase || prefs.customContentBase != extensionBase ||
                    prefs.customGeoBase != extensionBase || prefs.customReleaseBase.isNotBlank())) {
                SettingRow(title = "使用本机云端扩展", desc = "接入 $extensionBase，工具优先从云端获取，桌面更新仍走 CNB / GitHub",
                    state = "接入", ok = false) {
                    if (com.example.carshared.LocalExtensions.cloud(ctx) == extensionBase) {
                        connect(extensionBase, true)
                    }
                }
            }

        }

        Section("连接设置") {
            if (configured) SettingRow(
                title = "云端地址",
                desc = loginBase,
                state = if (editing) "收起" else "修改",
                ok = !editing
            ) {
                if (!connecting) {
                    editing = !editing
                    showAdvanced = false
                    connectError = null
                    quickDraft = loginBase
                }
            }
            if (editing || !configured) {
                if (!showAdvanced) ServiceAddressField(
                    label = "云端域名",
                    value = quickDraft,
                    placeholder = "cloud.example.com",
                    hint = if (configured) "连接成功后会替换各项地址。换站点需重新登录。"
                    else "填入域名可连接语音、壁纸和地点搜索。桌面默认从 CNB / GitHub 更新，工具优先查云端。"
                ) { if (!connecting && it.length <= 180) { quickDraft = it; connectError = null } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!showAdvanced) {
                        AccountPrimaryChip(label = if (connecting) "正在连接…" else "连接云端") {
                            connect(quickDraft, false)
                        }
                        Spacer(Modifier.width(10.dp))
                    }
                    ActionChip(if (showAdvanced) "返回快速连接" else "高级设置") {
                        if (!connecting) { showAdvanced = !showAdvanced; connectError = null }
                    }
                }
            }
            connectError?.let { Text(it, color = t.danger, fontSize = 14.sp) }

            if (showAdvanced) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "各项须使用相同的 HTTPS 主机和端口。语音、内容和地理服务留空时停用。",
                    color = t.textTertiary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(4.dp))
                ServiceAddressField(
                    label = "语音服务",
                    value = voiceDraft,
                    placeholder = "https://cloud.example.com",
                    hint = "用于 /voice/understand、/voice/tts、/asr 与 /voice/ping"
                ) { if (it.length <= 180) voiceDraft = it }
                ActionChip("将语音地址用于全部服务") {
                    contentDraft = voiceDraft
                    geoDraft = voiceDraft
                    releaseDraft = voiceDraft
                }
                Spacer(Modifier.height(6.dp))
                ServiceAddressField(
                    label = "内容资源",
                    value = contentDraft,
                    placeholder = "https://cloud.example.com",
                    hint = "用于壁纸和语音模型下载。在线歌词可在「外观 → 歌词」单独开启。"
                ) { if (it.length <= 180) contentDraft = it }
                ServiceAddressField(
                    label = "地理查询",
                    value = geoDraft,
                    placeholder = "https://cloud.example.com",
                    hint = "用于地名查询。天气联网可在桌面天气卡上单独开启。"
                ) { if (it.length <= 180) geoDraft = it }
                Spacer(Modifier.height(6.dp))
                ServiceAddressField(
                    label = "更新与工具（独立发布源）",
                    value = releaseDraft,
                    placeholder = "https://cloud.example.com",
                    hint = "留空时桌面更新走 CNB / GitHub，工具优先查已配置的云端，缺包时查 CNB / GitHub"
                ) { if (it.length <= 180) releaseDraft = it }
                Spacer(Modifier.height(6.dp))
                if (hasRuntime || canPasswordLogin) ServiceAddressField(
                    label = "会话令牌（自建服务）",
                    value = tokenDraft,
                    placeholder = if (hasRuntime) "地址不变时留空保留，换地址需重新登录" else "服务端签发的会话令牌（可留空）",
                    hint = "建议使用账号登录。此处只填写自建服务签发的设备令牌，切勿填写上游 AI 或语音密钥。",
                    visualTransformation = PasswordVisualTransformation()
                ) { if (it.length <= 4096) tokenDraft = it }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AccountPrimaryChip(label = "保存高级配置") { saveCustom() }
                }
            }
            if (configured || statusMessage != null) {
                if (configured) Row(verticalAlignment = Alignment.CenterVertically) {
                    ActionChip(if (probeBusy) "正在测试…" else "测试连通性") {
                        if (!probeBusy) {
                            probeBusy = true
                            probeResult = null
                            scope.launch {
                                val epoch = AppEndpoints.authEpoch
                                val items = withContext(Dispatchers.IO) { ServiceProbe.test(ctx) }
                                if (epoch != AppEndpoints.authEpoch) {
                                    probeBusy = false
                                    return@launch
                                }
                                if (!hasCredential && items.any { it.loginRequired }) access = ServiceProbe.Access.REQUIRED
                                probeResult = items.joinToString("\n") { item ->
                                    "${item.label}：${if (item.ok) "正常" else "异常"} · ${item.detail}"
                                }
                                probeBusy = false
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    if (editing && !connecting) ActionChip("清除并仅本地使用", onClick = resetToAccountService)
                }
                if (probeProgressText(probeBusy, probeResult) != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        probeProgressText(probeBusy, probeResult).orEmpty(),
                        color = t.textSecondary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
                if (probeResult != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "按当前已保存配置测试，不会消耗语音合成、AI 意图或账号额度。",
                        color = t.textTertiary,
                        fontSize = 12.sp
                    )
                }
                if (statusMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        statusMessage.orEmpty(),
                        color = t.danger,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            }
        }

        Section("访问状态") {
            when {
                hasCredential -> {
                    SettingRow(
                        title = when {
                            verifying -> "正在验证账号…"
                            profile != null -> "账号已验证"
                            verifyMessage != null -> "账号验证失败"
                            else -> "账号已保存"
                        },
                        desc = "点一下重新验证登录会话、套餐额度与云端 API Key 状态",
                        state = when {
                            verifying -> "验证中"
                            profile != null -> "重新验证"
                            verifyMessage != null -> "重试"
                            else -> "验证"
                        },
                        ok = profile != null && verifyMessage == null
                    ) { if (!verifying) verifyTick++ }
                    Spacer(Modifier.height(4.dp))
                    InfoLine("登录账号", profile?.username?.takeIf { it.isNotBlank() } ?: "—")
                    InfoLine("账号", profile?.displayName ?: "—")
                    InfoLine("套餐", profile?.planLabel ?: "—")
                    InfoLine("有效期", profile?.expiryLabel ?: "—")
                    val currentProfile = profile
                    if (currentProfile != null && !currentProfile.authRequired) {
                        InfoLine("服务端校验", "未开启账号校验（自建服务）")
                    }
                    InfoLine("登录状态", "本机设备会话（退出后立即失效）")
                    if (verifyMessage != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            verifyMessage.orEmpty(),
                            color = t.danger,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                    if (currentProfile != null) {
                        val usageLabels = listOf("ai" to "AI 意图", "tts" to "语音合成", "asr" to "语音识别")
                        val shownUsage = usageLabels.mapNotNull { (id, label) ->
                            currentProfile.usage[id]?.let { label to it }
                        }
                        if (shownUsage.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "今日账号额度",
                                color = t.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(Modifier.height(2.dp))
                            shownUsage.forEach { (label, quota) -> InfoLine(label, quota.label) }
                            val exhausted = shownUsage.filter { it.second.exhausted }.map { it.first }
                            if (exhausted.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${exhausted.joinToString("、")}今日额度已用完；额度每天自动恢复，也可在发布中心调整账号每日额度。",
                                    color = t.danger,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                        if (currentProfile.services.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Text(
                                "云端服务与 API Key",
                                color = t.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "显示最近一次实际调用时的凭据与额度状态；密钥失效会标注具体服务和凭据名。",
                                color = t.textTertiary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            currentProfile.services.forEach { svc ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(top = 9.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.Top) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                svc.provider.ifBlank { svc.label },
                                                color = t.textPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                            if (svc.credential.isNotBlank()) {
                                                Text(
                                                    "凭据：${svc.credential}",
                                                    color = t.textTertiary,
                                                    fontSize = 11.5.sp
                                                )
                                            }
                                        }
                                        Text(
                                            svc.stateLabel,
                                            color = when {
                                                svc.isOk -> t.accent
                                                svc.isUnknown -> t.textTertiary
                                                else -> t.danger
                                            },
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                    if (svc.isIssue && svc.message.isNotBlank()) {
                                        Text(
                                            svc.message,
                                            color = t.danger,
                                            fontSize = 12.5.sp,
                                            lineHeight = 18.sp,
                                            modifier = Modifier.padding(top = 2.dp)
                                        )
                                    }
                                    if (svc.isIssue && svc.hint.isNotBlank()) {
                                        Text(
                                            svc.hint,
                                            color = t.textSecondary,
                                            fontSize = 12.sp,
                                            lineHeight = 17.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AccountPrimaryChip(
                            label = if (verifying) "验证中…" else "验证账号",
                            enabled = !verifying
                        ) { verifyTick++ }
                        Spacer(Modifier.width(10.dp))
                        ActionChip("退出登录", onClick = logout)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "自建语音、内容、地理和更新服务共用登录会话。语音、壁纸等独立应用会通过同签名共享配置自动跟随。主动退出登录会通知服务端撤销当前设备会话、清除本机令牌和记住的密码，之后需要重新登录才能使用云端功能。",
                        color = t.textTertiary,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }

                !configured -> {
                    Text("仅本地使用。填写自己的 HTTPS 服务地址后，允许直接访问的功能即可使用。", color = t.textTertiary, fontSize = 13.sp)
                }

                !canPasswordLogin -> {
                    val description = when (access) {
                        null -> "正在检查服务器的访问要求…"
                        ServiceProbe.Access.DIRECT -> "服务已连接，可直接使用。个别受保护的功能可能需要单独授权。"
                        ServiceProbe.Access.DENIED -> "服务器拒绝了访问检查，请核对地址和访问权限。"
                        ServiceProbe.Access.UNREACHABLE -> "暂时无法连接服务器，请检查网络、地址和 HTTPS 证书。"
                        else -> "地址已保存，使用各项功能时由服务器决定是否需要登录。"
                    }
                    Text(description, color = t.textSecondary, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ActionChip("重新检测") { probeTick++ }
                        Spacer(Modifier.width(10.dp))
                        ActionChip("手动登录") { manualLogin = true }
                    }
                }

                else -> {
                    if (access == ServiceProbe.Access.REQUIRED) {
                        Text("请使用「山野云端 → 管理车机账号」中创建的账号。也可在手机上扫码登录。", color = t.textSecondary, fontSize = 14.sp)
                    } else {
                        ActionChip("收起登录选项") { tokenDraft = ""; manualLogin = false; loginMethod = "password" }
                    }
                    LoginEntryArea(
                        canPasswordLogin = canPasswordLogin,
                        qrAvailable = qrAvailable,
                        activeMethod = activeLoginMethod,
                        onPickMethod = switchLoginMethod,
                        username = usernameDraft,
                        password = passwordDraft,
                        rememberPassword = rememberPassword,
                        loggingIn = loggingIn,
                        statusMessage = statusMessage,
                        onUsername = { if (it.length <= 32) usernameDraft = it },
                        onPassword = { if (it.length <= 128) passwordDraft = it },
                        onRememberPassword = { rememberPassword = it },
                        onLogin = { login() },
                        qrStarting = qrStarting,
                        qrSession = qrSession,
                        qrMessage = qrMessage,
                        qrRemaining = qrRemaining,
                        onStartQr = { startQr() },
                        onCancelQr = {
                            qrSession = null
                            qrMessage = null
                        }
                    )
                }
            }
        }

        if (canPasswordLogin) Text(
            "请使用服务器管理员提供的账号。只有选择扫码后才会申请二维码。勾选「记住密码」后，下次可以自动登录。",
            color = t.textTertiary,
            fontSize = 13.sp,
            lineHeight = 19.sp
        )
    }
}

@Composable
private fun LoginEntryArea(
    canPasswordLogin: Boolean,
    qrAvailable: Boolean,
    activeMethod: String,
    onPickMethod: (String) -> Unit,
    username: String,
    password: String,
    rememberPassword: Boolean,
    loggingIn: Boolean,
    statusMessage: String?,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onRememberPassword: (Boolean) -> Unit,
    onLogin: () -> Unit,
    qrStarting: Boolean,
    qrSession: QrLoginSession?,
    qrMessage: String?,
    qrRemaining: Int,
    onStartQr: () -> Unit,
    onCancelQr: () -> Unit
) {
    if (canPasswordLogin && qrAvailable) {
        SegmentedRow(
            title = "登录方式",
            desc = "扫码登录与账号密码登录同一时间只显示一种，可随时切换",
            options = listOf(
                "qr" to "扫码登录",
                "password" to "账号密码"
            ),
            current = activeMethod,
            onPick = onPickMethod
        )
        Spacer(Modifier.height(6.dp))
    }
    when (activeMethod) {
        "qr" -> if (qrAvailable) {
            QrLoginCard(
                qrStarting = qrStarting,
                session = qrSession,
                message = qrMessage,
                remaining = qrRemaining,
                onStart = onStartQr,
                onCancel = onCancelQr
            )
        }
        "password" -> if (canPasswordLogin) {
            PasswordLoginCard(
                username = username,
                password = password,
                rememberPassword = rememberPassword,
                loggingIn = loggingIn,
                statusMessage = statusMessage,
                onUsername = onUsername,
                onPassword = onPassword,
                onRememberPassword = onRememberPassword,
                onLogin = onLogin
            )
        }
    }
}

@Composable
private fun PasswordLoginCard(
    username: String,
    password: String,
    rememberPassword: Boolean,
    loggingIn: Boolean,
    statusMessage: String?,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onRememberPassword: (Boolean) -> Unit,
    onLogin: () -> Unit
) {
    val t = LocalTokens.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.textPrimary.copy(alpha = 0.04f))
            .padding(14.dp)
    ) {
        Text(
            "账号密码登录",
            color = t.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "使用管理员在发布中心创建的账号登录；暂不开放注册。登录成功后本机保存一枚独立设备会话令牌。",
            color = t.textSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
        Spacer(Modifier.height(8.dp))
        ServiceAddressField(
            label = "账号",
            value = username,
            placeholder = "输入账号",
            hint = "2-32 位字母、数字、下划线、点、@ 或短横线"
        ) { onUsername(it) }
        ServiceAddressField(
            label = "密码",
            value = password,
            placeholder = "输入密码",
            hint = "密码只发给当前账号服务用于登录校验；勾选下方「记住密码」后会用 Android Keystore 加密保存在本机，不勾选不会保存。",
            visualTransformation = PasswordVisualTransformation()
        ) { onPassword(it) }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { onRememberPassword(!rememberPassword) }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(20.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(if (rememberPassword) t.accent else t.textPrimary.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center
            ) {
                if (rememberPassword) {
                    Text("✓", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.width(8.dp))
            Column {
                Text("记住密码，下次自动登录", color = t.textPrimary, fontSize = 13.sp)
                Text("主动退出登录后会清除记住的密码", color = t.textTertiary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        AccountPrimaryChip(
            label = if (loggingIn) "登录中…" else "登录账号",
            enabled = !loggingIn
        ) { onLogin() }
        if (statusMessage != null) {
            Spacer(Modifier.height(8.dp))
            Text(
                statusMessage,
                color = t.danger,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
        }
    }
}

@Composable
private fun QrLoginCard(
    qrStarting: Boolean,
    session: QrLoginSession?,
    message: String?,
    remaining: Int,
    onStart: () -> Unit,
    onCancel: () -> Unit
) {
    val t = LocalTokens.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(t.textPrimary.copy(alpha = 0.04f))
            .padding(14.dp)
    ) {
        Text(
            "手机确认登录",
            color = t.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(Modifier.height(8.dp))
        if (session == null) {
            Text(
                when {
                    qrStarting -> "正在获取登录二维码…"
                    message != null -> message
                    else -> "点击下方按钮获取登录二维码"
                },
                color = if (message != null && !qrStarting) t.danger else t.textSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp
            )
            if (!qrStarting) {
                Spacer(Modifier.height(10.dp))
                ActionChip(
                    if (message != null) "重新获取二维码" else "获取登录二维码",
                    onClick = onStart
                )
            }
        } else {
            val bitmap = remember(session.sessionId) {
                runCatching {
                    BitmapFactory.decodeByteArray(session.qrPng, 0, session.qrPng.size)
                }.getOrNull()
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White)
                        .padding(6.dp)
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "登录二维码",
                            modifier = Modifier.size(136.dp),
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.None
                        )
                    } else {
                        Text(
                            "二维码生成失败",
                            color = Color.Black,
                            fontSize = 12.sp,
                            modifier = Modifier.size(136.dp)
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text("确认码", color = t.textTertiary, fontSize = 12.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        session.confirmCode.chunked(3).joinToString(" "),
                        color = t.textPrimary,
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "剩余 %d:%02d".format(
                            remaining.coerceAtLeast(0) / 60,
                            remaining.coerceAtLeast(0) % 60
                        ),
                        color = t.textSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "用手机微信扫描二维码",
                        color = t.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "在确认页输入账号、密码和 6 位确认码；确认后本机自动登录并启用云端服务。暂不开放注册账号。",
                color = t.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                ActionChip("重新获取二维码", onClick = onStart)
                Spacer(Modifier.width(8.dp))
                ActionChip("取消", onClick = onCancel)
            }
        }
    }
}

private fun probeProgressText(busy: Boolean, result: String?): String? = when {
    busy -> "正在测试当前已保存配置…"
    result != null -> "连通性测试：\n$result"
    else -> null
}

@Composable
private fun AccountPrimaryChip(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val t = LocalTokens.current
    Box(
        Modifier
            .clip(RoundedCornerShape(themeShapes().chipCorner))
            .background(if (enabled) t.accentSoft else t.textPrimary.copy(alpha = 0.04f))
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (enabled) t.accent else t.textTertiary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium
        )
    }
}
