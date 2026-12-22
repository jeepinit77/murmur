package app.murmur.backup

import android.app.backup.BackupAgent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryBackupAgentTest {
    private val encrypted = BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED
    private val transfer = BackupAgent.FLAG_DEVICE_TO_DEVICE_TRANSFER

    @Test fun libraryIsBackedUpWhileTheSettingIsOn() {
        assertTrue(LibraryBackupAgent.includesLibrary(true, 0))
        assertTrue(LibraryBackupAgent.includesLibrary(true, encrypted))
    }

    @Test fun libraryStaysOutOfOnlineBackupsWhileTheSettingIsOff() {
        assertFalse(LibraryBackupAgent.includesLibrary(false, 0))
        assertFalse(LibraryBackupAgent.includesLibrary(false, encrypted))
    }

    @Test fun phoneToPhoneTransferAlwaysIncludesTheLibrary() {
        assertTrue(LibraryBackupAgent.includesLibrary(false, transfer))
        assertTrue(LibraryBackupAgent.includesLibrary(false, transfer or encrypted))
    }
}
