package com.example.carlauncher.net

import org.junit.Assert.*
import org.junit.Test

class GeoStatusTest {
    @Test fun onlyExplicitConfigurationCountsAsReady() {
        assertTrue(ServiceProbe.geoStatus(200, true, "").ok)
        assertFalse(ServiceProbe.geoStatus(200, false, "").ok)
        assertTrue(ServiceProbe.geoStatus(200, null, "").detail.contains("旧服务"))
        val denied = ServiceProbe.geoStatus(401, true, "请登录")
        assertTrue(denied.loginRequired)
        assertFalse(denied.ok)
        assertFalse(ServiceProbe.geoStatus(-1, true, "").ok)
    }
}
