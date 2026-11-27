package com.locudroids.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.locudroids.app.data.BrowserState
import com.locudroids.app.data.NetSource
import com.locudroids.app.data.NetType
import com.locudroids.app.data.Song

/** Pestaña RED: servidores de música (WebDAV, web, FTP) y su explorador de carpetas. */
@Composable
fun NetTab(
    vm: MainViewModel,
    browser: BrowserState,
    currentId: String?,
    actionsFor: (Song) -> List<SongAction>,
    modifier: Modifier = Modifier,
) {
    val sources by vm.netSources.collectAsStateWithLifecycle()
    val selectedId by vm.netSelected.collectAsStateWithLifecycle()
    val scan by vm.netScan.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<NetSource?>(null) }
    var adding by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<NetSource?>(null) }

    val selected = sources.firstOrNull { it.id == selectedId }

    Column(modifier) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            sources.forEach { src ->
                if (src.id == selectedId) {
                    Button(
                        onClick = { vm.selectNetSource(src.id) },
                        colors = ButtonDefaults.buttonColors(containerColor = Tech.Cyan, contentColor = Color(0xFF04101A)),
                    ) { Text(src.name) }
                } else {
                    OutlinedButton(onClick = { vm.selectNetSource(src.id) }) { Text(src.name) }
                }
            }
            OutlinedButton(onClick = { adding = true }) { Text("＋ Servidor") }
        }

        if (scan.message != null || scan.sourceId != null) {
            val text = if (scan.sourceId != null) "Buscando música… ${scan.found} canciones" else scan.message.orEmpty()
            Text(
                text,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Tech.TextMain,
            )
        }

        if (selected == null) {
            Column(
                Modifier
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Música en red", style = MaterialTheme.typography.titleMedium, color = Tech.TextMain)
                Text(
                    "Agrega un servidor y reproduce su música por streaming, sin copiarla al teléfono. " +
                        "Con Tailscale conectado funciona desde cualquier lugar usando la dirección 100.x.x.x de tu equipo.",
                    color = Tech.TextDim,
                )
                Text(
                    "Servidores compatibles: WebDAV (Nextcloud, Synology, rclone serve webdav), carpetas web con lista de archivos y FTP. " +
                        "Para Google Drive u OneDrive, súbelos a tu equipo con rclone y compártelos por WebDAV.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Tech.TextDim,
                )
                Button(
                    onClick = { adding = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Tech.Cyan, contentColor = Color(0xFF04101A)),
                ) { Text("Agregar servidor") }
            }
        } else {
            Row(
                Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = { vm.scanNet(selected.id) }, enabled = scan.sourceId == null) { Text("Actualizar") }
                OutlinedButton(onClick = { editing = selected }) { Text("Editar") }
                OutlinedButton(onClick = { confirmRemove = selected }) { Text("Quitar") }
            }
            if (browser.total == 0 && scan.sourceId == null) {
                Text(
                    "Este servidor no tiene canciones guardadas todavía. Toca Actualizar para buscarlas.",
                    modifier = Modifier.padding(20.dp),
                    color = Tech.TextDim,
                )
            } else {
                FoldersTab(
                    vm, browser, currentId, actionsFor,
                    onUp = vm::upNetFolder, onOpen = vm::openNetFolder, onPlayFolder = vm::playNetFolder,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    if (adding || editing != null) {
        NetSourceDialog(
            initial = editing,
            onSave = {
                vm.saveNetSource(it)
                adding = false
                editing = null
            },
            onDismiss = {
                adding = false
                editing = null
            },
        )
    }
    confirmRemove?.let { src ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Quitar ${src.name}") },
            text = { Text("Se quita el servidor y su lista de canciones de la app. No se borra nada del servidor.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeNetSource(src.id)
                    confirmRemove = null
                }) { Text("Quitar") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun NetSourceDialog(initial: NetSource?, onSave: (NetSource) -> Unit, onDismiss: () -> Unit) {
    var type by remember { mutableStateOf(initial?.type ?: NetType.WEBDAV) }
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var address by remember { mutableStateOf(initial?.address.orEmpty()) }
    var user by remember { mutableStateOf(initial?.user.orEmpty()) }
    var password by remember { mutableStateOf(initial?.password.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Agregar servidor" else "Editar servidor") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NetType.entries.forEach { t ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { type = t },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = type == t, onClick = null)
                        Text("  ${t.label}")
                    }
                }
                Text(type.hint, style = MaterialTheme.typography.bodySmall, color = Tech.TextDim)
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Dirección") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("Usuario (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Contraseña (opcional)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = address.isNotBlank(),
                onClick = {
                    val clean = address.trim()
                    val fixed = if (type == NetType.FTP || clean.contains("://")) clean else "http://$clean"
                    onSave(
                        NetSource(
                            id = initial?.id ?: NetSource.newId(),
                            type = type,
                            name = name.trim().ifBlank { defaultName(fixed) },
                            address = fixed,
                            user = user.trim(),
                            password = password,
                        )
                    )
                },
            ) { Text("Guardar y buscar música") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private fun defaultName(address: String): String =
    address.substringAfter("://").substringBefore('/').substringBefore(':').ifBlank { "Servidor" }
