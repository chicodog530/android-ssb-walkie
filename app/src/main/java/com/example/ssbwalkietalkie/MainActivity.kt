package com.example.ssbwalkietalkie

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private var engine: AudioEngine? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        
        val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        val prefs = getSharedPreferences("SSB_Prefs", Context.MODE_PRIVATE)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = Color(0xFF111111))) {
                WalkieTalkieApp(prefs)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        engine?.disconnect()
    }

    @Composable
    fun WalkieTalkieApp(prefs: android.content.SharedPreferences) {
        var ip by remember { mutableStateOf(prefs.getString("IP", "192.168.1.100") ?: "192.168.1.100") }
        var port by remember { mutableStateOf(prefs.getString("PORT", "7373") ?: "7373") }
        var isConnected by remember { mutableStateOf(false) }
        var isTransmitting by remember { mutableStateOf(false) }
        var audioLevel by remember { mutableStateOf(0f) }

        LaunchedEffect(Unit) {
            engine = AudioEngine(
                onStateChange = { connected, tx ->
                    isConnected = connected
                    isTransmitting = tx
                },
                onLevel = { level ->
                    audioLevel = level
                }
            )
        }

        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("SSB Walkie-Talkie", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Spacer(Modifier.height(32.dp))

                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it },
                    label = { Text("PC IP Address") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isConnected
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it },
                    label = { Text("Port") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isConnected
                )
                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = {
                        if (isConnected) {
                            engine?.disconnect()
                        } else {
                            prefs.edit().putString("IP", ip.trim()).putString("PORT", port.trim()).apply()
                            val sanitizedIp = ip.trim()
                            val p = port.trim().toIntOrNull() ?: 7373
                            engine?.connect(sanitizedIp, p)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isConnected) Color(0xFFD32F2F) else Color(0xFF388E3C)
                    )
                ) {
                    Text(if (isConnected) "DISCONNECT" else "CONNECT", fontWeight = FontWeight.Bold)
                }

                Spacer(Modifier.height(48.dp))

                val statusText = when {
                    !isConnected -> "OFFLINE"
                    isTransmitting -> "TRANSMITTING (TX)"
                    else -> "RECEIVING (RX)"
                }
                val statusColor = when {
                    !isConnected -> Color.Gray
                    isTransmitting -> Color(0xFFE53935)
                    else -> Color(0xFF43A047)
                }

                Text(statusText, color = statusColor, fontWeight = FontWeight.Bold, fontSize = 20.sp)

                Spacer(Modifier.height(16.dp))

                // Audio Level Indicator
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF222222))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(audioLevel.coerceIn(0f, 1f))
                            .fillMaxHeight()
                            .background(statusColor)
                    )
                }

                Spacer(Modifier.weight(1f))

                // PTT Button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(160.dp)
                        .clip(CircleShape)
                        .background(if (isConnected) (if (isTransmitting) Color(0xFFE53935) else Color(0xFF1E88E5)) else Color.DarkGray)
                        .pointerInput(isConnected) {
                            if (!isConnected) return@pointerInput
                            awaitEachGesture {
                                awaitFirstDown()
                                engine?.setPtt(true)
                                waitForUpOrCancellation()
                                engine?.setPtt(false)
                            }
                        }
                ) {
                    Text(
                        "PTT",
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}
