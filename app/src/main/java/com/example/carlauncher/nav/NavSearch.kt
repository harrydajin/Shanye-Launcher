package com.example.carlauncher.nav

import kotlinx.coroutines.delay

/** 仅补查一次。空结果与传输失败分开处理，服务拒绝或参数错误不重复请求。 */
internal object NavSearch {
    fun validated(result: GeoLookup.Results): GeoLookup.Results {
        val hits = result.hits.asSequence()
            .filter { it.name.isNotBlank() && it.lat in -90.0..90.0 && it.lon in -180.0..180.0 &&
                (it.lat != 0.0 || it.lon != 0.0) }
            .distinctBy { Triple(it.name, it.lat, it.lon) }.take(5).toList()
        return when {
            hits.isNotEmpty() -> GeoLookup.Results(hits)
            result.hits.isNotEmpty() -> GeoLookup.Results(failure = GeoLookup.Failure.SERVICE)
            else -> result
        }
    }

    suspend fun find(query: suspend (Int) -> GeoLookup.Results): GeoLookup.Results {
        val first = validated(query(1))
        if (first.hits.isNotEmpty() || (first.failure != null && first.failure != GeoLookup.Failure.NETWORK)) return first
        delay(250)
        return validated(query(2))
    }
}
