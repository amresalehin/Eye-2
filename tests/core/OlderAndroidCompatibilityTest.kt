package com.amresalehin.emregallery.core

import android.graphics.Color
import android.os.Build
import androidx.biometric.BiometricManager
import com.amresalehin.emregallery.core.storage.BiometricAuthHelper
import com.amresalehin.emregallery.core.ui.theme.resolveNavigationBarColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OlderAndroidCompatibilityTest {

    @Test
    fun biometricAuthenticatorsAvoidStrongPlusCredentialBelowApi30() {
        val expectedLegacy = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val unsupportedStrongPlusCredential = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        for (sdk in Build.VERSION_CODES.N..Build.VERSION_CODES.Q) {
            val flags = BiometricAuthHelper.allowedAuthenticatorsForSdk(sdk)
            assertEquals("API $sdk should use BIOMETRIC_WEAK | DEVICE_CREDENTIAL", expectedLegacy, flags)
            assertNotEquals(
                "API $sdk must not use BIOMETRIC_STRONG | DEVICE_CREDENTIAL alone",
                unsupportedStrongPlusCredential,
                flags
            )
        }
    }

    @Test
    fun biometricAuthenticatorsIncludeStrongOnApi30AndAbove() {
        val expectedModern = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        for (sdk in listOf(Build.VERSION_CODES.R, Build.VERSION_CODES.S, Build.VERSION_CODES.TIRAMISU, 35)) {
            val flags = BiometricAuthHelper.allowedAuthenticatorsForSdk(sdk)
            assertEquals("API $sdk should allow strong + weak + credential", expectedModern, flags)
            assertTrue((flags and BiometricManager.Authenticators.BIOMETRIC_STRONG) != 0)
        }
    }

    @Test
    fun lightModeUsesDarkNavBarScrimOnApi24And25Only() {
        assertEquals(0x66000000, resolveNavigationBarColor(darkTheme = false, sdkInt = Build.VERSION_CODES.N))
        assertEquals(0x66000000, resolveNavigationBarColor(darkTheme = false, sdkInt = Build.VERSION_CODES.N_MR1))
        assertEquals(Color.TRANSPARENT, resolveNavigationBarColor(darkTheme = true, sdkInt = Build.VERSION_CODES.N))
        assertEquals(Color.TRANSPARENT, resolveNavigationBarColor(darkTheme = false, sdkInt = Build.VERSION_CODES.O))
        assertEquals(Color.TRANSPARENT, resolveNavigationBarColor(darkTheme = true, sdkInt = Build.VERSION_CODES.O))
    }
}
