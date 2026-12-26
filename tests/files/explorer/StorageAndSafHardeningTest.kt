package com.amresalehin.emregallery.files.explorer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageAndSafHardeningTest {

    @Test
    fun parseExternalStorageVolumeAndRelativePath_handlesPrimaryStorage() {
        assertEquals(
            "primary" to "",
            SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/storage/emulated/0")
        )
        assertEquals(
            "primary" to "Android/data/com.example.app",
            SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/storage/emulated/0/Android/data/com.example.app/")
        )
    }

    @Test
    fun parseExternalStorageVolumeAndRelativePath_handlesRemovableSdCardAndUsbOtg() {
        assertEquals(
            "1234-5678" to "",
            SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/storage/1234-5678")
        )
        assertEquals(
            "1234-5678" to "Android/data/com.example.game",
            SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/storage/1234-5678/Android/data/com.example.game")
        )
        assertEquals(
            "ABCD-EF01" to "DCIM/Camera",
            SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/storage/ABCD-EF01/DCIM/Camera/")
        )
    }

    @Test
    fun parseExternalStorageVolumeAndRelativePath_ignoresSystemContainersAndSafPaths() {
        assertNull(SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/storage/emulated"))
        assertNull(SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/storage/self/primary"))
        assertNull(SafStorageBridge.parseExternalStorageVolumeAndRelativePath("saf::content://tree||primary:Android/data"))
        assertNull(SafStorageBridge.parseExternalStorageVolumeAndRelativePath("/data/local/tmp"))
    }

    @Test
    fun isDocumentIdWithinTree_handlesRootAndSubdirectoryGrantsWithoutPrefixCollision() {
        // Root volume grants (trailing colon)
        assertTrue(SafStorageBridge.isDocumentIdWithinTree("1234-5678:", "1234-5678:"))
        assertTrue(SafStorageBridge.isDocumentIdWithinTree("1234-5678:Android/data", "1234-5678:"))
        assertFalse(SafStorageBridge.isDocumentIdWithinTree("primary:Android/data", "1234-5678:"))

        // Subdirectory grants
        assertTrue(SafStorageBridge.isDocumentIdWithinTree("1234-5678:Android/data", "1234-5678:Android/data"))
        assertTrue(SafStorageBridge.isDocumentIdWithinTree("1234-5678:Android/data/com.foo", "1234-5678:Android/data"))
        assertFalse(SafStorageBridge.isDocumentIdWithinTree("1234-5678:Android/data2", "1234-5678:Android/data"))
    }
}
