package com.github.tvbox.osc.player.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.tvbox.osc.player.imagesearch.ReverseImageApi

/**
 * 1.94 二合一：SauceNAO Key 输入行，播放页识图弹窗和分享识图页共用。
 * Key 在 saucenao.com 免费注册就有（免费每天 200 次）；填了找图出处多
 * 一个源，不填只用 IQDB。改完点保存立刻生效，下次搜就用上。
 */
@Composable
fun SauceNaoKeyRow() {
    var key by remember { mutableStateOf(ReverseImageApi.sauceNaoKey()) }
    var saved by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (ReverseImageApi.sauceNaoKey().isBlank()) {
                "SauceNAO 没填 Key，只用了 IQDB"
            } else {
                "SauceNAO Key 已填，找图多一个源"
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = MaterialTheme.typography.bodySmall.fontSize,
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = key,
                onValueChange = { key = it; saved = false },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text(text = "SauceNAO Key（可选）") },
                textStyle = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = {
                ReverseImageApi.setSauceNaoKey(key)
                saved = true
            }) {
                Text(text = "保存")
            }
        }
        if (saved) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "已保存，下次搜就用上",
                color = MaterialTheme.colorScheme.primary,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
            )
        }
    }
}
