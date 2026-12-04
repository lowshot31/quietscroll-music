package com.music.laya.ios

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitView
import com.music.laya.auth.normalizeDataSyncId
import com.music.laya.sharedui.resources.Res
import com.music.laya.sharedui.resources.checking
import com.music.laya.sharedui.resources.close
import com.music.laya.sharedui.resources.profile_unavailable
import com.music.laya.sharedui.resources.sign_in_youtube_music
import com.music.laya.sharedui.resources.switch_profile_hint
import com.music.laya.sharedui.resources.use_this_profile
import kotlinx.cinterop.ObjCSignatureOverride
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.jetbrains.compose.resources.stringResource
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private const val MUSIC_HOST = "music.youtube.com"

// Same URL as Android's YtMusicLoginScreen.
private const val LOGIN_URL =
    "https://accounts.google.com/ServiceLogin" +
        "?ltmpl=music&service=youtube&prompt=select_account" +
        "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

// Google rejects embedded browsers; Mobile Safari's agent is what makes its login page usable (proven in BitChord-iOS).
internal const val SAFARI_AGENT =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 " +
        "(KHTML, like Gecko) Version/18.7 Mobile/15E148 Safari/604.1"

// Android's probe, stringified so WebKit returns a String rather than an NSDictionary.
private const val YTCFG_PROBE = """
JSON.stringify((function () {
  try {
    if (!window.ytcfg || !window.ytcfg.get) return null;
    var get = function (key) {
      var value = window.ytcfg.get(key);
      return (value === undefined || value === null || value === '') ? null : String(value);
    };
    return {
      loggedIn: String(!!window.ytcfg.get('LOGGED_IN')),
      pageId: get('DELEGATED_SESSION_ID'),
      dataSyncId: get('DATASYNC_ID'),
      authUser: get('SESSION_INDEX'),
      visitorData: get('VISITOR_DATA'),
      clientVersion: get('INNERTUBE_CLIENT_VERSION')
    };
  } catch (e) {
    return null;
  }
})())
"""

private class PageDelegate(val onFinished: (String?) -> Unit) : NSObject(), WKNavigationDelegateProtocol {
    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
        onFinished(webView.URL?.absoluteString)
    }
}

/** Full-screen Google sign-in. Like Android: the user signs in, lands on YT Music, then confirms the profile shown. */
@Composable
@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
internal fun IosLoginScreen(onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var pageReady by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val browserRevision by IosBrowserConnection.revision.collectAsState()
    val browserError by IosBrowserConnection.error.collectAsState()
    var importedSession by remember { mutableStateOf(IosBrowserConnection.consumeYouTubeImport()) }
    var useEmbedded by remember { mutableStateOf(importedSession) }
    val delegate = remember { PageDelegate { url -> pageReady = url?.let { NSURL.URLWithString(it)?.let { u -> u.scheme == "https" && u.host == MUSIC_HOST } } == true } }
    val webView = remember {
        WKWebView(
            frame = CGRectMake(0.0, 0.0, 0.0, 0.0),
            configuration = WKWebViewConfiguration().apply { websiteDataStore = WKWebsiteDataStore.defaultDataStore() },
        ).also { it.customUserAgent = SAFARI_AGENT; it.navigationDelegate = delegate }
    }
    // Forget the previous Google login first, or the page waves straight through as the last account.
    DisposableEffect(Unit) { onDispose { IosNative.host?.cancelBrowserLogin() } }
    LaunchedEffect(browserRevision) {
        if(IosBrowserConnection.consumeYouTubeImport()) {
            importedSession=true;useEmbedded=true;pageReady=false
            webView.loadRequest(NSURLRequest.requestWithURL(NSURL.URLWithString("https://$MUSIC_HOST/")!!))
        }
    }
    LaunchedEffect(useEmbedded) {
        if(!useEmbedded)return@LaunchedEffect
        if (IosNative.host?.configureBrowser(webView.configuration.websiteDataStore) == false) {
            failed = true
            return@LaunchedEffect
        }
        if(!importedSession)IosAuth.clearGoogleCookies()
        webView.loadRequest(NSURLRequest.requestWithURL(NSURL.URLWithString(if(importedSession) "https://$MUSIC_HOST/" else LOGIN_URL)!!))
    }

    fun confirm() {
        failed = false
        checking = true
        scope.launch {
            val session = capture(webView)
            val ok = session != null && IosAuth.adopt(session)
            checking = false
            if (ok) onClose() else failed = true
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, stringResource(Res.string.close)) }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.sign_in_youtube_music), style = MaterialTheme.typography.titleMedium)
                    if (pageReady) {
                        Text(
                            stringResource(if (failed) Res.string.profile_unavailable else Res.string.switch_profile_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                }
                if (pageReady) {
                    TextButton(onClick = { confirm() }, enabled = !checking) {
                        Text(stringResource(if (checking) Res.string.checking else Res.string.use_this_profile))
                    }
                }
            }
            if(useEmbedded) UIKitView(factory = { webView }, modifier = Modifier.fillMaxSize())
            else Column(Modifier.fillMaxSize().padding(24.dp),verticalArrangement=androidx.compose.foundation.layout.Arrangement.Center) {
                Text(iosText("브라우저에서 로그인", "Sign in with your browser"),style=MaterialTheme.typography.headlineSmall)
                Text(iosText("Safari를 기본 브라우저로 설정하고 Voryve 연결 확장을 켜 주세요. 로그인 후 확장 메뉴의 ‘이 계정 연결’을 누르면 앱으로 돌아올 수 있어요.", "Use Safari as your default browser and enable the Voryve connection extension. After signing in, choose Connect in the extension and return to the app."),modifier=Modifier.padding(vertical=16.dp))
                androidx.compose.material3.Button(onClick={
                    if(IosNative.host?.beginBrowserLogin("youtube","music") != true) IosBrowserConnection.failed("현재 연결에서는 앱 안에서 로그인해 주세요. 앱 전용 프록시는 외부 브라우저에 적용되지 않아요.")
                }) { Text(iosText("기본 브라우저로 연결", "Connect in default browser")) }
                TextButton(onClick={useEmbedded=true}) { Text(iosText("앱 안에서 로그인", "Sign in inside the app")) }
                browserError?.let{Text(it,modifier=Modifier.padding(top=12.dp))}
            }
        }
    }
}

/** The session as the live page has it, or null while mid-login / signed out. */
private suspend fun capture(view: WKWebView): WebSession? {
    val cookies = IosAuth.cookieHeader(MUSIC_HOST)?.takeIf(IosAuth::hasApiSid) ?: return null
    val raw = suspendCoroutine<String?> { c -> view.evaluateJavaScript(YTCFG_PROBE) { r, _ -> c.resume(r as? String) } }
    val config = raw?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return null
    if ((config["loggedIn"] as? JsonPrimitive)?.content != "true") return null
    fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    val pageId = config.string("pageId")
    return WebSession(
        cookie = cookies,
        pageId = pageId,
        dataSyncId = pageId ?: normalizeDataSyncId(config.string("dataSyncId")),
        authUser = config.string("authUser"),
        visitorData = config.string("visitorData"),
        clientVersion = config.string("clientVersion"),
    )
}
