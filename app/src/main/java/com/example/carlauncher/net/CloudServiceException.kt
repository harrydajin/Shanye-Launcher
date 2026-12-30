package com.example.carlauncher.net

import java.io.IOException

/**
 * 云端服务返回的、可直接展示给用户的结构化错误。
 *
 * 服务端会把上游 API Key 失效、额度耗尽、配置缺失等错误放进 JSON 的
 * `error_code` / `message` / `hint`，这里原样带到语音回复、Toast 与状态页，
 * 不再折叠成“语音服务暂时不可用，请检查网络”。
 */
class CloudServiceException(
    message: String,
    val service: String = "",
    val kind: String = "",
    val hint: String = "",
    cause: Throwable? = null
) : IOException(message, cause) {
    val isKeyIssue: Boolean
        get() = kind in setOf(
            "invalid_key", "quota_exhausted", "config_error", "unconfigured",
            "account_quota_exceeded"
        )

    val isQuotaIssue: Boolean
        get() = kind == "quota_exhausted" || kind == "account_quota_exceeded"
}