package com.amresalehin.emregallery.files.rclone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34])
class GooglePhotosWebHelperTest {

    @Test
    fun sanitizeUserAgent_stripsWebViewMarkersForMobileMode() {
        val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/UQ1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/130.0.6723.58 Mobile Safari/537.36"
        val sanitized = GooglePhotosWebHelper.sanitizeUserAgentForGoogleSignIn(raw, desktopMode = false)

        assertFalse("Must strip '; wv' marker", sanitized.contains("; wv"))
        assertFalse("Must strip 'Version/' marker", sanitized.contains("Version/4.0"))
        assertTrue("Must preserve Chrome version", sanitized.contains("Chrome/130.0.6723.58"))
        assertTrue("Must keep Mobile Safari token", sanitized.contains("Mobile Safari/537.36"))
    }

    @Test
    fun sanitizeUserAgent_buildsDesktopChromeUserAgent() {
        val raw = "Mozilla/5.0 (Linux; Android 13; SM-S918B; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/129.0.0.0 Mobile Safari/537.36"
        val desktop = GooglePhotosWebHelper.sanitizeUserAgentForGoogleSignIn(raw, desktopMode = true)

        assertTrue(desktop.contains("X11; Linux x86_64"))
        assertTrue(desktop.contains("Chrome/129.0.0.0"))
        assertFalse(desktop.contains("Mobile"))
        assertFalse(desktop.contains("; wv"))
    }

    @Test
    fun isInternalGooglePhotosUrl_keepsGoogleAndRegionalDomainsInsideWebView() {
        assertTrue(GooglePhotosWebHelper.isInternalGooglePhotosUrl("https://photos.google.com/"))
        assertTrue(GooglePhotosWebHelper.isInternalGooglePhotosUrl("https://accounts.google.com/v3/signin/identifier"))
        assertTrue(GooglePhotosWebHelper.isInternalGooglePhotosUrl("https://accounts.google.co.in/ServiceLogin"))
        assertTrue(GooglePhotosWebHelper.isInternalGooglePhotosUrl("https://photos.google.co.uk/"))
        assertTrue(GooglePhotosWebHelper.isInternalGooglePhotosUrl("https://lh3.googleusercontent.com/pw/abc"))
        assertFalse(GooglePhotosWebHelper.isInternalGooglePhotosUrl("https://example.com/page"))
        assertFalse(GooglePhotosWebHelper.isInternalGooglePhotosUrl("https://evilgoogle.com/phish"))
        assertFalse(GooglePhotosWebHelper.isInternalGooglePhotosUrl("not-a-url"))
    }

    @Test
    fun deriveDownloadFileName_returnsSanitizedUsableFileNameForImagesAndFallback() {
        val named = GooglePhotosWebHelper.deriveDownloadFileName(
            url = "https://lh3.googleusercontent.com/download",
            contentDisposition = "attachment; filename=\"IMG_2026.jpg\"",
            mimeType = "image/jpeg"
        )
        assertTrue(named.endsWith(".jpg"))

        val fallback = GooglePhotosWebHelper.deriveDownloadFileName(
            url = "https://lh3.googleusercontent.com/d/opaque",
            contentDisposition = null,
            mimeType = "video/mp4"
        )
        assertTrue(fallback.endsWith(".mp4"))

        val sanitized = GooglePhotosWebHelper.sanitizeDownloadFileName("../../bad:name*?.jpg")
        assertFalse(sanitized.contains(".."))
        assertFalse(sanitized.contains("/"))
        assertFalse(sanitized.contains(":"))
        assertTrue(sanitized.endsWith(".jpg"))
    }
}
