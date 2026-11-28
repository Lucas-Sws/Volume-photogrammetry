package com.scan3d.pro.ui.capture

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.scan3d.pro.ar.ArStatus
import com.scan3d.pro.ar.HudState
import com.scan3d.pro.processing.ScanQuality
import com.scan3d.pro.util.Format
import com.scan3d.pro.util.findActivity

private val Ok = Color(0xFF4CD964)
private val Warn = Color(0xFFFFB74D)
private val Scrim = Color(0xAA0B0F14)

@Composable
fun CaptureScreen(
    onOpenGallery: () -> Unit,
    onScanDone: (String) -> Unit,
    vm: CaptureViewModel = viewModel(),
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }
    val status by vm.controller.status.collectAsStateWithLifecycle()
    val hud by vm.controller.hud.collectAsStateWithLifecycle()
    val phase by vm.phase.collectAsStateWithLifecycle()
    val quality by vm.quality.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (hasPermission) vm.controller.resume(activity)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.controller.pause() }
    LaunchedEffect(hasPermission) {
        if (hasPermission) vm.controller.resume(activity)
    }
    LaunchedEffect(phase) {
        (phase as? CapturePhase.Done)?.let {
            onScanDone(it.id)
            vm.acknowledge()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            ArGlView(controller = vm.controller, modifier = Modifier.fillMaxSize())
        }

        when {
            !hasPermission -> CenterMessage(
                title = "Autorisation caméra requise",
                body = "La capture 3D utilise la caméra et le suivi de mouvement d'ARCore.",
                action = "Autoriser la caméra",
                onAction = { permissionLauncher.launch(Manifest.permission.CAMERA) },
            )
            status is ArStatus.Unsupported -> CenterMessage(
                title = "ARCore indisponible",
                body = (status as ArStatus.Unsupported).reason,
            )
            status is ArStatus.Failed -> CenterMessage(
                title = "Erreur de capture",
                body = (status as ArStatus.Failed).reason,
                action = "Réessayer",
                onAction = { vm.controller.resume(activity) },
            )
            status is ArStatus.NeedsInstall -> CenterMessage(
                title = "Installation d'ARCore",
                body = "Installez « Services Google Play pour la RA » puis revenez dans l'application.",
                action = "Continuer",
                onAction = { vm.controller.resume(activity) },
            )
            else -> CaptureOverlay(
                hud = hud,
                phase = phase,
                quality = quality,
                onQuality = vm::setQuality,
                onRecord = { if (phase is CapturePhase.Capturing) vm.stop() else vm.start() },
                onGallery = onOpenGallery,
            )
        }

        (phase as? CapturePhase.Processing)?.let { ProcessingOverlay(it) }
        (phase as? CapturePhase.Failed)?.let {
            AlertDialog(
                onDismissRequest = vm::acknowledge,
                confirmButton = { TextButton(onClick = vm::acknowledge) { Text("OK") } },
                title = { Text("Scan non enregistré") },
                text = { Text(it.message) },
            )
        }
    }
}

@Composable
private fun CaptureOverlay(
    hud: HudState,
    phase: CapturePhase,
    quality: ScanQuality,
    onQuality: (ScanQuality) -> Unit,
    onRecord: () -> Unit,
    onGallery: () -> Unit,
) {
    val capturing = phase is CapturePhase.Capturing
    val processing = phase is CapturePhase.Processing
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 12.dp)) {
        // ---- haut : état du tracking + compteurs
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Scrim).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (hud.trackingOk) Ok else Warn))
                Spacer(Modifier.width(8.dp))
                Text(hud.trackingLabel, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                if (hud.recording) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(Color.Red))
                    Spacer(Modifier.width(6.dp))
                    Text("REC", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.Red)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat("Points", Format.count(hud.pointCount))
                Stat("Couverture 360°", "${hud.coveragePct} %")
                Stat("Keyframes", hud.keyframes.toString())
                Stat("Durée", Format.duration(hud.elapsedSec))
            }
            Text(
                "Source : ${hud.depthSource.label}" +
                    if (hud.depthMedianM > 0f) " · distance ${Format.meters(hud.depthMedianM)} m · netteté ${hud.sharpness}" else "",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // ---- alertes qualité
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            hud.alerts.forEach { alert ->
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Color(0xCC3A2A00)).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = Warn, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(alert.message, fontSize = 13.sp, color = Color(0xFFFFE0B2))
                }
            }
        }

        Spacer(Modifier.weight(1f))

        // ---- bas : qualité + déclencheur
        Column(
            Modifier.fillMaxWidth().padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ScanQuality.entries.forEach { q ->
                    FilterChip(
                        selected = q == quality,
                        enabled = !capturing && !processing,
                        onClick = { onQuality(q) },
                        label = { Text("${q.label} · ${(q.voxel * 1000).toInt()} mm") },
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    IconButton(
                        onClick = onGallery,
                        enabled = !capturing && !processing,
                        modifier = Modifier.size(52.dp).clip(CircleShape).background(Scrim),
                    ) {
                        Icon(Icons.Default.PhotoLibrary, contentDescription = "Galerie des scans")
                    }
                }
                RecordButton(
                    capturing = capturing,
                    enabled = !processing && (capturing || hud.trackingOk),
                    onClick = onRecord,
                )
                Box(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column {
        Text(value, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RecordButton(capturing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val ring = if (enabled) Color.White else Color(0x66FFFFFF)
    Box(
        Modifier
            .size(76.dp)
            .border(BorderStroke(4.dp, ring), CircleShape)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        val fill = if (enabled) Color(0xFFE53935) else Color(0x66E53935)
        if (capturing) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(6.dp)).background(fill))
        } else {
            Box(Modifier.size(58.dp).clip(CircleShape).background(fill))
        }
    }
}

@Composable
private fun CenterMessage(title: String, body: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.size(12.dp))
        Text(body, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (action != null) {
            Spacer(Modifier.size(20.dp))
            Button(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun ProcessingOverlay(p: CapturePhase.Processing) {
    Box(
        Modifier.fillMaxSize().background(Color(0xCC0B0F14)).clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CircularProgressIndicator()
            Text(p.stage, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            LinearProgressIndicator(progress = { p.progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("${(p.progress * 100).toInt()} %", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
