package com.music.laya.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.music.laya.data.ChartTrack
import com.music.laya.data.RegionalChart
import com.music.laya.data.RegionalCharts

@Composable
fun RegionalChartSection(language: String, initialCountry: String = "kr", onCountryChange: (String) -> Unit = {},
    onTrack: (ChartTrack) -> Unit, modifier: Modifier = Modifier) {
    val korean = language.startsWith("ko")
    var country by remember { mutableStateOf(initialCountry.takeIf { it in RegionalCharts.countries } ?: "kr") }
    var chart by remember { mutableStateOf<RegionalChart?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }
    LaunchedEffect(country, retry) {
        loading = true; failed = false; chart = null
        RegionalCharts.load(country).fold({ chart = it }, { failed = true })
        loading = false
    }
    val ink = MaterialTheme.colorScheme.onBackground
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(if (korean) "국가별 Top 50" else "Charts around the world", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Apple Music · " + (if (korean) "공개 차트" else "Public chart"), style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = .6f))
            }
            Box {
                OutlinedButton(onClick = { menu = true }) {
                    val name = RegionalCharts.countries.getValue(country)
                    Text(if (korean) name.first else name.second)
                    Icon(Icons.Rounded.ExpandMore, null, Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    RegionalCharts.countries.forEach { (code, name) ->
                        DropdownMenuItem(text = { Text(if (korean) name.first else name.second) },
                            onClick = { country = code; expanded = false; menu = false; onCountryChange(code) })
                    }
                }
            }
        }
        when {
            loading -> Row(Modifier.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(if (korean) "차트를 불러오는 중…" else "Loading chart…", color = ink.copy(alpha = .65f))
            }
            failed -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (korean) "차트에 연결하지 못했어요. 검색은 계속 사용할 수 있어요." else "Chart unavailable. You can still search for music.",
                    modifier = Modifier.weight(1f), color = ink.copy(alpha = .65f))
                TextButton(onClick = { retry++ }) { Text(if (korean) "다시 시도" else "Retry") }
            }
            else -> {
                val tracks = chart?.tracks.orEmpty()
                BoxWithConstraints {
                    val columns = if (maxWidth >= 820.dp) 3 else if (maxWidth >= 500.dp) 2 else 1
                    val shown = tracks.take(if (expanded) 50 else 6)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        shown.chunked(columns).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                row.forEach { track ->
                                    Surface(onClick = { onTrack(track) }, color = ink.copy(alpha = .035f),
                                        shape = RoundedCornerShape(14.dp), modifier = Modifier.weight(1f)) {
                                        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(track.rank.toString(), modifier = Modifier.width(22.dp), color = ink.copy(alpha = .6f))
                                            AsyncImage(track.artwork, null, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Text(track.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                                Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = ink.copy(alpha = .65f))
                                            }
                                        }
                                    }
                                }
                                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
                if (tracks.size > 6) TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) { if (korean) "접기" else "Show less" } else { if (korean) "Top 50 모두 보기" else "Show Top 50" })
                }
                chart?.updated?.takeIf { it.isNotBlank() }?.let {
                    Text((if (korean) "차트 갱신 " else "Chart updated ") + it.take(10), style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = .5f))
                }
            }
        }
    }
}
