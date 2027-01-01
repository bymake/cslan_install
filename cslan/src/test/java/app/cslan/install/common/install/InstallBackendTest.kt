package app.cslan.install.common.install

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class InstallBackendTest {
    @Test fun readyShizukuDoesNotTriggerRootPrompt() = runBlocking {
        assertEquals(InstallBackend.Shizuku, InstallBackend.select(true, true,
            shizukuReady = { true }, rootReady = { error("Must not request root") }))
    }

    @Test fun stoppedOrRevokedShizukuFallsBackToRoot() = runBlocking {
        assertEquals(InstallBackend.Root, InstallBackend.select(true, true,
            shizukuReady = { false }, rootReady = { true }))
    }

    @Test fun unavailablePrivilegesUseSystemInstaller() = runBlocking {
        assertEquals(InstallBackend.System, InstallBackend.select(true, true,
            shizukuReady = { false }, rootReady = { false }))
    }

    @Test fun disabledBackendsAreNotProbed() = runBlocking {
        assertEquals(InstallBackend.System, InstallBackend.select(false, false,
            shizukuReady = { error("Shizuku disabled") }, rootReady = { error("Root disabled") }))
    }
}
