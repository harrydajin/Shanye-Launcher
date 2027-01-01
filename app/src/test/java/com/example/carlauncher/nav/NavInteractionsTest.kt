package com.example.carlauncher.nav

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class NavInteractionsTest {
    @Test fun stopOnlyWhenExplicit() {
        for (s in listOf("取消导航","小野，结束导航吧！","退出导航","帮我关掉导航","停止当前导航","取消这次导航",
            "请帮我取消导航","导航取消","把导航关掉","不导航了")) {
            assertTrue(s, NavCommands.stop(s))
            assertEquals(s, NavChoiceRules.Action.CANCEL, NavChoiceRules.parse(s, emptyList(), true).action)
        }
        for (s in listOf("取消","取消选点","不要取消导航","如何结束导航","导航到市医院","取消静音","停止播放音乐","停止导航播报","退出语音"))
            assertFalse(s, NavCommands.stop(s))
    }

    private val hit = GeoLookup.Hit("市医院",35.2,112.0)
    @Test fun authenticationAndConfigurationErrorsStayDistinctAndDoNotRetry() = runBlocking {
        for (reason in listOf(GeoLookup.Failure.AUTH, GeoLookup.Failure.CONFIG)) {
            var calls = 0
            val result = NavSearch.find { calls++; GeoLookup.Results(failure = reason) }
            assertEquals(reason, result.failure)
            assertEquals(1, calls)
        }
    }
    @Test fun successfulSearchDoesNotRetry() = runBlocking {
        val result = NavSearch.find { assertEquals(1, it); GeoLookup.Results(listOf(hit, hit)) }
        assertEquals(listOf(hit), result.hits)
    }
    @Test fun transientMissCanRecover() = runBlocking {
        for (failure in listOf(null, GeoLookup.Failure.NETWORK)) {
            val result = NavSearch.find { if (it == 1) GeoLookup.Results(failure = failure) else GeoLookup.Results(listOf(hit)) }
            assertEquals(hit, result.hits.single())
        }
    }
    @Test fun twoEmptyResponsesStayEmpty() = runBlocking {
        var count = 0
        assertEquals(GeoLookup.Results(), NavSearch.find { count++; GeoLookup.Results() })
        assertEquals(2, count)
    }
    @Test fun invalidResponseAndServiceErrorsAreNotMisses() = runBlocking {
        val invalid = GeoLookup.Results(listOf(hit.copy(lon = Double.NaN), hit.copy(name = "")))
        val denied = GeoLookup.Results(failure = GeoLookup.Failure.SERVICE)
        for (r in listOf(invalid, denied)) {
            val result = NavSearch.find { assertEquals(1, it); r }
            assertEquals(GeoLookup.Failure.SERVICE, result.failure)
        }
    }
}
