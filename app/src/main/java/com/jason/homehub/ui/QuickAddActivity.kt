package com.jason.homehub.ui

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jason.homehub.data.HubGatewayClient
import com.jason.homehub.data.HubPrefs
import com.jason.homehub.widget.HubWidgetCoordinator
import kotlinx.coroutines.launch

class QuickAddActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = HubPrefs(this)
        val client = HubGatewayClient(this, prefs)

        setContent {
            HomeHubTheme(themeMode = HubThemeMode.fromPref(prefs.themeMode), syncSystemBars = false) {
                val scope = rememberCoroutineScope()
                val focusRequester = remember { FocusRequester() }
                var title by remember { mutableStateOf("") }
                var priority by remember { mutableIntStateOf(2) }
                var focusNow by remember { mutableStateOf(false) }
                var busy by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { finish() }
                        .padding(20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        color = CardBg,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, LineColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) {},
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("中枢 · 快速记入", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = InkColor)
                            OutlinedTextField(
                                value = title,
                                onValueChange = { title = it },
                                label = { Text("待办标题") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1 to "高", 2 to "普通", 3 to "低").forEach { (p, label) ->
                                    FilterChip(selected = priority == p, onClick = { priority = p }, label = { Text(label) })
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { focusNow = !focusNow }) {
                                Checkbox(checked = focusNow, onCheckedChange = { focusNow = it })
                                Text("立即锁定为今日 NOW", fontSize = 13.sp, color = InkColor)
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(onClick = { finish() }) { Text("取消", color = MutedColor) }
                                Button(
                                    onClick = {
                                        val clean = title.trim()
                                        if (clean.isEmpty()) return@Button
                                        scope.launch {
                                            busy = true
                                            client.quickAdd(clean, focusNow = focusNow, priority = priority)
                                                .onSuccess {
                                                    HubWidgetCoordinator.renderAllFromCache(this@QuickAddActivity)
                                                    Toast.makeText(this@QuickAddActivity, "已记入中枢", Toast.LENGTH_SHORT).show()
                                                    finish()
                                                }
                                                .onFailure {
                                                    Toast.makeText(this@QuickAddActivity, it.message ?: "记入失败", Toast.LENGTH_LONG).show()
                                                }
                                            busy = false
                                        }
                                    },
                                    enabled = !busy && title.isNotBlank(),
                                    colors = ButtonDefaults.buttonColors(containerColor = NavyAccent),
                                ) { Text(if (busy) "提交中..." else "记入") }
                            }
                        }
                    }
                }
            }
        }
    }
}
