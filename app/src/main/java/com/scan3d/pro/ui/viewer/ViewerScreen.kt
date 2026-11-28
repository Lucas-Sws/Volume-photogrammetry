package com.scan3d.pro.ui.viewer

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.scan3d.pro.data.ScanMeta
import com.scan3d.pro.ply.LoadedCloud
import com.scan3d.pro.render.PointCloudGLView
import com.scan3d.pro.render.PointCloudRenderer
import com.scan3d.pro.util.Format

private val Panel = Color(0xCC0B0F14)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    id: String,
    onBack: () -> Unit,
    vm: ViewerViewModel = viewModel(),
) {
    val context = LocalContext.current
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(id) { vm.load(id) }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val savePly = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> if (uri != null) vm.saveTo(id, uri, bundle = false) }
    val saveZip = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> if (uri != null) vm.saveTo(id, uri, bundle = true) }

    val ready = state as? ViewerState.Ready
    val hasKeyframes = (ready?.meta?.keyframeCount ?: 0) > 0

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Scan $id", fontSize = 16.sp) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
                    }
                },
                actions = {
                    if (ready != null) {
                        IconButton(onClick = { vm.share(id, bundle = false) { context.startActivity(it) } }) {
                            Icon(Icons.Default.Share, contentDescription = "Partager le .ply")
                        }
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Plus d'options d'export")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Enregistrer le .ply…") },
                                onClick = { menuOpen = false; savePly.launch("$id.ply") },
                            )
                            if (hasKeyframes) {
                                DropdownMenuItem(
                                    text = { Text("Enregistrer .ply + keyframes (.zip)…") },
                                    onClick = { menuOpen = false; saveZip.launch("$id.zip") },
                                )
                                DropdownMenuItem(
                                    text = { Text("Partager .ply + keyframes (.zip)") },
                                    onClick = {
                                        menuOpen = false
                                        vm.share(id, bundle = true) { context.startActivity(it) }
                                    },
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
            )
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            when (val s = state) {
                ViewerState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is ViewerState.Error -> Text(
                    s.message,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    color = MaterialTheme.colorScheme.error,
                )
                is ViewerState.Ready -> ViewerContent(s.cloud, s.meta)
            }
        }
    }
}

@Composable
private fun ViewerContent(cloud: LoadedCloud, meta: ScanMeta?) {
    var pointSize by rememberSaveable { mutableFloatStateOf(4f) }
    var mode by rememberSaveable { mutableIntStateOf(PointCloudRenderer.MODE_RGB) }
    var grid by rememberSaveable { mutableStateOf(true) }
    var axes by rememberSaveable { mutableStateOf(true) }
    val holder = remember { arrayOfNulls<PointCloudGLView>(1) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { holder[0]?.onResume() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { holder[0]?.onPause() }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx -> PointCloudGLView(ctx).also { it.setCloud(cloud); holder[0] = it } },
            update = {
                it.pointSize = pointSize
                it.colorMode = mode
                it.showGrid = grid
                it.showAxes = axes
            },
            onRelease = { holder[0] = null },
            modifier = Modifier.fillMaxSize(),
        )

        // ---- statistiques
        val dx = cloud.max[0] - cloud.min[0]
        val dy = cloud.max[1] - cloud.min[1]
        val dz = cloud.max[2] - cloud.min[2]
        Column(
            Modifier.align(Alignment.TopStart).padding(12.dp).clip(RoundedCornerShape(12.dp)).background(Panel).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("${Format.count(cloud.totalCount)} points", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            if (cloud.count < cloud.totalCount) {
                Text("(${Format.count(cloud.count)} affichés)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                "L×l×H : ${Format.meters(dx)} × ${Format.meters(dy)} × ${Format.meters(dz)} m",
                fontSize = 12.sp,
            )
            Text("Fichier : ${Format.bytes(meta?.fileSizeBytes ?: cloud.fileSize)}", fontSize = 12.sp)
            Text("Grille : 1 m · Z vers le haut", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        IconButton(
            onClick = { holder[0]?.recenter() },
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(44.dp).clip(RoundedCornerShape(12.dp)).background(Panel),
        ) {
            Icon(Icons.Default.CenterFocusStrong, contentDescription = "Recentrer sur le nuage")
        }

        // ---- outils d'inspection
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(12.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Panel)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Taille des points", fontSize = 12.sp, modifier = Modifier.weight(0.4f))
                Slider(
                    value = pointSize,
                    onValueChange = { pointSize = it },
                    valueRange = 1f..20f,
                    modifier = Modifier.weight(0.6f),
                )
                Text("${pointSize.toInt()} px", fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == PointCloudRenderer.MODE_RGB, onClick = { mode = PointCloudRenderer.MODE_RGB }, label = { Text("Couleur") })
                FilterChip(selected = mode == PointCloudRenderer.MODE_ELEVATION, onClick = { mode = PointCloudRenderer.MODE_ELEVATION }, label = { Text("Élévation Z") })
                FilterChip(selected = mode == PointCloudRenderer.MODE_NORMALS, onClick = { mode = PointCloudRenderer.MODE_NORMALS }, label = { Text("Normales") })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = grid, onCheckedChange = { grid = it })
                Text("Grille", fontSize = 12.sp)
                Switch(checked = axes, onCheckedChange = { axes = it })
                Text("Axes XYZ", fontSize = 12.sp)
            }
        }
    }
}
