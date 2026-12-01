package com.music.laya.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun homeText(ko: String, en: String): String =
    if (DesktopStrings.resolvedTag().startsWith("ko")) ko else en

/** Always usable, independent of the personalized account feed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopHomeStart(signedIn: Boolean, onSearch: (String) -> Unit, onSignIn: () -> Unit) {
    val connection by DesktopAccounts.connection.collectAsState()
    val hasAccount = DesktopAccounts.active() != null
    val appLanguage by DesktopStrings.language.collectAsState()
    appLanguage
    val preferences = remember { DesktopPersistence() }
    var downloadSettings by remember { mutableStateOf(false) }
    var lyricsEnabled by remember { mutableStateOf(preferences.boolean("download_lyrics_enabled", true)) }
    var lyricsLanguage by remember { mutableStateOf(preferences.string("download_lyrics_language", "")) }
    if (downloadSettings) com.music.laya.ui.components.DownloadLyricsSettingsDialog(
        DesktopStrings.resolvedTag(), lyricsEnabled, lyricsLanguage,
        { lyricsEnabled = it; preferences.saveBoolean("download_lyrics_enabled", it) },
        { lyricsLanguage = it; preferences.saveString("download_lyrics_language", it) },
        { downloadSettings = false })
    var input by remember { mutableStateOf("") }
    val export by com.music.laya.download.VideoExports.state.collectAsState()
    val launch by DesktopVideoMode.state.collectAsState()
    val starting = launch is VideoLaunchState.Starting
    val ink = MaterialTheme.colorScheme.onBackground
    key(appLanguage) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text("VORYVE", fontSize = 11.sp, letterSpacing = 2.sp, color = ink.copy(alpha = .55f))
                Text(homeText("오늘, 어떤 음악을 들을까요?", "What sounds good today?"),
                    fontSize = 30.sp, fontWeight = FontWeight.SemiBold, color = ink)
                Text(homeText("곡·아티스트·채널을 찾거나, 영상으로 바로 이동하세요.",
                    "Find a song, artist or channel. Or go straight to video."),
                    color = ink.copy(alpha = .65f), style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = { downloadSettings = true }) {
                Icon(Icons.Rounded.Download, homeText("다운로드 가사 설정", "Download lyrics settings"))
            }
            var languageMenu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { languageMenu = true }) {
                    Icon(Icons.Rounded.Language, homeText("앱 언어", "App language"))
                }
                DropdownMenu(languageMenu, onDismissRequest = { languageMenu = false }) {
                    DesktopStrings.available.forEach { language ->
                        DropdownMenuItem(text = { Text(language.label) }, onClick = {
                            DesktopStrings.setLanguage(language.tag); languageMenu = false
                        })
                    }
                }
            }
            if (!signedIn || hasAccount) TextButton(onClick = onSignIn) {
                Icon(Icons.Rounded.AccountCircle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(when {
                    connection == AccountConnection.CHECKING -> homeText("계정 확인 중", "Checking account")
                    connection == AccountConnection.EXPIRED -> homeText("계정 재연결", "Reconnect account")
                    signedIn || hasAccount -> homeText("내 계정", "Your account")
                    else -> homeText("계정 연결", "Connect account")
                })
            }
        }
        OutlinedTextField(
            value = input, onValueChange = { input = it }, singleLine = true,
            placeholder = { Text(homeText("노래, 아티스트 또는 YouTube 채널 검색", "Search songs, artists or YouTube channels")) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                IconButton(onClick = { if (input.isNotBlank()) onSearch(input.trim()) }, enabled = input.isNotBlank()) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, homeText("검색", "Search"))
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (input.isNotBlank()) onSearch(input.trim()) }),
            shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            VideoTile(homeText("동영상", "YouTube"), homeText("일반 영상 보기", "Watch videos"), Icons.Rounded.PlayCircle,
                enabled = !starting, modifier = Modifier.weight(1f)) { DesktopVideoMode.open(VideoDestination.YOUTUBE) }
            VideoTile("Shorts", homeText("자동 넘김으로 감상", "Watch with auto-scroll"), Icons.Rounded.SlowMotionVideo,
                enabled = !starting, modifier = Modifier.weight(1f)) { DesktopVideoMode.open(VideoDestination.SHORTS) }
            VideoTile("Reels", homeText("Instagram 열기", "Open Instagram"), Icons.Rounded.Movie,
                enabled = !starting, modifier = Modifier.weight(1f)) { DesktopVideoMode.open(VideoDestination.REELS) }
        }
        if (export.phase != "idle") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(export.title, maxLines = 1, style = MaterialTheme.typography.labelLarge)
                    Text(when (export.phase) {
                        "resolving" -> homeText("영상 준비 중", "Preparing video")
                        "downloading" -> homeText("영상 다운로드 중", "Downloading video")
                        "muxing" -> homeText("MP4 마무리 중", "Finishing MP4")
                        "completed" -> homeText("영상 저장 완료", "Video saved")
                        "cancelled" -> homeText("다운로드 취소됨", "Download cancelled")
                        else -> homeText("저장 실패 · 다시 시도해 주세요", "Could not save. Please try again.")
                    }, style = MaterialTheme.typography.bodySmall)
                    if (export.active) LinearProgressIndicator(progress = { export.progress }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                if (export.active) IconButton(onClick = { com.music.laya.download.VideoExports.cancel() }) { Icon(Icons.Rounded.Close, homeText("취소", "Cancel")) }
                else if (export.phase == "completed") TextButton(onClick = { DesktopVideoMode.openDownloads() }) { Text(homeText("폴더 열기", "Open folder")) }
            }
        }
        when (val value = launch) {
            is VideoLaunchState.Starting -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(homeText("동영상 창을 준비하고 있어요…", "Preparing the video window…"), color = ink.copy(alpha = .7f))
            }
            is VideoLaunchState.Failed -> Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Text(value.message, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                }
            }
            else -> Unit
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(homeText("한국 인기 음악", "Popular music"), "K-pop", "Hip-hop",
                homeText("집중할 때", "Focus"), homeText("운동할 때", "Workout")).forEach { term ->
                SuggestionChip(onClick = { onSearch(term) }, label = { Text(term) })
            }
        }
    }
    }
}

@Composable
private fun VideoTile(title: String, subtitle: String, icon: ImageVector, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onBackground
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(20.dp),
        color = ink.copy(alpha = .045f), border = androidx.compose.foundation.BorderStroke(1.dp, ink.copy(alpha = .1f)), modifier = modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(24.dp), tint = ink)
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = .6f), maxLines = 2)
        }
    }
}

@Composable
internal fun DesktopHomeEmpty(onRetry: () -> Unit, onLibrary: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(homeText("검색과 차트부터 시작해 보세요", "Start with search and charts"), fontWeight = FontWeight.Medium)
            Text(homeText("맞춤 추천이 없어도 음악을 찾고 재생할 수 있어요.",
                "Search and playback work without a personalized feed."), color = MaterialTheme.colorScheme.onBackground.copy(alpha = .6f))
        }
        TextButton(onClick = onLibrary) { Text(homeText("내 보관함", "Your library")) }
        TextButton(onClick = onRetry) { Text(homeText("추천 새로고침", "Refresh feed")) }
    }
}
