package com.mhx.panel

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mhx.panel.overlay.FloatingOverlayService
import com.mhx.panel.ui.MhxViewModel
import com.mhx.panel.ui.theme.MhxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MhxTheme {
                val vm: MhxViewModel = viewModel()
                val state by vm.state.collectAsState()
                Surface(Modifier.fillMaxSize(), color = Color(0xFF07111D)) {
                    Column(
                        Modifier.fillMaxSize().background(
                            Brush.verticalGradient(listOf(Color(0xFF10283A), Color(0xFF07111D)))
                        ).padding(22.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("MHX PANEL", style = MaterialTheme.typography.headlineMedium, color = Color.White)
                                Text("ROOT UTILITY • CLOUD CONTROL", color = Color(0xFF35D9F5), style = MaterialTheme.typography.labelSmall)
                            }
                            Text("◆", color = Color(0xFFFF743D), style = MaterialTheme.typography.headlineLarge)
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF142638)), shape = RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("License access", color = Color.White, style = MaterialTheme.typography.titleLarge)
                                OutlinedTextField(
                                    value = state.licenseKey,
                                    onValueChange = vm::onKeyChanged,
                                    label = { Text("License key") },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true
                                )
                                Button(onClick = vm::validateLicense, modifier = Modifier.fillMaxWidth()) {
                                    Text(if (state.loading) "Checking…" else "GET CONFIRM")
                                }
                                Text(state.message, color = Color(0xFF9DB5C8))
                                Text("Tier: ${state.tier ?: "Not activated"}", color = Color(0xFF35D9F5))
                            }
                        }
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF142638)), shape = RoundedCornerShape(22.dp)) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Floating utility", color = Color.White, style = MaterialTheme.typography.titleLarge)
                                Text("Overlay controls require the Android display-over-other-apps permission.", color = Color(0xFF9DB5C8))
                                Button(
                                    onClick = {
                                        if (!Settings.canDrawOverlays(this@MainActivity)) {
                                            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                                        } else if (state.tier != null) {
                                            startForegroundService(Intent(this@MainActivity, FloatingOverlayService::class.java))
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("START FLOATING PANEL") }
                                OutlinedButton(
                                    onClick = { stopService(Intent(this@MainActivity, FloatingOverlayService::class.java)) },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("STOP") }
                            }
                        }
                        Text("Managed-file root operations are restricted to the MHX app-managed directory.", color = Color(0xFF7892A8), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
