package com.unplugged.ui.wizard

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.unplugged.model.FlashState
import com.unplugged.model.FlashViewModel

@Composable
fun WizardScreen(viewModel: FlashViewModel) {
    val state by viewModel.state.collectAsState()
    val logEntries by viewModel.log.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        AnimatedContent(targetState = state, label = "wizard") { currentState ->
            when (currentState) {
                is FlashState.Welcome -> WelcomeStep(
                    onStart = {
                        viewModel.loadProfiles()
                        viewModel.advanceTo(FlashState.HotspotSetup)
                    }
                )
                is FlashState.HotspotSetup -> HotspotSetupStep(
                    onReady = { viewModel.advanceTo(FlashState.PreparePlug) }
                )
                is FlashState.PreparePlug -> PreparePlugStep(
                    onReady = { viewModel.startExploit() }
                )
                is FlashState.ConnectingToPlug -> StatusStep(
                    title = "Connecting to Plug",
                    message = "Select the SmartLife network in the popup...",
                    showProgress = true
                )
                is FlashState.ExploitRunning -> StatusStep(
                    title = "Running Exploit",
                    message = currentState.status,
                    showProgress = true
                )
                is FlashState.PowerCycleAgain -> PowerCycleStep(
                    onReady = { viewModel.verifyAndReconfigure() }
                )
                is FlashState.VerifyAndReconfigure -> StatusStep(
                    title = "Verifying Exploit",
                    message = "Select the A- network in the popup to confirm exploit success...",
                    showProgress = true
                )
                is FlashState.TurnOnHotspot -> TurnOnHotspotStep(
                    onReady = { viewModel.startFlashing() }
                )
                is FlashState.Flashing -> FlashingStep(
                    progress = currentState.progress,
                    status = currentState.status
                )
                is FlashState.Complete -> CompleteStep()
                is FlashState.Error -> ErrorStep(
                    message = currentState.message,
                    onRetry = currentState.retryFrom?.let { retryState ->
                        { viewModel.advanceTo(retryState) }
                    }
                )
            }
        }

        // Debug log at bottom
        if (logEntries.isNotEmpty()) {
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                "Log",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                logEntries.forEach { entry ->
                    Text(
                        entry,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }
        }
    }
}

@Composable
private fun WelcomeStep(onStart: () -> Unit) {
    StepLayout {
        Text(
            "unplugged",
            style = MaterialTheme.typography.headlineLarge.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "Cloud-free smart plug flasher",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text("Flash custom firmware onto your Eightree ET01 smart plug for direct local Alexa control. No cloud, no hub, no soldering.")
        Spacer(modifier = Modifier.height(32.dp))
        ActionButton("Get Started", onClick = onStart)
    }
}

@Composable
private fun HotspotSetupStep(onReady: () -> Unit) {
    StepLayout {
        StepTitle("Configure Your Hotspot")
        Spacer(modifier = Modifier.height(16.dp))
        Text("Go to Settings > Connections > Mobile Hotspot and set:")
        Spacer(modifier = Modifier.height(12.dp))
        ConfigItem("Network name", "cloudcutterflash")
        ConfigItem("Password", "abcdabcd")
        ConfigItem("Band", "2.4 GHz")
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            "Don't turn it on yet — we'll tell you when.",
            color = MaterialTheme.colorScheme.secondary
        )
        Spacer(modifier = Modifier.height(24.dp))
        ActionButton("I've configured my hotspot", onClick = onReady)
    }
}

@Composable
private fun PreparePlugStep(onReady: () -> Unit) {
    StepLayout {
        StepTitle("Prepare Your Plug")
        Spacer(modifier = Modifier.height(16.dp))
        Text("Power cycle your plug 6 times:")
        Spacer(modifier = Modifier.height(8.dp))
        Text("  1 sec on, 1 sec off, repeat 6 times", fontFamily = FontFamily.Monospace)
        Spacer(modifier = Modifier.height(12.dp))
        Text("The plug should start slow-blinking, indicating it's in AP pairing mode.")
        Spacer(modifier = Modifier.height(24.dp))
        ActionButton("My plug is blinking", onClick = onReady)
    }
}

@Composable
private fun PowerCycleStep(onReady: () -> Unit) {
    StepLayout {
        StepTitle("Power Cycle Again")
        Spacer(modifier = Modifier.height(16.dp))
        Text("Exploit payload sent! Now power cycle the plug once more to reboot it into AP mode.")
        Spacer(modifier = Modifier.height(12.dp))
        Text("Wait for it to start blinking again.")
        Spacer(modifier = Modifier.height(24.dp))
        ActionButton("My plug is blinking again", onClick = onReady)
    }
}

@Composable
private fun TurnOnHotspotStep(onReady: () -> Unit) {
    StepLayout {
        StepTitle("Turn On Your Hotspot")
        Spacer(modifier = Modifier.height(16.dp))
        Text("The plug has been told to connect to your hotspot. Now turn it on:")
        Spacer(modifier = Modifier.height(12.dp))
        Text("Settings > Connections > Mobile Hotspot > ON")
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            "The plug will connect automatically within a few seconds.",
            color = MaterialTheme.colorScheme.secondary
        )
        Spacer(modifier = Modifier.height(24.dp))
        ActionButton("Hotspot is on", onClick = onReady)
    }
}

@Composable
private fun FlashingStep(progress: Int, status: String) {
    StepLayout {
        StepTitle("Flashing Firmware")
        Spacer(modifier = Modifier.height(24.dp))
        LinearProgressIndicator(
            progress = { progress / 100f },
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(status)
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            "Do not turn off the plug or hotspot.",
            color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
        )
    }
}

@Composable
private fun CompleteStep() {
    StepLayout {
        StepTitle("Done!")
        Spacer(modifier = Modifier.height(16.dp))
        Text("Your plug is now running OpenBeken firmware.")
        Spacer(modifier = Modifier.height(12.dp))
        Text("Next steps:")
        Spacer(modifier = Modifier.height(8.dp))
        Text("1. Turn off your hotspot")
        Text("2. The plug will create its own WiFi AP")
        Text("3. Connect to it and open http://192.168.4.1")
        Text("4. Configure your home WiFi in the web UI")
        Text("5. Open the Alexa app and discover devices")
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            "Your plug will appear as a WeMo switch in Alexa.",
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun ErrorStep(message: String, onRetry: (() -> Unit)?) {
    StepLayout {
        StepTitle("Something went wrong")
        Spacer(modifier = Modifier.height(16.dp))
        Text(message, color = MaterialTheme.colorScheme.error)
        if (onRetry != null) {
            Spacer(modifier = Modifier.height(24.dp))
            ActionButton("Retry", onClick = onRetry)
        }
    }
}

@Composable
private fun StatusStep(title: String, message: String, showProgress: Boolean) {
    StepLayout {
        StepTitle(title)
        Spacer(modifier = Modifier.height(24.dp))
        if (showProgress) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            Spacer(modifier = Modifier.height(16.dp))
        }
        Text(message)
    }
}

// --- Reusable components ---

@Composable
private fun StepLayout(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        content = content
    )
}

@Composable
private fun StepTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun ActionButton(text: String, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        )
    ) {
        Text(text, modifier = Modifier.padding(vertical = 4.dp))
    }
}

@Composable
private fun ConfigItem(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
        Text(
            value,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

@Composable
private fun Text(text: String, fontFamily: FontFamily? = null, fontWeight: FontWeight? = null, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    androidx.compose.material3.Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge.let {
            if (fontFamily != null) it.copy(fontFamily = fontFamily) else it
        }.let {
            if (fontWeight != null) it.copy(fontWeight = fontWeight) else it
        },
        color = color
    )
}
