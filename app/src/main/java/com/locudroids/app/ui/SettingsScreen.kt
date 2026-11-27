package com.locudroids.app.ui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.locudroids.app.ai.Levels
import com.locudroids.app.ai.RideRules
import com.locudroids.app.player.Radio
import com.locudroids.app.player.RideState
import com.locudroids.app.ai.LocalVoices
import com.locudroids.app.data.Announcer
import com.locudroids.app.data.DjSettings
import com.locudroids.app.data.GeminiVoices
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val testStatus by vm.testStatus.collectAsStateWithLifecycle()

    val initial = settings
    if (initial == null) {
        Text("Cargando…", modifier = modifier.padding(24.dp), color = Tech.TextDim)
    } else {
        SettingsForm(
            initial = initial,
            testStatus = testStatus,
            onChange = vm::saveSettings,
            onTest = vm::testDj,
            modifier = modifier,
        )
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TechLabel(title, color = Tech.Cyan)
            content()
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Tech.TextMain)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = Tech.TextDim)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChoiceRow(selected: Boolean, title: String, detail: String, onSelect: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, color = Tech.TextMain)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Tech.TextDim)
        }
    }
}

@Composable
private fun LocalVoicePicker(current: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Voz local: ${LocalVoices.label(current)}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            LocalVoices.all.forEach { (id, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        onSelect(id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun BluetoothSection(draft: DjSettings, edit: ((DjSettings) -> DjSettings) -> Unit) {
    val context = LocalContext.current
    fun hasPermission() = Build.VERSION.SDK_INT < 31 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    fun ignoringBattery(): Boolean =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

    var granted by remember { mutableStateOf(hasPermission()) }
    var unrestricted by remember { mutableStateOf(ignoringBattery()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LifecycleResumeEffect(Unit) {
        granted = hasPermission()
        unrestricted = ignoringBattery()
        onPauseOrDispose { }
    }

    val bonded: List<Pair<String, String>> = if (granted) {
        try {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            adapter?.bondedDevices?.map { it.address to (it.name ?: it.address) }?.sortedBy { it.second.lowercase() }.orEmpty()
        } catch (e: SecurityException) {
            emptyList()
        }
    } else {
        emptyList()
    }

    SectionCard("BLUETOOTH") {
        SwitchRow(
            "Empezar a tocar al conectar",
            "Cuando se conecte uno de los dispositivos que elijas (auto, bocina, audífonos)",
            draft.btAutoPlay,
        ) { v -> edit { it.copy(btAutoPlay = v) } }
        if (draft.btAutoPlay) {
            if (!granted) {
                OutlinedButton(onClick = { launcher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
                    Text("Dar permiso de Bluetooth")
                }
            } else if (bonded.isEmpty()) {
                Text(
                    "No hay dispositivos emparejados. Empareja primero tu auto o bocina en los ajustes de Bluetooth del teléfono.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Tech.TextDim,
                )
            }
            bonded.forEach { (address, name) ->
                val checked = draft.btDevices.any { it.substringBefore('|') == address }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            edit { st ->
                                val without = st.btDevices.filterNot { it.substringBefore('|') == address }.toSet()
                                st.copy(btDevices = if (checked) without else without + "$address|$name")
                            }
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = checked, onCheckedChange = null)
                    Text("  $name", color = Tech.TextMain)
                }
            }
            if (!unrestricted) {
                Text(
                    "Para que arranque con la app cerrada, Android debe permitirle trabajar en segundo plano.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Tech.TextDim,
                )
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }) { Text("Permitir en segundo plano") }
            } else {
                Text("Segundo plano permitido.", style = MaterialTheme.typography.bodySmall, color = Tech.Cyan)
            }
        }
    }
}

@Composable
private fun VoicePicker(current: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Voz: ${GeminiVoices.label(current)}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            GeminiVoices.all.forEach { (name, description) ->
                DropdownMenuItem(
                    text = { Text("$name · $description") },
                    onClick = {
                        onSelect(name)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun NotificationsSection(draft: DjSettings, edit: ((DjSettings) -> DjSettings) -> Unit) {
    val context = LocalContext.current
    fun hasAccess() = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    var access by remember { mutableStateOf(hasAccess()) }
    LifecycleResumeEffect(Unit) {
        access = hasAccess()
        onPauseOrDispose { }
    }
    var pickNotif by remember { mutableStateOf(false) }
    var pickExt by remember { mutableStateOf(false) }

    SectionCard("NOTIFICACIONES Y OTROS REPRODUCTORES") {
        if (!access && (draft.notifEnabled || draft.extEnabled)) {
            Text(
                "Para esto Android pide el permiso \"Acceso a notificaciones\". Como la app no viene de Play Store, " +
                    "primero entra a Info de la app, toca ⋮ y elige \"Permitir ajustes restringidos\"; luego activa Locudroids en la lista.",
                style = MaterialTheme.typography.bodySmall,
                color = Tech.TextDim,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                }) { Text("Info de la app") }
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Dar acceso") }
            }
        } else if (access) {
            Text("Acceso a notificaciones concedido.", style = MaterialTheme.typography.bodySmall, color = Tech.Cyan)
        }

        SwitchRow(
            "Leer notificaciones",
            "El locutor las lee como un flash informativo y baja la música mientras habla",
            draft.notifEnabled,
        ) { v -> edit { it.copy(notifEnabled = v) } }
        if (draft.notifEnabled) {
            OutlinedButton(onClick = { pickNotif = true }) { Text("Elegir apps (${draft.notifApps.size})") }
            SwitchRow(
                "Solo con audífonos o Bluetooth",
                "Para que tus mensajes no suenen en la bocina del teléfono",
                draft.notifOnlyHeadset,
            ) { v -> edit { it.copy(notifOnlyHeadset = v) } }
            SwitchRow(
                "Usar la voz de Gemini",
                "Suena mejor, pero el texto de tus mensajes se envía a Google. Apagado: voz local, el texto no sale del teléfono",
                draft.notifUseGemini,
            ) { v -> edit { it.copy(notifUseGemini = v) } }
        }

        HorizontalDivider(color = Tech.GlassBorder)

        SwitchRow(
            "Locutores en otros reproductores",
            "Comentan la canción que suena en Spotify (u otra app) al cambiar de tema. No mezclan ni analizan su audio",
            draft.extEnabled,
        ) { v ->
            edit {
                val apps = if (v && it.extApps.isEmpty()) setOf("com.spotify.music") else it.extApps
                it.copy(extEnabled = v, extApps = apps)
            }
        }
        if (draft.extEnabled) {
            OutlinedButton(onClick = { pickExt = true }) { Text("Elegir reproductores (${draft.extApps.size})") }
        }
    }

    if (pickNotif) {
        AppPickerDialog(
            title = "Leer notificaciones de…",
            selected = draft.notifApps,
            onDone = { chosen ->
                edit { it.copy(notifApps = chosen) }
                pickNotif = false
            },
            onDismiss = { pickNotif = false },
        )
    }
    if (pickExt) {
        AppPickerDialog(
            title = "Comentar canciones de…",
            selected = draft.extApps,
            onDone = { chosen ->
                edit { it.copy(extApps = chosen) }
                pickExt = false
            },
            onDismiss = { pickExt = false },
        )
    }
}

@Composable
private fun RuleChecks(title: String, rules: Int, onChange: (Int) -> Unit) {
    Text(title, color = Tech.TextMain, fontWeight = FontWeight.Bold)
    listOf(
        RideRules.MSG to "Leer mensajes",
        RideRules.TRAFFIC to "Avisos de tráfico",
        RideRules.SHORT to "Locutor breve (máximo nivel Suave)",
    ).forEach { (bit, label) ->
        val on = RideRules.has(rules, bit)
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onChange(RideRules.toggle(rules, bit, !on)) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = on, onCheckedChange = null)
            Text("  $label", color = Tech.TextMain, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun RideModePicker(current: Int, onSelect: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(-1 to "Automático", 0 to "Ninguno", 1 to "Bici", 2 to "Moto", 3 to "Auto")
    Box {
        OutlinedButton(onClick = { expanded = true }) {
            Text("Modo: ${options.firstOrNull { it.first == current }?.second ?: "Automático"}")
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (value, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = {
                    onSelect(value)
                    expanded = false
                })
            }
        }
    }
}

@Composable
private fun RideSection(draft: DjSettings, edit: ((DjSettings) -> DjSettings) -> Unit) {
    val context = LocalContext.current
    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    fun activityOk() = Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACTIVITY_RECOGNITION)
    fun locationOk() = granted(Manifest.permission.ACCESS_FINE_LOCATION) || granted(Manifest.permission.ACCESS_COARSE_LOCATION)
    fun backgroundOk() = Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun btOk() = Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT)

    var activityGranted by remember { mutableStateOf(activityOk()) }
    var locationGranted by remember { mutableStateOf(locationOk()) }
    var backgroundGranted by remember { mutableStateOf(backgroundOk()) }
    var btGranted by remember { mutableStateOf(btOk()) }
    LifecycleResumeEffect(Unit) {
        activityGranted = activityOk()
        locationGranted = locationOk()
        backgroundGranted = backgroundOk()
        btGranted = btOk()
        onPauseOrDispose { }
    }
    val activityLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { activityGranted = it }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locationGranted = locationOk()
    }
    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { backgroundGranted = it }
    val btLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { btGranted = it }

    val profile by RideState.profile.collectAsStateWithLifecycle()
    var testResult by remember { mutableStateOf<String?>(null) }

    val bonded: List<Pair<String, String>> = if (btGranted) {
        try {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            adapter?.bondedDevices?.map { it.address to (it.name ?: it.address) }?.sortedBy { it.second.lowercase() }.orEmpty()
        } catch (e: SecurityException) {
            emptyList()
        }
    } else {
        emptyList()
    }

    SectionCard("MODO RUTA (BICI, MOTO, AUTO)") {
        Text(
            "Ahora: ${profile.label}. En cada modo eliges qué avisos se dan. El modo se detecta solo, o lo fijas a mano.",
            style = MaterialTheme.typography.bodySmall,
            color = Tech.TextDim,
        )
        RideModePicker(draft.rideManual) { v -> edit { it.copy(rideManual = v) } }

        SwitchRow(
            "Detectar bici y vehículo",
            "Usa la detección de actividad de Google. Distingue bici de vehículo, pero no moto de auto: para la moto elige abajo el casco",
            draft.rideEnabled,
        ) { v -> edit { it.copy(rideEnabled = v) } }
        if (draft.rideEnabled && !activityGranted) {
            OutlinedButton(onClick = { activityLauncher.launch(Manifest.permission.ACTIVITY_RECOGNITION) }) {
                Text("Dar permiso de actividad física")
            }
        }

        Text("Casco o intercomunicador de moto", color = Tech.TextMain)
        if (!btGranted) {
            OutlinedButton(onClick = { btLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) { Text("Dar permiso de Bluetooth") }
        } else if (bonded.isEmpty()) {
            Text("No hay dispositivos emparejados.", style = MaterialTheme.typography.bodySmall, color = Tech.TextDim)
        }
        bonded.forEach { (address, name) ->
            val checked = draft.motoDevices.any { it.substringBefore('|') == address }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        edit { st ->
                            val without = st.motoDevices.filterNot { it.substringBefore('|') == address }.toSet()
                            st.copy(motoDevices = if (checked) without else without + "$address|$name")
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text("  $name", color = Tech.TextMain)
            }
        }

        HorizontalDivider(color = Tech.GlassBorder)
        RuleChecks("Bici", draft.bikeRules) { v -> edit { it.copy(bikeRules = v) } }
        RuleChecks("Moto", draft.motoRules) { v -> edit { it.copy(motoRules = v) } }
        RuleChecks("Auto", draft.carRules) { v -> edit { it.copy(carRules = v) } }

        HorizontalDivider(color = Tech.GlassBorder)
        SwitchRow(
            "Avisos de tráfico",
            "Accidentes, cierres y clima peligroso cerca y por delante, con datos de TomTom",
            draft.trafficEnabled,
        ) { v -> edit { it.copy(trafficEnabled = v) } }
        if (draft.trafficEnabled) {
            OutlinedTextField(
                value = draft.tomtomKey,
                onValueChange = { v -> edit { it.copy(tomtomKey = v.trim()) } },
                label = { Text("Clave de TomTom (developer.tomtom.com)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            if (!locationGranted) {
                OutlinedButton(onClick = {
                    locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }) { Text("Dar permiso de ubicación") }
            } else if (!backgroundGranted) {
                Text(
                    "Para avisar con la pantalla apagada, Android pide ubicación \"todo el tiempo\".",
                    style = MaterialTheme.typography.bodySmall,
                    color = Tech.TextDim,
                )
                OutlinedButton(onClick = { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }) {
                    Text("Permitir ubicación todo el tiempo")
                }
            } else {
                Text("Ubicación permitida.", style = MaterialTheme.typography.bodySmall, color = Tech.Cyan)
            }
            OutlinedButton(onClick = {
                testResult = "Probando…"
                Radio.testTraffic { testResult = it }
            }) { Text("Probar tráfico aquí") }
            testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Tech.TextMain) }
        }
    }
}

@Composable
private fun SettingsForm(
    initial: DjSettings,
    testStatus: String?,
    onChange: (DjSettings) -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf(initial) }
    fun edit(transform: (DjSettings) -> DjSettings) {
        draft = transform(draft)
        onChange(draft)
    }
    fun editAnnouncer(index: Int, transform: (Announcer) -> Announcer) {
        edit { s -> s.copy(announcers = s.announcers.mapIndexed { i, a -> if (i == index) transform(a) else a }) }
    }

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            "AJUSTES",
            modifier = Modifier.padding(start = 4.dp),
            fontWeight = FontWeight.Bold,
            fontSize = 20.sp,
            letterSpacing = 5.sp,
            color = Tech.TextMain,
        )

        SectionCard("PROGRAMA") {
            SwitchRow("Locutores activados", null, draft.djEnabled) { v -> edit { it.copy(djEnabled = v) } }

            Text("¿Qué tanto hablan?", color = Tech.TextMain)
            Levels.all.forEach { info ->
                ChoiceRow(
                    selected = draft.level == info.level,
                    title = "${info.level} · ${info.name}",
                    detail = info.detail,
                ) { edit { it.copy(level = info.level) } }
            }
            Text(
                "Los locutores deducen el ánimo de cada canción y se adaptan: en una balada bajan la voz y no hay mitad de canción.",
                style = MaterialTheme.typography.bodySmall,
                color = Tech.TextDim,
            )
        }

        SectionCard("HUMOR") {
            ChoiceRow(draft.spice == 0, "Picante ligero", "Coqueteo y doble sentido suave") { edit { it.copy(spice = 0) } }
            ChoiceRow(draft.spice == 1, "Doble sentido", "Bromas picantes, groserías muy leves") { edit { it.copy(spice = 1) } }
            ChoiceRow(draft.spice == 2, "Albures fuertes", "Estilo radio nocturna y de cantina (sin contenido explícito)") {
                edit { it.copy(spice = 2) }
            }
        }

        SectionCard("SEGMENTOS") {
            SwitchRow("Anuncios de parodia", "Comerciales falsos con marcas inventadas", draft.segAds) { v ->
                edit { it.copy(segAds = v) }
            }
            SwitchRow("Promos de la estación", "Jingles hablados, concursos y llamadas falsas", draft.segPromos) { v ->
                edit { it.copy(segPromos = v) }
            }
            SwitchRow("Horóscopo", "El horóscopo del día, de broma", draft.segHoroscope) { v ->
                edit { it.copy(segHoroscope = v) }
            }
            SwitchRow("Dedicatorias", "A tus nombres o a oyentes inventados", draft.segDedications) { v ->
                edit { it.copy(segDedications = v) }
            }
            SwitchRow("Noticias breves", "Titulares recientes de tu ciudad (o de México) comentados con ligereza", draft.segNews) { v ->
                edit { it.copy(segNews = v) }
            }
            SwitchRow("Tema, datos y efemérides", "De qué trata la canción y datos del artista; solo si el modelo está seguro de que son ciertos", draft.allowTrivia) { v ->
                edit { it.copy(allowTrivia = v) }
            }
        }

        SectionCard("MEZCLA ENTRE CANCIONES") {
            ChoiceRow(
                draft.mixMode == DjSettings.MIX_OFF,
                "Sin mezcla",
                "Una canción sigue a la otra sin pausa",
            ) { edit { it.copy(mixMode = DjSettings.MIX_OFF) } }
            ChoiceRow(
                draft.mixMode == DjSettings.MIX_CROSSFADE,
                "Fundido (crossfade)",
                "La canción que termina baja mientras entra la siguiente",
            ) { edit { it.copy(mixMode = DjSettings.MIX_CROSSFADE) } }
            ChoiceRow(
                draft.mixMode == DjSettings.MIX_BEAT,
                "Mezcla con ritmo (experimental)",
                "Iguala el tempo y alinea los golpes como un DJ; si no logra medir el ritmo, hace un fundido normal",
            ) { edit { it.copy(mixMode = DjSettings.MIX_BEAT) } }
            if (draft.mixMode != DjSettings.MIX_OFF) {
                Text("Duración del fundido: ${draft.mixSeconds} s", color = Tech.TextMain)
                Slider(
                    value = draft.mixSeconds.toFloat(),
                    onValueChange = { v -> edit { it.copy(mixSeconds = v.roundToInt().coerceIn(2, 12)) } },
                    valueRange = 2f..12f,
                    colors = SliderDefaults.colors(
                        thumbColor = Tech.Cyan,
                        activeTrackColor = Tech.Cyan,
                        inactiveTrackColor = Color(0x33FFFFFF),
                    ),
                )
                if (draft.mixMode == DjSettings.MIX_BEAT) {
                    Text(
                        "Con ritmo el fundido dura al menos 8 s. Funciona mejor si ya analizaste tu música (pestaña ÁNIMO).",
                        style = MaterialTheme.typography.bodySmall,
                        color = Tech.TextDim,
                    )
                }
            }
        }

        BluetoothSection(draft) { t -> edit(t) }

        NotificationsSection(draft) { t -> edit(t) }

        RideSection(draft) { t -> edit(t) }

        SectionCard("BIBLIOTECA") {
            SwitchRow(
                "Analizar mi música al abrir la app",
                "Mide ritmo y energía en el teléfono y pide el ánimo a Gemini; sirve para el DJ por ánimo",
                draft.autoAnalyze,
            ) { v -> edit { it.copy(autoAnalyze = v) } }
        }

        SectionCard("LOCUTORES") {
            draft.announcers.forEachIndexed { index, announcer ->
                if (index > 0) HorizontalDivider(color = Tech.GlassBorder)
                OutlinedTextField(
                    value = announcer.name,
                    onValueChange = { v -> editAnnouncer(index) { it.copy(name = v) } },
                    label = { Text("Locutor ${index + 1}: nombre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                VoicePicker(announcer.voice) { voice -> editAnnouncer(index) { it.copy(voice = voice) } }
                LocalVoicePicker(announcer.localVoice) { id -> editAnnouncer(index) { it.copy(localVoice = id) } }
                OutlinedTextField(
                    value = announcer.persona,
                    onValueChange = { v -> editAnnouncer(index) { it.copy(persona = v) } },
                    label = { Text("Personalidad") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        SectionCard("ESTACIÓN") {
            OutlinedTextField(
                value = draft.stationName,
                onValueChange = { v -> edit { it.copy(stationName = v) } },
                label = { Text("Nombre de la estación") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.listenerName,
                onValueChange = { v -> edit { it.copy(listenerName = v) } },
                label = { Text("Tu nombre") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.greetingsTo,
                onValueChange = { v -> edit { it.copy(greetingsTo = v) } },
                label = { Text("Saludos y dedicatorias para") },
                supportingText = { Text("Nombres separados por comas. Ej.: mamá, los de la oficina, Luis") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.city,
                onValueChange = { v -> edit { it.copy(city = v) } },
                label = { Text("Ciudad para el clima") },
                supportingText = { Text("Ejemplo: Ciudad de México") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionCard("GEMINI") {
            OutlinedTextField(
                value = draft.geminiApiKey,
                onValueChange = { v -> edit { it.copy(geminiApiKey = v) } },
                label = { Text("Clave de API") },
                supportingText = { Text("Se guarda solo en este teléfono. Sin clave, los locutores usan frases fijas.") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.geminiModel,
                onValueChange = { v -> edit { it.copy(geminiModel = v) } },
                label = { Text("Modelo del guion") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = draft.ttsModel,
                onValueChange = { v -> edit { it.copy(ttsModel = v) } },
                label = { Text("Modelo de voz") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionCard("VOCES") {
            Text(
                "Gemini habla primero. Si falla o se acaba la cuota (HTTP 429), Gemini descansa 10 minutos y los locutores " +
                    "usan la voz local del teléfono, sin internet.",
                style = MaterialTheme.typography.bodySmall,
                color = Tech.TextDim,
            )
            Text("Velocidad de la voz local: ${"%.1f".format(draft.speechRate)}x", color = Tech.TextMain)
            Slider(
                value = draft.speechRate,
                onValueChange = { v -> edit { it.copy(speechRate = (v * 10).roundToInt() / 10f) } },
                valueRange = 0.7f..1.5f,
                colors = SliderDefaults.colors(
                    thumbColor = Tech.Cyan,
                    activeTrackColor = Tech.Cyan,
                    inactiveTrackColor = Color(0x33FFFFFF),
                ),
            )
        }

        Button(
            onClick = onTest,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = Tech.Cyan,
                contentColor = Color(0xFF04101A),
            ),
        ) {
            Text("Probar a los locutores")
        }
        if (testStatus != null) {
            Text(testStatus, style = MaterialTheme.typography.bodyMedium, color = Tech.TextMain)
        }
        Spacer(Modifier.height(16.dp))
    }
}
