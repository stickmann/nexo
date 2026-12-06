package app.nexo.vpn.data

import android.util.AtomicFile
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class StoreAtomicFileTest {

    @Test
    fun successfulWriteReplacesPreviousState() {
        val base = File(RuntimeEnvironment.getApplication().cacheDir, "store-atomic-success/state.json")
        base.parentFile?.mkdirs()
        val atomic = AtomicFile(base)

        Store.writeAtomically(atomic, "old-state".toByteArray())
        Store.writeAtomically(atomic, "new-state".toByteArray())

        assertArrayEquals("new-state".toByteArray(), atomic.openRead().use { it.readBytes() })
    }

    @Test
    fun openReadRecoversWhenOnlyBackupFileExists() {
        val base = File(RuntimeEnvironment.getApplication().cacheDir, "store-atomic-backup/state.json")
        base.parentFile?.mkdirs()
        val atomic = AtomicFile(base)
        Store.writeAtomically(atomic, "recoverable-state".toByteArray())
        val backup = File(base.path + ".bak")
        assertEquals(true, base.renameTo(backup))

        assertEquals("recoverable-state", atomic.openRead().bufferedReader().use { it.readText() })
    }

    @Test
    fun failedWriteKeepsPreviousCompleteState() {
        val base = File(RuntimeEnvironment.getApplication().cacheDir, "store-atomic-failure/state.json")
        base.parentFile?.mkdirs()
        val atomic = AtomicFile(base)
        Store.writeAtomically(atomic, "valid-state".toByteArray())

        val partial = atomic.startWrite()
        partial.write("corrupt".toByteArray())
        atomic.failWrite(partial)

        assertEquals("valid-state", atomic.openRead().bufferedReader().use { it.readText() })
    }
}
