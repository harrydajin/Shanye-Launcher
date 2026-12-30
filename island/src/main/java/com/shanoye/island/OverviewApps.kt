package com.shanoye.island

/** 概览底栏和设置共用同一份有序应用列表，空列表也有明确含义。 */
internal object OverviewApps {
    const val LIMIT = 12

    private fun normalize(pkgs: List<String>) =
        pkgs.map { it.trim() }.filter { it.isNotEmpty() && ',' !in it }.distinct().take(LIMIT)

    fun fromSaved(saved: String?): List<String> = normalize(saved.orEmpty().split(','))
    fun encode(pkgs: List<String>): String = normalize(pkgs).joinToString(",")

    fun toggle(selected: List<String>, pkg: String): List<String> = when {
        pkg in selected -> selected - pkg
        selected.size >= LIMIT || pkg.isBlank() -> selected
        else -> selected + pkg
    }
}
