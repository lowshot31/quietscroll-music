package com.music.laya.auth

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.widget.Toast
import com.music.laya.data.AppProxyKind
import com.music.laya.data.Http
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlin.coroutines.resume

/** User-initiated browser connections. No browser-profile reads, logging or idle polling. */
object BrowserLogin {
    data class Notice(val state: String, val destination: BrowserLoginEnvelope.Destination)
    val notice = MutableStateFlow<Notice?>(null)
    val revision = MutableStateFlow(0)
    private var applying = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private fun prefs(context: Context) = EncryptedPrefs.open(context, "voryve_browser_connection")

    fun begin(context: Context, service: BrowserLoginEnvelope.Service, destination: BrowserLoginEnvelope.Destination): String? = try {
        if (applying) { "연결 정보를 적용하고 있어요. 잠시 후 다시 시도해 주세요." }
        else if (Http.configuredRoute.kind != AppProxyKind.DIRECT) {
            "앱 전용 프록시는 외부 브라우저에 적용되지 않아요. 현재 연결에서는 앱 안에서 로그인해 주세요."
        } else {
            val browser = context.packageManager.resolveActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(BrowserLoginEnvelope.CONNECT_PAGE)).addCategory(Intent.CATEGORY_BROWSABLE),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            check(browser in setOf("org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.fennec_fdroid")) {
                "UNSUPPORTED_BROWSER"
            }
            val random = SecureRandom()
            val ticket = BrowserLoginEnvelope.Ticket(
                BrowserLoginEnvelope.encode(ByteArray(32).also(random::nextBytes)),
                BrowserLoginEnvelope.encode(ByteArray(24).also(random::nextBytes)),service,destination,System.currentTimeMillis()/1000+300)
            val preferences = prefs(context)
            val edit = preferences.edit().putString("ticket", Json.encodeToString(ticket))
            if (service == BrowserLoginEnvelope.Service.youtube) edit.putBoolean("youtubeImported", false)
            check(edit.commit())
            context.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(BrowserLoginEnvelope.connectUrl(ticket)))
                .addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        }
    } catch (error: Exception) {
        if (error.message == "UNSUPPORTED_BROWSER") "Firefox를 기본 브라우저로 설정하고 Voryve 연결 확장을 설치해 주세요. Chrome에서는 앱 안에서 로그인할 수 있어요."
        else "브라우저 연결을 시작할 수 없어요. 앱 안에서 로그인하거나 다시 시도해 주세요."
    }

    fun cancel(context: Context) { runCatching { prefs(context).edit().remove("ticket").apply() } }
    fun takeYouTubeImport(context: Context): Boolean = runCatching {
        val p=prefs(context);val result=p.getBoolean("youtubeImported",false)
        if(result)check(p.edit().putBoolean("youtubeImported",false).commit())
        result
    }.getOrDefault(false)

    fun consume(context: Context, intent: Intent): Boolean {
        val uri=intent.data ?: return false
        if(uri.scheme!="voryve"||uri.host !in setOf("browser-login","browser-login-help"))return false
        intent.data=null
        if(uri.host=="browser-login-help")return true
        val app=context.applicationContext
        scope.launch {
            if(applying)return@launch
            applying=true
            try {
                val imported=withContext(Dispatchers.IO){
                    val p=prefs(app)
                    BrowserLoginEnvelope.Inbox(
                        {p.getString("ticket",null)?.let{Json.decodeFromString<BrowserLoginEnvelope.Ticket>(it)}},
                        {check(p.edit().remove("ticket").commit())}
                    ).receive(uri.toString(),System.currentTimeMillis()/1000)
                }
                withTimeout(15000){install(imported)}
                if(imported.ticket.service==BrowserLoginEnvelope.Service.youtube)
                    withContext(Dispatchers.IO){check(prefs(app).edit().putBoolean("youtubeImported",true).commit())}
                revision.value++
                notice.value=Notice(imported.ticket.state,imported.ticket.destination)
                Toast.makeText(app,"브라우저 연결 정보를 받았어요. 앱에서 계정을 확인해 주세요.",Toast.LENGTH_LONG).show()
            }catch(_:Exception){Toast.makeText(app,"연결 요청이 만료됐거나 정보를 적용하지 못했어요. 앱에서 다시 시작해 주세요.",Toast.LENGTH_LONG).show()}
            finally{applying=false}
        }
        return true
    }

    private suspend fun install(imported: BrowserLoginEnvelope.Imported) {
        val manager=CookieManager.getInstance()
        manager.setAcceptCookie(true)
        val service=imported.ticket.service
        // Only this service's authentication cookies are replaced. Other sites are untouched.
        for(domain in BrowserLoginEnvelope.domains(service)) {
            val origin="https://$domain/"
            val present=manager.getCookie(origin).orEmpty().split(';').map{it.substringBefore('=').trim()}.toSet()
            for(name in BrowserLoginEnvelope.cookieNames(service).intersect(present)) {
                for(suffix in listOf("", "; Domain=.$domain")) {
                    put(manager,origin,"$name=; Path=/; Max-Age=0; Secure$suffix",false)
                }
            }
        }
        for(cookie in imported.cookies){
            val origin="https://${cookie.domain.removePrefix(".")}/"
            val header=buildString{
                append(cookie.name);append('=');append(cookie.value);append("; Path=/")
                if(!cookie.hostOnly){append("; Domain=");append(cookie.domain)}
                if(cookie.secure)append("; Secure")
                if(cookie.httpOnly)append("; HttpOnly")
                cookie.expirationDate?.let{append("; Expires=");append(DateTimeFormatter.RFC_1123_DATE_TIME.withZone(ZoneOffset.UTC).format(Instant.ofEpochSecond(it.toLong())))}
            }
            put(manager,origin,header,true)
        }
        manager.flush()
    }
    private suspend fun put(manager: CookieManager, origin: String, header: String, required: Boolean) {
        val ok=suspendCancellableCoroutine<Boolean>{c->manager.setCookie(origin,header){if(c.isActive)c.resume(it)}}
        check(ok||!required)
    }
}
