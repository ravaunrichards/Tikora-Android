package com.tikora.app

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class NativeSettingsItem(
    val title: String,
    val description: String,
    val systemAction: String? = null,
    val destinationTab: String? = null,
    val unavailableReason: String? = null,
)
private data class NativeSettingsGroup(val title: String, val description: String, val items: List<NativeSettingsItem>)
private data class NativeBatterySnapshot(
    val levelPercent: Int?,
    val status: String,
    val condition: String,
    val temperatureCelsius: Double?,
    val voltageMillivolts: Int?,
    val currentMilliamps: Int?,
)

private fun openNativeSystemSettings(context: Context, action: String) {
    val intent = when (action) {
        "mobile_data" -> Intent("android.settings.DATA_USAGE_SETTINGS")
        "data_roaming" -> Intent("android.settings.DATA_ROAMING_SETTINGS")
        "network_selection", "wifi_calling", "carrier_services" -> Intent("android.settings.NETWORK_OPERATOR_SETTINGS")
        "my_number" -> Intent("android.settings.DEVICE_INFO_SETTINGS")
        "mobile_network" -> Intent("android.settings.APN_SETTINGS")
        "sim_pin", "security" -> Intent("android.settings.SECURITY_SETTINGS")
        "esim" -> Intent("android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS")
        "battery", "battery_usage" -> Intent(Settings.ACTION_SETTINGS)
        "home" -> Intent("android.settings.HOME_SETTINGS")
        "search" -> Intent("android.settings.SEARCH_SETTINGS")
        "wifi" -> Intent("android.settings.WIFI_SETTINGS")
        "bluetooth" -> Intent("android.settings.BLUETOOTH_SETTINGS")
        "hotspot" -> Intent("android.settings.TETHER_SETTINGS")
        "display" -> Intent("android.settings.DISPLAY_SETTINGS")
        "sound", "headphone_safety" -> Intent("android.settings.SOUND_SETTINGS")
        "accessibility" -> Intent("android.settings.ACCESSIBILITY_SETTINGS")
        "captioning" -> Intent("android.settings.CAPTIONING_SETTINGS")
        "accessories" -> Intent("android.settings.CONNECTED_DEVICE_SETTINGS")
        "emergency_sos" -> Intent("android.settings.SAFETY_CENTER")
        "focus" -> Intent("android.settings.ZEN_MODE_SETTINGS")
        "location" -> Intent("android.settings.LOCATION_SOURCE_SETTINGS")
        "apps" -> Intent("android.settings.MANAGE_APPLICATIONS_SETTINGS")
        else -> Intent(Settings.ACTION_SETTINGS)
    }
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        try {
            context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Toast.makeText(context, "Android could not open that settings screen on this device.", Toast.LENGTH_LONG).show()
        }
    }
}

private fun readNativeBatterySnapshot(context: Context): NativeBatterySnapshot? {
    return try {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return null
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val level = if (rawLevel >= 0 && scale > 0) ((rawLevel * 100f) / scale).toInt() else null
        val statusCode = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val healthCode = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
        val status = when (statusCode) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            else -> "Unavailable"
        }
        val condition = when (healthCode) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Critical"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over voltage"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Reported failure"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unavailable"
        }
        val temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, Int.MIN_VALUE)
        val current = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        NativeBatterySnapshot(
            levelPercent = level,
            status = status,
            condition = condition,
            temperatureCelsius = if (temperature != Int.MIN_VALUE) temperature / 10.0 else null,
            voltageMillivolts = voltage.takeIf { it > 0 },
            currentMilliamps = current.takeIf { it != Int.MIN_VALUE }?.div(1000),
        )
    } catch (_: Exception) { null }
}

private val nativeSettingsGroups = listOf(
    NativeSettingsGroup("Personal information and account", "Your existing TIKORA identity and profile.", listOf(
        NativeSettingsItem("Personal information", "Open your TIKORA profile and edit your name, username and bio.", destinationTab = "PROFILE"),
        NativeSettingsItem("Sign-in & security", "Open your profile/account session; use Android security settings for device biometrics.", destinationTab = "PROFILE"),
        NativeSettingsItem("Legacy contact", "Legacy Contact management is available through the TIKORA account experience, not this native client.", unavailableReason = "Open TIKORA on the web to manage your Legacy Contact."),
    )),
    NativeSettingsGroup("Payment and shipping", "Existing TIKORA checkout and marketplace services.", listOf(
        NativeSettingsItem("Payment methods and billing", "The native Android wallet and payment-method manager are not implemented yet.", unavailableReason = "Use the existing TIKORA Wallet and checkout."),
        NativeSettingsItem("Shipping addresses and orders", "The native Marketplace buyer centre is not implemented yet.", unavailableReason = "Use the existing TIKORA Marketplace."),
    )),
    NativeSettingsGroup("Cloud, family and device safety", "Cloud accounts, family controls and device-finding services require separate supported services.", listOf(
        NativeSettingsItem("iCloud storage", "iCloud is an Apple service and is not an Android storage provider.", unavailableReason = "TIKORA does not ask for Apple ID credentials."),
        NativeSettingsItem("Family", "Native TIKORA Family groups, guardian roles and supervised accounts are not enabled.", unavailableReason = "Family management is not active in this native app."),
        NativeSettingsItem("Find my device", "Remote TIKORA locate, ring and lost-device services are not enabled.", unavailableReason = "Use the device manufacturer's official Find My Device service."),
        NativeSettingsItem("Files", "The full native TIKORA file browser is not implemented in this client.", unavailableReason = "Use the existing TIKORA media and file experience."),
    )),
    NativeSettingsGroup("Mobile services and SIM", "Android and your mobile carrier own these controls. Some options are hidden or restricted by carrier privileges.", listOf(
        NativeSettingsItem("Mobile data", "Open mobile data and usage controls.", systemAction = "mobile_data"),
        NativeSettingsItem("Track data usage", "Review carrier data counters and available warnings/limits.", systemAction = "mobile_data"),
        NativeSettingsItem("Mobile data roaming", "Review roaming settings and carrier charges before enabling data roaming.", systemAction = "data_roaming"),
        NativeSettingsItem("Network selection", "Open operator selection when Android and your carrier expose it.", systemAction = "network_selection"),
        NativeSettingsItem("My number", "View device and SIM information when the carrier exposes a phone number.", systemAction = "my_number"),
        NativeSettingsItem("Wi-Fi calling", "Open carrier calling preferences where supported.", systemAction = "wifi_calling"),
        NativeSettingsItem("Mobile data network and APN", "Open APN and mobile network settings. Editing may be restricted.", systemAction = "mobile_network"),
        NativeSettingsItem("Network provider services", "Open carrier and operator settings.", systemAction = "carrier_services"),
        NativeSettingsItem("SIM PIN", "Open device SIM/security settings. TIKORA never reads or stores the SIM PIN.", systemAction = "sim_pin"),
        NativeSettingsItem("Add eSIM", "Open eSIM profile management where Android, device and carrier support it.", systemAction = "esim"),
    )),
    NativeSettingsGroup("Battery and charging", "Only current values exposed by Android are displayed. Detailed history remains in device settings.", listOf(
        NativeSettingsItem("Battery usage and graphs", "Open device Settings, then select Battery for manufacturer-specific usage graphs.", systemAction = "battery_usage"),
        NativeSettingsItem("Battery health and charging", "Review current battery status and manufacturer charging settings.", systemAction = "battery"),
    )),
    NativeSettingsGroup("Accessibility", "In-app preferences are saved on this device. System services remain under Android.", listOf(
        NativeSettingsItem("Vision", "Adjust TIKORA font scaling and high contrast."),
        NativeSettingsItem("Physical and motor", "Increase TIKORA touch targets for easier one-hand operation."),
        NativeSettingsItem("Reduce motion", "Open Android accessibility settings for system motion and animation preferences.", systemAction = "accessibility"),
        NativeSettingsItem("Hearing", "Open Android caption and hearing accessibility settings.", systemAction = "captioning"),
        NativeSettingsItem("Speech", "Open Android accessibility services for speech and voice access.", systemAction = "accessibility"),
        NativeSettingsItem("Accessories", "Open Bluetooth and connected accessory settings.", systemAction = "accessories"),
    )),
    NativeSettingsGroup("General and app experience", "Shortcuts to TIKORA features and supported device settings.", listOf(
        NativeSettingsItem("General", "Review this Settings screen."),
        NativeSettingsItem("Composition", "Open TIKORA's native publishing and capture screen.", destinationTab = "CREATE"),
        NativeSettingsItem("Display and brightness", "Open Android system display and brightness controls.", systemAction = "display"),
        NativeSettingsItem("Fonts", "Adjust TIKORA in-app text scaling."),
        NativeSettingsItem("Home screen and app library", "Choose the Android Home app where supported; launcher app-library layout remains launcher-controlled.", systemAction = "home"),
        NativeSettingsItem("Search", "Open TIKORA discovery and search.", destinationTab = "DISCOVER"),
        NativeSettingsItem("Focus", "Open Android Do Not Disturb and focus settings.", systemAction = "focus"),
        NativeSettingsItem("Headphone safety", "Open sound and headphone controls where available.", systemAction = "headphone_safety"),
        NativeSettingsItem("Face ID and passcode", "Open Android security and biometrics. TIKORA never changes the device passcode.", systemAction = "security"),
        NativeSettingsItem("Emergency SOS", "Open Android Safety and Emergency settings. This does not call emergency services.", systemAction = "emergency_sos"),
        NativeSettingsItem("FaceTime / video calling", "Native TIKORA voice/video calling is not implemented in this client yet.", unavailableReason = "Use the currently supported TIKORA calling experience."),
    )),
)

@Composable
fun NativeSettingsDeviceScreen(onNavigateTab: (String) -> Unit, appLockEnabled: Boolean, onToggleAppLock: (Boolean) -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("tikora_native_accessibility", Context.MODE_PRIVATE) }
    var fontScale by remember { mutableStateOf(preferences.getFloat("font_scale", 1f)) }
    var highContrast by remember { mutableStateOf(preferences.getBoolean("high_contrast", false)) }
    var largeTouchTargets by remember { mutableStateOf(preferences.getBoolean("large_touch_targets", false)) }
    var battery by remember { mutableStateOf(readNativeBatterySnapshot(context)) }
    val density = LocalDensity.current
    val scaledDensity = remember(density, fontScale) { androidx.compose.ui.unit.Density(density.density, density.fontScale * fontScale) }

    CompositionLocalProvider(LocalDensity provides scaledDensity) {
        val primaryText = if (highContrast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
        val cardColor = if (highContrast) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("TIKORA SETTINGS", color = MaterialTheme.colorScheme.secondary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("Settings & Device Hub", color = primaryText, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Text("Account, accessibility and your phone's genuine system controls.", color = primaryText.copy(alpha = 0.72f), fontSize = 12.sp)
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = cardColor), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("TIKORA app lock", color = primaryText, fontWeight = FontWeight.Bold)
                        Text("Require a strong biometric whenever TIKORA returns to the foreground; Android 11+ also supports the secure device-credential fallback.", color = primaryText.copy(alpha = 0.72f), fontSize = 11.sp)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (appLockEnabled) "App lock enabled" else "App lock disabled", color = primaryText, fontSize = 12.sp)
                            Switch(checked = appLockEnabled, onCheckedChange = onToggleAppLock)
                        }
                        Text("This protects the TIKORA app only. It does not change your device passcode, biometric enrollment or operating-system lock screen.", color = primaryText.copy(alpha = 0.72f), fontSize = 10.sp)
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = cardColor), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text("Battery snapshot", color = primaryText, fontWeight = FontWeight.Bold)
                                Text("Android-reported current values", color = primaryText.copy(alpha = 0.72f), fontSize = 11.sp)
                            }
                            OutlinedButton(onClick = { battery = readNativeBatterySnapshot(context) }) { Text("Refresh") }
                        }
                        if (battery == null) {
                            Text("Battery telemetry is unavailable on this device.", color = primaryText.copy(alpha = 0.72f), fontSize = 11.sp)
                        } else {
                            Text("Charge: " + (battery?.levelPercent?.let { it.toString() + "%" } ?: "Unavailable"), color = primaryText)
                            Text("Power: " + (battery?.status ?: "Unavailable"), color = primaryText)
                            Text("Condition: " + (battery?.condition ?: "Unavailable"), color = primaryText)
                            Text("Temperature: " + (battery?.temperatureCelsius?.let { it.toString() + " °C" } ?: "Unavailable"), color = primaryText)
                            Text("Voltage: " + (battery?.voltageMillivolts?.let { it.toString() + " mV" } ?: "Unavailable"), color = primaryText)
                            Text("Current: " + (battery?.currentMilliamps?.let { it.toString() + " mA" } ?: "Unavailable"), color = primaryText)
                        }
                        Text("Android's condition flag is not a battery wear/lifespan percentage. Detailed usage graphs and charging-health diagnostics vary by device.", color = primaryText.copy(alpha = 0.72f), fontSize = 10.sp)
                        OutlinedButton(onClick = { openNativeSystemSettings(context, "battery_usage") }) { Text("Open device Settings for Battery") }
                    }
                }
            }
            items(nativeSettingsGroups) { group ->
                Card(colors = CardDefaults.cardColors(containerColor = cardColor), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Text(group.title, color = primaryText, fontWeight = FontWeight.Bold)
                        Text(group.description, color = primaryText.copy(alpha = 0.72f), fontSize = 10.sp)
                        group.items.forEach { item ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(item.title, color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text(item.description, color = primaryText.copy(alpha = 0.72f), fontSize = 10.sp)
                                when {
                                    item.destinationTab != null -> OutlinedButton(
                                        onClick = { onNavigateTab(item.destinationTab) },
                                        modifier = Modifier.fillMaxWidth().then(if (largeTouchTargets) Modifier.heightIn(min = 52.dp) else Modifier),
                                    ) { Text("Open TIKORA") }
                                    item.systemAction != null -> OutlinedButton(
                                        onClick = { openNativeSystemSettings(context, item.systemAction) },
                                        modifier = Modifier.fillMaxWidth().then(if (largeTouchTargets) Modifier.heightIn(min = 52.dp) else Modifier),
                                    ) { Text("Open device settings") }
                                    item.unavailableReason != null -> Text(item.unavailableReason, color = MaterialTheme.colorScheme.secondary, fontSize = 10.sp)
                                }
                            }
                        }
                        if (group.title == "Accessibility") {
                            Spacer(Modifier.height(4.dp))
                            Text("Vision", color = primaryText, fontWeight = FontWeight.Bold)
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("High contrast", color = primaryText, fontSize = 12.sp)
                                Switch(checked = highContrast, onCheckedChange = {
                                    highContrast = it
                                    preferences.edit().putBoolean("high_contrast", it).apply()
                                })
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Larger touch targets", color = primaryText, fontSize = 12.sp)
                                Switch(checked = largeTouchTargets, onCheckedChange = {
                                    largeTouchTargets = it
                                    preferences.edit().putBoolean("large_touch_targets", it).apply()
                                })
                            }
                            Text("Text size", color = primaryText, fontSize = 12.sp)
                            Slider(
                                value = fontScale,
                                onValueChange = { fontScale = it },
                                onValueChangeFinished = { preferences.edit().putFloat("font_scale", fontScale).apply() },
                                valueRange = 1f..1.3f,
                            )
                            Text("Text scale: " + (fontScale * 100).toInt().toString() + "%", color = primaryText.copy(alpha = 0.72f), fontSize = 10.sp)
                        }
                    }
                }
            }
            item {
                Text("Unsupported carrier options may open a general Android settings page. TIKORA does not change SIM PINs, activate roaming, provision eSIMs, alter device passcodes or place emergency calls.", color = primaryText.copy(alpha = 0.72f), fontSize = 10.sp, modifier = Modifier.padding(bottom = 20.dp))
            }
        }
    }
}
