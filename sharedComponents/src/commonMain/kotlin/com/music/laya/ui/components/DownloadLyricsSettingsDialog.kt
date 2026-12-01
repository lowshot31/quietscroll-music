package com.music.laya.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun DownloadLyricsSettingsDialog(
    language: String, enabled: Boolean, selected: String,
    onEnabled: (Boolean) -> Unit, onLanguage: (String) -> Unit, onDismiss: () -> Unit,
) {
    val ko = language.startsWith("ko")
    val choices = listOf("" to if (ko) "앱 언어 따르기" else "Follow app language",
        "original" to if (ko) "원문 그대로" else "Original",
        "ko" to "한국어", "en" to "English", "ja" to "日本語", "zh-CN" to "简体中文",
        "es" to "Español", "fr" to "Français", "de" to "Deutsch")
    var menu by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (ko) "다운로드 가사" else "Downloaded lyrics") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (ko) "음악과 함께 가사 저장" else "Save lyrics with music", Modifier.weight(1f))
                    Switch(enabled, onEnabled)
                }
                Box {
                    OutlinedButton(onClick = { menu = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(choices.firstOrNull { it.first == selected }?.second ?: selected)
                    }
                    DropdownMenu(menu, onDismissRequest = { menu = false }) {
                        choices.forEach { (tag, name) -> DropdownMenuItem(text = { Text(name) }, onClick = {
                            onLanguage(tag); menu = false
                        }) }
                    }
                }
                Text(if (ko) "선택한 언어를 우선 저장하고, 번역을 가져오지 못하면 원문을 저장해요. 가사가 없어도 음악 파일은 저장돼요."
                    else "Save the preferred language, with original lyrics as fallback. Missing lyrics never prevent saving the music.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(if (ko) "완료" else "Done") } })
}
