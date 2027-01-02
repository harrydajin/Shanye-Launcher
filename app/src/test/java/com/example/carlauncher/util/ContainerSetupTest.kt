package com.example.carlauncher.util

import com.example.carlauncher.ui.SettingsIndex
import com.example.carlauncher.util.ContainerSetup.Patch
import com.example.carlauncher.util.ContainerSetup.Status
import com.example.carlauncher.util.ContainerSetup.Step
import org.junit.Assert.*
import org.junit.Test

class ContainerSetupTest {
    private val enabled = Status(29, true, true, ContainerProbe.STATE_ROOT_READY, granted = true)

    @Test fun ordinaryDeviceDoesNotGetPromptedForPrivilegeOrPatch() {
        val normal = enabled.copy(capability = ContainerProbe.STATE_STANDARD, granted = false)
        assertEquals(Step.ENABLE, normal.copy(enabled = false).step)
        assertEquals(Step.READY, normal.step)
        assertEquals(Patch.UNNECESSARY, normal.patch)
        assertEquals(Step.CHECK, enabled.copy(capability = ContainerProbe.STATE_UNKNOWN).step)
    }

    @Test fun missingHomeSlotIsHandledBeforePermissions() {
        val missing = enabled.copy(layout = false, granted = false)
        assertEquals(Step.LAYOUT, missing.step)
        assertEquals(Patch.ENABLE, missing.patch)
    }

    @Test fun oldRootRecordDoesNotAuthorizeInstall() {
        val cached = enabled.copy(granted = false)
        assertEquals(Step.AUTHORIZE, cached.step)
        assertEquals(Patch.AUTHORIZE, cached.patch)
        assertEquals(Patch.ENABLE, enabled.copy(enabled = false).patch)
    }

    @Test fun preTenBlocksOnlyThePatch() {
        for (sdk in 26..28) {
            assertEquals(Patch.UNSUPPORTED, enabled.copy(sdk = sdk).patch)
            assertEquals(Step.READY, enabled.copy(sdk = sdk).step)
        }
        assertEquals(Patch.INSTALL, enabled.patch)
    }

    @Test fun installedAndLoadedAreDistinctAndConflictsNeverOfferReinstall() {
        assertEquals(Patch.CONFLICT, enabled.copy(module = PaneInject.CONFLICT).patch)
        assertEquals(Patch.DISABLED, enabled.copy(module = PaneInject.DISABLED).patch)
        assertEquals(Patch.ACTIVATE, enabled.copy(module = PaneInject.STALE, switch = false).patch)
        assertEquals(Patch.VERIFY, enabled.copy(module = PaneInject.STALE).patch)
        assertEquals(Patch.READY, enabled.copy(module = PaneInject.READY).patch)
    }

    @Test fun searchFindsTheSameGuide() {
        listOf("LSPosed", "magisk", "容器 补丁", "容器系统注入", "PaneHook").forEach { q ->
            assertTrue(q, SettingsIndex.find(q).any { it.tab == 3 && it.sub == 0 && it.name == "容器补丁" })
        }
    }
}
