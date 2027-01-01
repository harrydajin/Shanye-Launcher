package com.example.carlauncher.net

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed class AutoLoginResult {
    object Skipped : AutoLoginResult()
    object LoggedIn : AutoLoginResult()
    data class Failed(val message: String) : AutoLoginResult()
}

/**
 * “记住密码，下次自动登录”：
 * - 只有用户主动勾选记住密码并登录成功后才保存加密密码；
 * - 启动或会话失效时，用记住的账号密码重新换取新的设备会话；
 * - 主动退出登录、切换仅本地会用 [ServiceSecretStore.clearRememberedPassword] 清除，之后不再自动登录；
 * - 服务端明确拒绝（密码错误、账号停用、过期、未设密码）时清除已保存密码，避免反复失败。
 */
object AccountAutoLogin {

    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun launchOnStartup(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch { runCatching { tryAutoLogin(app) } }
    }

    suspend fun tryAutoLogin(ctx: Context): AutoLoginResult = mutex.withLock {
        val c = ctx.applicationContext
        val epoch = AppEndpoints.authEpoch
        val base = AccountClient.loginBase(c)
        val token = AppEndpoints.accountToken(c)
        val savedUser = ServiceSecretStore.readRememberedUsername(c)
        val savedPass = ServiceSecretStore.readRememberedPassword(c)
        if (savedUser.isBlank() || savedPass.isBlank()) return@withLock AutoLoginResult.Skipped
        if (AppEndpoints.serviceMode(c) == ServiceMode.OFFLINE) return@withLock AutoLoginResult.Skipped

        if (token.isNotBlank() && epoch == AppEndpoints.authEpoch) {
            when (AccountClient.verify(c, base, token)) {
                is AccountResult.Ok, is AccountResult.Unreachable ->
                    return@withLock AutoLoginResult.Skipped
                is AccountResult.Rejected -> Unit
            }
        }

        if (epoch != AppEndpoints.authEpoch || base.isBlank()) return@withLock AutoLoginResult.Skipped
        if (ServiceProbe.access(c, base, AppEndpoints.voiceBase(c).isNotBlank()) != ServiceProbe.Access.REQUIRED ||
            epoch != AppEndpoints.authEpoch) return@withLock AutoLoginResult.Skipped
        val model = runCatching { Build.MODEL }.getOrDefault("").trim().ifBlank { "Android 设备" }
        when (val result = AccountClient.loginWithPassword(c, base, savedUser, savedPass, model, "android")) {
            is PasswordLoginResult.Ok -> {
                if (!AppEndpoints.completeLogin(c, epoch, base, result.token)) {
                    return@withLock AutoLoginResult.Failed("登录会话保存失败")
                }
                AutoLoginResult.LoggedIn
            }
            is PasswordLoginResult.Rejected -> {
                synchronized(AppEndpoints) {
                    if (epoch == AppEndpoints.authEpoch) {
                        AppEndpoints.clearAccountToken(c)
                        ServiceSecretStore.clearRememberedPassword(c)
                    }
                }
                AutoLoginResult.Failed(result.message)
            }
            is PasswordLoginResult.Unreachable -> AutoLoginResult.Failed(result.message)
        }
    }
}
