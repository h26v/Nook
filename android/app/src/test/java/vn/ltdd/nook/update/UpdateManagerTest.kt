package vn.ltdd.nook.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateManagerTest {
    @get:Rule val folder = TemporaryFolder()

    private val apk = byteArrayOf(1, 2, 3, 4)
    private val update = AppUpdate(
        3, "0.3.0", "/app/releases/nook-3.apk",
        MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }, 4,
    )

    private class Source(var latest: AppUpdate?, var bytes: ByteArray) : UpdateSource {
        var offline = false
        var checks = 0
        var downloads = 0
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun latest(): AppUpdate? {
            checks++
            if (offline) throw IOException("offline")
            return latest
        }

        override suspend fun download(update: AppUpdate, target: File, onProgress: (Float) -> Unit) {
            downloads++
            onProgress(0.5f)
            gate?.await()
            target.writeBytes(bytes)
        }
    }

    private class Installer(override var allowed: Boolean, var canBeSilent: Boolean) : UpdateInstaller {
        override val silent get() = allowed && canBeSilent
        val installed = mutableListOf<File>()
        var asked = 0
        override fun askPermission() { asked++ }
        override suspend fun install(apk: File) { installed += apk }
    }

    private val source = Source(update, apk)
    private val foreground = MutableStateFlow(true)
    private val busy = MutableStateFlow(false)
    private var wifi = true
    private var frozen = false

    private fun TestScope.manager(installer: UpdateInstaller, current: Int = 2) = UpdateManager(
        source, installer, File(folder.root, "update"), current, backgroundScope, foreground, busy, { wifi },
        io = StandardTestDispatcher(testScheduler), now = { testScheduler.currentTime }, pause = { if (frozen) awaitCancellation() else delay(it) },
    ).also {
        it.start()
        runCurrent()
    }

    @Test
    fun `on Wi-Fi a new version is downloaded and offered`() = runTest {
        val updates = manager(Installer(allowed = false, canBeSilent = false))
        assertEquals(UpdateState.Ready(update), updates.state.value)
        assertEquals(UpdateState.Ready(update), updates.offer.value)
    }

    @Test
    fun `the installed version is not offered`() = runTest {
        val updates = manager(Installer(true, true), current = 3)
        assertEquals(UpdateState.UpToDate, updates.state.value)
        assertEquals(0, source.downloads)
    }

    @Test
    fun `on mobile data the user decides about the download`() = runTest {
        wifi = false
        val updates = manager(Installer(true, false))
        assertEquals(UpdateState.Available(update), updates.offer.value)
        assertEquals(0, source.downloads)
        updates.next()
        runCurrent()
        assertEquals(UpdateState.Ready(update), updates.state.value)
    }

    @Test
    fun `an update installs by itself once the app has been away for a while`() = runTest {
        val installer = Installer(allowed = true, canBeSilent = true)
        val updates = manager(installer)
        assertNull("nothing to ask", updates.offer.value)

        foreground.value = false
        advanceTimeBy(UpdateManager.AWAY_MS - 1)
        foreground.value = true // Back from the photo picker.
        runCurrent()
        advanceTimeBy(UpdateManager.AWAY_MS * 2)
        assertTrue(installer.installed.isEmpty())

        foreground.value = false
        advanceTimeBy(UpdateManager.AWAY_MS + 1)
        assertEquals(listOf("nook-3.apk"), installer.installed.map { it.name })
    }

    @Test
    fun `the app stays open on a phone where it would not start again by itself`() = runTest {
        val installer = Installer(allowed = true, canBeSilent = false)
        val updates = manager(installer)
        foreground.value = false
        advanceTimeBy(UpdateManager.AWAY_MS * 5)
        assertTrue(installer.installed.isEmpty())
        assertEquals("the user is asked instead", UpdateState.Ready(update), updates.offer.value)
    }

    @Test
    fun `an update found while the app is away also waits before it installs`() = runTest {
        source.latest = null
        val installer = Installer(allowed = true, canBeSilent = true)
        manager(installer)
        foreground.value = false
        runCurrent()
        source.latest = update
        advanceTimeBy(UpdateManager.CHECK_EVERY_MS + 1)
        assertEquals(1, source.downloads)
        assertTrue(installer.installed.isEmpty())
        advanceTimeBy(UpdateManager.AWAY_MS)
        assertEquals(1, installer.installed.size)
    }

    @Test
    fun `the user is asked when the phone froze the app instead of letting it update`() = runTest {
        val installer = Installer(allowed = true, canBeSilent = true)
        val updates = manager(installer)
        frozen = true
        foreground.value = false
        advanceTimeBy(UpdateManager.AWAY_MS)
        foreground.value = true
        runCurrent()
        assertNull("back too soon to tell", updates.offer.value)

        foreground.value = false
        advanceTimeBy(UpdateManager.AWAY_MS * 3)
        foreground.value = true
        runCurrent()
        assertEquals(UpdateState.Ready(update), updates.offer.value)
        assertTrue(installer.installed.isEmpty())
    }

    @Test
    fun `a call is never cut off by an update`() = runTest {
        val installer = Installer(allowed = true, canBeSilent = true)
        manager(installer)
        busy.value = true
        foreground.value = false
        advanceTimeBy(UpdateManager.AWAY_MS * 5)
        assertTrue(installer.installed.isEmpty())
        busy.value = false
        runCurrent()
        assertEquals(1, installer.installed.size)
    }

    @Test
    fun `installing asks for the permission first and goes on when it is given`() = runTest {
        val installer = Installer(allowed = false, canBeSilent = true)
        val updates = manager(installer)
        updates.next()
        assertEquals(1, installer.asked)
        assertTrue(installer.installed.isEmpty())

        foreground.value = false
        runCurrent()
        installer.allowed = true
        foreground.value = true
        runCurrent()
        assertEquals(1, installer.installed.size)
    }

    @Test
    fun `later means later`() = runTest {
        val updates = manager(Installer(false, false))
        updates.postpone()
        runCurrent()
        assertNull(updates.offer.value)
        assertEquals("still in Profile", UpdateState.Ready(update), updates.state.value)
    }

    @Test
    fun `when Android insists on asking, an unattended install waits for the user`() = runTest {
        val installer = Installer(allowed = true, canBeSilent = true)
        val updates = manager(installer)
        foreground.value = false
        advanceTimeBy(UpdateManager.AWAY_MS + 1)
        updates.installNeedsUser(asked = false)
        runCurrent()
        assertEquals(UpdateState.Ready(update), updates.offer.value)
        advanceTimeBy(UpdateManager.CHECK_EVERY_MS * 3)
        assertEquals("not tried over and over", 1, installer.installed.size)
    }

    @Test
    fun `saying no to Android keeps the update without asking again`() = runTest {
        val installer = Installer(allowed = true, canBeSilent = false)
        val updates = manager(installer)
        updates.next()
        runCurrent()
        updates.installNeedsUser(asked = true)
        updates.installFailed(cancelledByUser = true)
        runCurrent()
        assertNull(updates.offer.value)
        updates.next()
        runCurrent()
        assertEquals(2, installer.installed.size)
    }

    @Test
    fun `a damaged download is thrown away`() = runTest {
        source.bytes = byteArrayOf(9, 9, 9, 9)
        val updates = manager(Installer(true, true))
        assertEquals(UpdateState.Failed(UpdateState.Step.Download), updates.state.value)
        assertFalse(File(folder.root, "update/nook-3.apk").exists())

        source.bytes = apk
        updates.next()
        runCurrent()
        assertEquals(UpdateState.Ready(update), updates.state.value)
    }

    @Test
    fun `a finished download is used again after a restart`() = runTest {
        manager(Installer(false, false))
        val again = manager(Installer(false, false))
        assertEquals(UpdateState.Ready(update), again.state.value)
        assertEquals(1, source.downloads)
    }

    @Test
    fun `being offline only shows when the user asked`() = runTest {
        source.offline = true
        val updates = manager(Installer(true, true))
        assertEquals(UpdateState.Idle, updates.state.value)
        updates.next()
        runCurrent()
        assertEquals(UpdateState.Failed(UpdateState.Step.Check), updates.state.value)
    }

    @Test
    fun `it looks again every few hours but not each time the app opens`() = runTest {
        source.latest = null
        manager(Installer(true, true))
        foreground.value = false
        runCurrent()
        foreground.value = true
        runCurrent()
        assertEquals(1, source.checks)
        advanceTimeBy(UpdateManager.CHECK_EVERY_MS + 1)
        assertEquals(2, source.checks)
    }

    @Test
    fun `the row does nothing while a download runs`() = runTest {
        source.gate = CompletableDeferred()
        val updates = manager(Installer(true, false))
        assertEquals(UpdateState.Downloading(update, 0.5f), updates.state.value)
        updates.next()
        runCurrent()
        assertEquals(1, source.downloads)
        source.gate!!.complete(Unit)
        runCurrent()
        assertEquals(UpdateState.Ready(update), updates.state.value)
    }
}
