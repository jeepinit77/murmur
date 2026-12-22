package app.murmur.backup

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.content.Context
import android.os.ParcelFileDescriptor
import app.murmur.settings.Settings
import java.io.File

/**
 * Android's own file backup, following the rules in data_extraction_rules.xml, except that with
 * Back up library off only the settings are backed up. The settings include that choice, so it
 * stays off on a restored phone. Naming what's kept, rather than what's left out, means data added
 * to the app later isn't backed up by accident.
 *
 * Android may run this without [app.murmur.MurmurApp], so it can't use the app's container.
 */
class LibraryBackupAgent : BackupAgent() {

    override fun onFullBackup(data: FullBackupDataOutput) {
        val prefs = getSharedPreferences(Settings.FILE, Context.MODE_PRIVATE)
        if (includesLibrary(prefs.getBoolean(Settings.KEY_BACK_UP_LIBRARY, true), data.transportFlags)) {
            super.onFullBackup(data)
            return
        }
        val settings = File(dataDir, "shared_prefs/${Settings.FILE}.xml")
        if (settings.exists()) fullBackupFile(settings, data)
    }

    // For key/value backup, which Murmur doesn't use (android:fullBackupOnly).
    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput?, newState: ParcelFileDescriptor?) = Unit
    override fun onRestore(data: BackupDataInput?, appVersionCode: Int, newState: ParcelFileDescriptor?) = Unit

    companion object {
        /** Copying straight to a new phone keeps the library either way, since nothing is stored online. */
        fun includesLibrary(backUpLibrary: Boolean, transportFlags: Int): Boolean =
            backUpLibrary || transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0
    }
}
