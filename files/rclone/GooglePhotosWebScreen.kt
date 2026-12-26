package com.amresalehin.emregallery.files.rclone

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File
import java.util.Locale

internal object GooglePhotosWebHelper {
    const val HOME_URL = "https://photos.google.com/"
    private const val FALLBACK_CHROME_VERSION = "131.0.0.0"

    private val CHROME_VERSION_REGEX = Regex("""Chrome/([0-9.]+)""")
    private val WV_TOKEN_REGEX = Regex(""";\s*wv\b""")
    private val VERSION_TOKEN_REGEX = Regex("""\s*Version/[0-9.]+""")
    private val GOOGLE_TLD_REGEX = Regex("""(^|\.)google\.[a-z]{2,3}(\.[a-z]{2})?$""")
    private val UNSAFE_FILENAME_CHARS_REGEX = Regex("""[\\/:*?"<>|\u0000-\u001F]""")

    private val GOOGLE_SESSION_DOMAINS = listOf(
        "https://photos.google.com",
        "https://accounts.google.com",
        "https://myaccount.google.com",
        "https://google.com"
    )

    /**
     * Strips Android WebView markers (`; wv`, `Version/x.y`) so Google Sign-In does not reject
     * the embedded WebView with `403: disallowed_useragent`, while preserving the device's real
     * Chromium engine version.
     */
    fun sanitizeUserAgentForGoogleSignIn(defaultUserAgent: String, desktopMode: Boolean): String {
        val chromeVersion = CHROME_VERSION_REGEX.find(defaultUserAgent)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotBlank() }
            ?: FALLBACK_CHROME_VERSION
        if (desktopMode) {
            return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Safari/537.36"
        }
        if (defaultUserAgent.isBlank()) {
            return "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVersion Mobile Safari/537.36"
        }
        return defaultUserAgent
            .replace(WV_TOKEN_REGEX, "")
            .replace(VERSION_TOKEN_REGEX, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    /**
     * Returns true when [url] belongs to Google Photos or Google's sign-in / media CDN domains
     * (including regional domains such as `accounts.google.co.in`) and should stay inside the
     * embedded WebView.
     */
    fun isInternalGooglePhotosUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        return GOOGLE_TLD_REGEX.containsMatchIn(host) ||
            host == "g.co" ||
            host.endsWith(".googleusercontent.com") ||
            host.endsWith(".gstatic.com") ||
            host.endsWith(".googleapis.com") ||
            host.endsWith(".youtube.com") ||
            host.endsWith(".googlevideo.com")
    }

    fun sanitizeDownloadFileName(rawName: String): String {
        val leaf = rawName.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = leaf
            .replace("..", "_")
            .replace(UNSAFE_FILENAME_CHARS_REGEX, "_")
            .trim()
            .trim('.')
        return cleaned.take(180).ifBlank { "GooglePhotos_${System.currentTimeMillis()}.jpg" }
    }

    fun deriveDownloadFileName(
        url: String,
        contentDisposition: String?,
        mimeType: String?
    ): String {
        val extFromMime = when {
            mimeType?.contains("jpeg", ignoreCase = true) == true -> "jpg"
            mimeType?.contains("png", ignoreCase = true) == true -> "png"
            mimeType?.contains("webp", ignoreCase = true) == true -> "webp"
            mimeType?.contains("heic", ignoreCase = true) == true -> "heic"
            mimeType?.contains("mp4", ignoreCase = true) == true -> "mp4"
            mimeType?.contains("zip", ignoreCase = true) == true -> "zip"
            else -> null
        }
        val guessed = runCatching {
            URLUtil.guessFileName(url, contentDisposition, mimeType)
        }.getOrNull()?.trim().orEmpty()
        val chosen = when {
            guessed.isNotBlank() &&
                !guessed.equals("downloadfile.bin", ignoreCase = true) &&
                !guessed.endsWith(".bin", ignoreCase = true) -> guessed
            guessed.endsWith(".bin", ignoreCase = true) && extFromMime != null -> {
                val base = guessed.removeSuffix(".bin").removeSuffix(".BIN")
                if (base.isNotBlank() && !base.equals("downloadfile", ignoreCase = true)) {
                    "$base.$extFromMime"
                } else {
                    "GooglePhotos_${System.currentTimeMillis()}.$extFromMime"
                }
            }
            else -> "GooglePhotos_${System.currentTimeMillis()}.${extFromMime ?: "jpg"}"
        }
        return sanitizeDownloadFileName(chosen)
    }

    /**
     * Expires only Google Photos / Google sign-in cookies instead of calling `removeAllCookies`,
     * so other websites in Emre's built-in browser remain signed in.
     */
    fun clearGooglePhotosSessionCookies() {
        runCatching {
            val cm = CookieManager.getInstance()
            for (domain in GOOGLE_SESSION_DOMAINS) {
                val raw = cm.getCookie(domain) ?: continue
                raw.split(';').forEach { pair ->
                    val name = pair.substringBefore('=').trim()
                    if (name.isNotEmpty()) {
                        cm.setCookie(domain, "$name=; Max-Age=0; Path=/")
                    }
                }
            }
            cm.flush()
            WebStorage.getInstance().deleteOrigin("https://photos.google.com")
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun GooglePhotosWebScreen(
    isVisible: Boolean = true,
    onMessage: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var desktopMode by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(GooglePhotosWebHelper.HOME_URL) }
    var pageTitle by remember { mutableStateOf("Google Photos") }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var pendingFileChooserCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = pendingFileChooserCallback
        pendingFileChooserCallback = null
        if (callback == null) return@rememberLauncherForActivityResult
        val uris: Array<Uri>? = if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val clip = data?.clipData
            when {
                clip != null && clip.itemCount > 0 -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                data?.data != null -> arrayOf(data.data!!)
                else -> null
            }
        } else {
            null
        }
        callback.onReceiveValue(uris)
    }

    fun applyUserAgent(webView: WebView, useDesktop: Boolean) {
        val baseUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        webView.settings.userAgentString = GooglePhotosWebHelper.sanitizeUserAgentForGoogleSignIn(baseUa, useDesktop)
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = useDesktop
    }

    fun enqueueAuthenticatedDownload(
        url: String,
        userAgent: String?,
        contentDisposition: String?,
        mimeType: String?
    ) {
        if (url.startsWith("blob:", ignoreCase = true) || url.startsWith("data:", ignoreCase = true)) {
            onMessage("Open in external browser for blob downloads")
            return
        }
        runCatching {
            val uri = Uri.parse(url)
            val fileName = GooglePhotosWebHelper.deriveDownloadFileName(url, contentDisposition, mimeType)
            val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: error("Download manager unavailable")

            fun buildRequest(publicSubPath: String?): DownloadManager.Request =
                DownloadManager.Request(uri).apply {
                    setTitle(fileName)
                    setDescription("Downloading from Google Photos")
                    if (!mimeType.isNullOrBlank()) setMimeType(mimeType)
                    if (!cookie.isNullOrBlank()) addRequestHeader("Cookie", cookie)
                    if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    if (publicSubPath != null) {
                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, publicSubPath)
                    } else {
                        setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)
                    }
                }

            val savedInSubdir = runCatching {
                runCatching {
                    val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                    File(downloadsDir, "Google Photos").mkdirs()
                }
                dm.enqueue(buildRequest("Google Photos/$fileName"))
                true
            }.getOrDefault(false)

            if (savedInSubdir) {
                onMessage("Downloading $fileName to Downloads/Google Photos")
            } else {
                val savedInPublicDownloads = runCatching {
                    dm.enqueue(buildRequest(fileName))
                    true
                }.getOrDefault(false)
                if (savedInPublicDownloads) {
                    onMessage("Downloading $fileName to Downloads")
                } else {
                    dm.enqueue(buildRequest(null))
                    onMessage("Downloading $fileName to app Downloads")
                }
            }
        }.onFailure { err ->
            onMessage("Download failed: ${err.message ?: "unknown error"}")
        }
    }

    BackHandler(enabled = isVisible) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onBack()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> webViewRef?.onPause()
                Lifecycle.Event.ON_RESUME -> webViewRef?.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            pendingFileChooserCallback?.onReceiveValue(null)
            pendingFileChooserCallback = null
            runCatching { CookieManager.getInstance().flush() }
            webViewRef?.let { wv ->
                wv.stopLoading()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.removeAllViews()
                wv.destroy()
            }
            webViewRef = null
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Minimalist monochrome top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = {
                        val wv = webViewRef
                        if (wv != null && wv.canGoBack()) {
                            wv.goBack()
                        } else {
                            onBack()
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                Icon(
                    imageVector = RcloneIcons.GooglePhotos,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(20.dp)
                )

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = pageTitle.ifBlank { "Google Photos" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (desktopMode) "Web · Desktop mode" else "Web · Embedded",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = {
                        val nextDesktop = !desktopMode
                        desktopMode = nextDesktop
                        webViewRef?.let { wv ->
                            applyUserAgent(wv, nextDesktop)
                            wv.reload()
                        }
                        onMessage(if (nextDesktop) "Switched to Desktop mode" else "Switched to Mobile mode")
                    }
                ) {
                    Icon(
                        imageVector = if (desktopMode) Icons.Outlined.Language else Icons.Filled.DesktopWindows,
                        contentDescription = if (desktopMode) "Mobile view" else "Desktop view",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                IconButton(onClick = { webViewRef?.reload() }) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = "Reload",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }

                Box {
                    IconButton(onClick = { showOverflowMenu = true }) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = "More options",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Home (photos.google.com)") },
                            leadingIcon = { Icon(Icons.Outlined.Home, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                webViewRef?.loadUrl(GooglePhotosWebHelper.HOME_URL)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Open in External Browser") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                }.onFailure {
                                    onMessage("No external browser available")
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Clear Google Session & Sign Out") },
                            leadingIcon = { Icon(Icons.Outlined.DeleteSweep, contentDescription = null) },
                            onClick = {
                                showOverflowMenu = false
                                GooglePhotosWebHelper.clearGooglePhotosSessionCookies()
                                webViewRef?.post {
                                    webViewRef?.clearCache(true)
                                    webViewRef?.loadUrl(GooglePhotosWebHelper.HOME_URL)
                                }
                                onMessage("Cleared Google Photos web session")
                            }
                        )
                    }
                }
            }

            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = MaterialTheme.colorScheme.onSurface,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            } else {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }

            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(this, true)

                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        @Suppress("DEPRECATION")
                        settings.databaseEnabled = true
                        settings.allowFileAccess = true
                        settings.allowContentAccess = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.setSupportMultipleWindows(false)
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        applyUserAgent(this, desktopMode)

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): Boolean {
                                val targetUrl = request?.url?.toString() ?: return false
                                if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
                                    if (GooglePhotosWebHelper.isInternalGooglePhotosUrl(targetUrl)) {
                                        return false
                                    }
                                    runCatching {
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                        )
                                    }
                                    return true
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) currentUrl = url
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                if (!url.isNullOrBlank()) currentUrl = url
                                view?.title?.takeIf { it.isNotBlank() }?.let { pageTitle = it }
                                runCatching { CookieManager.getInstance().flush() }
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) pageTitle = title
                            }

                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>?,
                                fileChooserParams: FileChooserParams?
                            ): Boolean {
                                pendingFileChooserCallback?.onReceiveValue(null)
                                pendingFileChooserCallback = filePathCallback
                                val allowMultiple = fileChooserParams?.mode == FileChooserParams.MODE_OPEN_MULTIPLE
                                val acceptTypes = fileChooserParams?.acceptTypes
                                    ?.map { it.trim() }
                                    ?.filter { it.isNotBlank() }
                                    .orEmpty()
                                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    if (acceptTypes.size == 1) {
                                        type = acceptTypes.first()
                                    } else {
                                        type = "*/*"
                                        if (acceptTypes.size > 1) {
                                            putExtra(Intent.EXTRA_MIME_TYPES, acceptTypes.toTypedArray())
                                        }
                                    }
                                    if (allowMultiple) {
                                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                                    }
                                }
                                return runCatching {
                                    fileChooserLauncher.launch(intent)
                                    true
                                }.getOrElse {
                                    pendingFileChooserCallback?.onReceiveValue(null)
                                    pendingFileChooserCallback = null
                                    false
                                }
                            }
                        }

                        setDownloadListener(
                            DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                                enqueueAuthenticatedDownload(url, userAgent, contentDisposition, mimeType)
                            }
                        )

                        webViewRef = this
                        loadUrl(GooglePhotosWebHelper.HOME_URL)
                    }
                }
            )
        }
    }
}
