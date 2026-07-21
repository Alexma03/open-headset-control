package com.example.bosealexcontrol.ui.main

import android.Manifest
import android.app.Activity
import android.content.IntentSender
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.BatteryFull
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.BrightnessAuto
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Hearing
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SpatialAudio
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.bosealexcontrol.R
import com.example.bosealexcontrol.shell.ConnectionPhase
import com.example.bosealexcontrol.shell.ModalDestination
import com.example.bosealexcontrol.shell.SheetAnchor
import com.example.bosealexcontrol.shell.SheetDestination
import com.example.bosealexcontrol.shell.ShellIntent
import com.example.bosealexcontrol.shell.ShellModel
import com.example.bosealexcontrol.shell.ShellTile
import com.example.bosealexcontrol.shell.ShellTileId
import com.example.bosealexcontrol.theme.AppThemeMode

@Composable
fun MainScreen(
  modifier: Modifier = Modifier,
  themeMode: AppThemeMode = AppThemeMode.System,
  onThemeModeChange: (AppThemeMode) -> Unit = {},
  viewModel: HeadsetViewModel = viewModel(),
) {
  val model by viewModel.model.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val activity = context as? Activity
  val permissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      if (granted) viewModel.dispatch(ShellIntent.RefreshBonded(triggerAutoConnect = true))
    }
  val notificationPermissionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { /* optional */ }
  val companionLauncher =
    rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
      if (result.resultCode == Activity.RESULT_OK) {
        viewModel.onCompanionAssociationResult(result.data)
        Toast.makeText(context, "Segundo plano vinculado", Toast.LENGTH_SHORT).show()
      }
    }

  LaunchedEffect(Unit) {
    if (
      Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
          PackageManager.PERMISSION_GRANTED
    ) {
      viewModel.dispatch(ShellIntent.RefreshBonded(triggerAutoConnect = true))
    } else {
      permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
    }
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
    ) {
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }

  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
    viewModel.refreshLocalMediaAccess()
    viewModel.refreshPlayback()
  }

  HeadsetShellScaffold(
    model = model,
    onIntent = viewModel::dispatch,
    modifier = modifier,
    themeMode = themeMode,
    onThemeModeChange = onThemeModeChange,
    companionSupported = viewModel.companionSupported(),
    onAssociateCompanion = {
      val host = activity ?: return@HeadsetShellScaffold
      viewModel.requestCompanionAssociation(
        activity = host,
        onChooser = { sender: IntentSender ->
          companionLauncher.launch(IntentSenderRequest.Builder(sender).build())
        },
        onFailure = { error ->
          Toast.makeText(context, error?.toString() ?: "No se pudo vincular", Toast.LENGTH_SHORT)
            .show()
        },
      )
    },
    onRequestLocalMediaAccess = {
      context.startActivity(viewModel.localMediaAccessSettingsIntent())
    },
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeadsetShellScaffold(
  model: ShellModel,
  onIntent: (ShellIntent) -> Unit,
  modifier: Modifier = Modifier,
  themeMode: AppThemeMode = AppThemeMode.System,
  onThemeModeChange: (AppThemeMode) -> Unit = {},
  companionSupported: Boolean = false,
  onAssociateCompanion: () -> Unit = {},
  onRequestLocalMediaAccess: () -> Unit = {},
) {
  var showSettings by rememberSaveable { mutableStateOf(false) }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    topBar = {
      CenterAlignedTopAppBar(
        title = {
          Text(
            model.product.name,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleLarge,
          )
        },
        navigationIcon = {
          IconButton(
            onClick = {
              onIntent(ShellIntent.OpenModal(ModalDestination.DevicePicker(model.connection.bonded)))
            },
          ) {
            Icon(Icons.Outlined.Headphones, contentDescription = "Dispositivos")
          }
        },
        actions = {
          IconButton(onClick = { showSettings = true }) {
            Icon(Icons.Outlined.Settings, contentDescription = "Ajustes")
          }
        },
      )
    },
  ) { scaffoldPadding ->
    HomeContent(
      model = model,
      onIntent = onIntent,
      scaffoldPadding = scaffoldPadding,
    )
  }

  if (
    model.sheet.anchor == SheetAnchor.Expanded &&
      model.sheet.destination != SheetDestination.None
  ) {
    val tileSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { onIntent(ShellIntent.CollapseSheet) },
      sheetState = tileSheetState,
    ) {
      SheetBody(model = model, onIntent = onIntent)
    }
  }

  if (showSettings) {
    val settingsSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { showSettings = false },
      sheetState = settingsSheetState,
    ) {
      SettingsSheet(
        model = model,
        themeMode = themeMode,
        onThemeModeChange = onThemeModeChange,
        onIntent = onIntent,
        companionSupported = companionSupported,
        onAssociateCompanion = onAssociateCompanion,
        onRequestLocalMediaAccess = onRequestLocalMediaAccess,
      )
    }
  }

  model.modal?.let { modal ->
    val modalState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
      onDismissRequest = { onIntent(ShellIntent.DismissModal) },
      sheetState = modalState,
    ) {
      when (val destination = modal.destination) {
        is ModalDestination.DevicePicker -> DevicePickerModal(destination, onIntent)
        ModalDestination.Pairing -> PairingModal(onIntent)
      }
    }
  }
}

@Composable
private fun HomeContent(
  model: ShellModel,
  onIntent: (ShellIntent) -> Unit,
  scaffoldPadding: PaddingValues,
) {
  LazyColumn(
    modifier =
      Modifier
        .fillMaxSize()
        .padding(scaffoldPadding),
    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 40.dp),
    verticalArrangement = Arrangement.spacedBy(18.dp),
  ) {
    item { ProductHero(model) }
    item { ConnectionBanner(model, onIntent) }
    item { PlaybackCard(model, onIntent) }
    item {
      Text(
        "Controles",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
      )
    }
    item { FeatureGrid(model, onIntent) }
  }
}

@Composable
private fun ProductHero(model: ShellModel) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Box(
      modifier =
        Modifier
          .size(250.dp)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.surfaceVariant),
      contentAlignment = Alignment.Center,
    ) {
      Image(
        painter = painterResource(R.drawable.headphones_hero_v2),
        contentDescription = "Auriculares ${model.product.name}",
        modifier = Modifier.size(224.dp),
      )
    }

    Row(
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      StatusPill(
        icon = Icons.Outlined.BatteryFull,
        label = model.product.batteryPercent?.let { "$it%" } ?: "—%",
        emphasized = model.connection.phase == ConnectionPhase.Connected,
      )
      StatusPill(
        icon = Icons.Outlined.Bluetooth,
        label = connectionLabel(model.connection.phase),
        emphasized = model.connection.phase == ConnectionPhase.Connected,
      )
    }
  }
}

/**
 * Card unificada: pista / fuente + transporte + volumen (patrón mini-player + slider).
 * Visible siempre; la sección de reproducción solo con sesión conectada.
 */
@Composable
private fun PlaybackCard(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  val connected = model.connection.phase == ConnectionPhase.Connected
  var slider by remember(model.quick.volumeLevel) {
    mutableFloatStateOf(model.quick.volumeLevel?.toFloat() ?: 0f)
  }
  ElevatedCard(
    shape = RoundedCornerShape(28.dp),
    colors =
      CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (connected) {
        NowPlayingHeader(model)
        TransportControls(model, onIntent)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
      }
      VolumeControls(
        slider = slider,
        onSliderChange = { slider = it },
        onSliderFinished = {
          if (model.quick.volumeLevel != null && model.quick.volumeMax != null) {
            onIntent(ShellIntent.SetVolume(slider.toInt()))
          }
        },
        volumeMax = model.quick.volumeMax,
        enabled =
          connected &&
            !model.busy &&
            model.quick.volumeLevel != null &&
            model.quick.volumeMax != null,
      )
    }
  }
}

/** Variante compacta para el sheet de Fuente (sin slider de volumen). */
@Composable
private fun NowPlayingBanner(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  if (model.connection.phase != ConnectionPhase.Connected) return
  Surface(
    shape = RoundedCornerShape(18.dp),
    color = MaterialTheme.colorScheme.surfaceVariant,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      NowPlayingHeader(model)
      TransportControls(model, onIntent)
    }
  }
}

@Composable
private fun NowPlayingHeader(model: ShellModel) {
  val line = model.nowPlaying?.displayLine()
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Surface(
      color = MaterialTheme.colorScheme.primaryContainer,
      shape = CircleShape,
    ) {
      Icon(
        Icons.Outlined.MusicNote,
        contentDescription = null,
        modifier = Modifier.padding(10.dp).size(22.dp),
      )
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(
        "Reproduciendo",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        line ?: "Fuente multipunto (sin metadatos de pista)",
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
private fun TransportControls(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  val canTransport = !model.busy
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceEvenly,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(
      onClick = {
        onIntent(ShellIntent.Previous)
      },
      enabled = canTransport,
    ) {
      Icon(Icons.Filled.SkipPrevious, contentDescription = "Anterior")
    }
    IconButton(
      onClick = {
        onIntent(
          if (model.connection.transportPlaying == true) ShellIntent.Pause else ShellIntent.Play,
        )
      },
      enabled = canTransport,
    ) {
      Icon(
        if (model.connection.transportPlaying == true) Icons.Filled.Pause else Icons.Filled.PlayArrow,
        contentDescription = if (model.connection.transportPlaying == true) "Pausa" else "Play",
      )
    }
    IconButton(
      onClick = {
        onIntent(ShellIntent.Next)
      },
      enabled = canTransport,
    ) {
      Icon(Icons.Filled.SkipNext, contentDescription = "Siguiente")
    }
  }
}

@Composable
private fun VolumeControls(
  slider: Float,
  onSliderChange: (Float) -> Unit,
  onSliderFinished: () -> Unit,
  volumeMax: Int?,
  enabled: Boolean,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Icon(
      Icons.AutoMirrored.Outlined.VolumeUp,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(22.dp),
    )
    Slider(
      value = slider,
      onValueChange = onSliderChange,
      onValueChangeFinished = onSliderFinished,
      valueRange = 0f..(volumeMax?.toFloat()?.coerceAtLeast(1f) ?: 1f),
      enabled = enabled,
      modifier = Modifier.weight(1f),
    )
    Text(
      volumeMax?.let { "${slider.toInt()} / $it" } ?: "—",
      color = MaterialTheme.colorScheme.primary,
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
    )
  }
}

@Composable
private fun StatusPill(icon: ImageVector, label: String, emphasized: Boolean) {
  Surface(
    shape = RoundedCornerShape(100),
    color =
      if (emphasized) MaterialTheme.colorScheme.primaryContainer
      else MaterialTheme.colorScheme.surfaceVariant,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
      Text(label, style = MaterialTheme.typography.labelLarge)
    }
  }
}

@Composable
private fun ConnectionBanner(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  val phase = model.connection.phase
  if (phase == ConnectionPhase.Connected && !model.busy) return

  ElevatedCard(
    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    shape = RoundedCornerShape(20.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (model.busy) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
      } else {
        Icon(Icons.Outlined.Info, contentDescription = null)
      }
      Text(
        model.statusMessage.ifBlank { connectionLabel(phase) },
        modifier = Modifier.weight(1f),
        style = MaterialTheme.typography.bodyMedium,
      )
      if (!model.busy && phase != ConnectionPhase.BluetoothOff) {
        TextButton(onClick = { onIntent(ShellIntent.Connect) }) { Text("Conectar") }
      }
    }
  }
}

@Composable
private fun FeatureGrid(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    model.tiles.chunked(2).forEach { rowTiles ->
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        rowTiles.forEach { tile ->
          FeatureCard(
            tile = tile,
            modifier = Modifier.weight(1f),
            onClick = { onIntent(ShellIntent.OpenTile(tile.id)) },
          )
        }
        if (rowTiles.size == 1) Spacer(Modifier.weight(1f))
      }
    }
  }
}

@Composable
private fun FeatureCard(tile: ShellTile, modifier: Modifier = Modifier, onClick: () -> Unit) {
  ElevatedCard(
    modifier = modifier.height(112.dp).clickable(enabled = tile.enabled, onClick = onClick),
    shape = RoundedCornerShape(24.dp),
    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 1.dp),
  ) {
    Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
          tileIcon(tile.id),
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.weight(1f))
        Icon(
          Icons.Outlined.ChevronRight,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.size(20.dp),
        )
      }
      Column {
        Text(
          tileLabel(tile.id),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
          maxLines = 2,
        )
        tile.badge?.let {
          Text(
            it,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
          )
        }
      }
    }
  }
}

private fun tileLabel(id: ShellTileId): String =
  when (id) {
    ShellTileId.Modes -> "Modos"
    ShellTileId.Noise -> "Control de ruido"
    ShellTileId.Immersive -> "Audio inmersivo"
    ShellTileId.Eq -> "Ecualizador"
    ShellTileId.Source -> "Fuente"
    ShellTileId.Shortcut -> "Acceso directo"
    ShellTileId.Calibration -> "Calibración"
  }

private fun tileIcon(id: ShellTileId): ImageVector =
  when (id) {
    ShellTileId.Modes -> Icons.Outlined.Hearing
    ShellTileId.Noise -> Icons.Outlined.GraphicEq
    ShellTileId.Immersive -> Icons.Outlined.SpatialAudio
    ShellTileId.Eq -> Icons.Outlined.Tune
    ShellTileId.Source -> Icons.Outlined.Devices
    ShellTileId.Shortcut -> Icons.Outlined.TouchApp
    ShellTileId.Calibration -> Icons.Outlined.MusicNote
  }

private fun connectionLabel(phase: ConnectionPhase): String =
  when (phase) {
    ConnectionPhase.Connected -> "Conectado"
    ConnectionPhase.Connecting -> "Conectando…"
    ConnectionPhase.BluetoothOff -> "Bluetooth apagado"
    ConnectionPhase.Error -> "Error de conexión"
    ConnectionPhase.Idle -> "Sin conectar"
  }

@Composable
private fun SheetBody(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(bottom = 36.dp)
        .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    when (model.sheet.destination) {
      SheetDestination.None -> Unit
      SheetDestination.Modes -> ModesPanel(model, onIntent)
      SheetDestination.NoiseControl -> NoisePanel(model, onIntent)
      SheetDestination.Immersive -> ImmersivePanel(model, onIntent)
      SheetDestination.Equalizer ->
        EqPanel(
          model = model,
          onIntent = onIntent,
          disabled = model.busy || model.connection.phase != ConnectionPhase.Connected,
        )
      SheetDestination.Source -> SourcePanel(model, onIntent)
      SheetDestination.Shortcut -> ShortcutPanel(model, onIntent)
      SheetDestination.Calibration -> CalibrationPanel()
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModesPanel(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  SheetHeading(
    title = "Modos",
    description = "Cambia el perfil de escucha guardado en tus auriculares.",
  )
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    model.quick.modeOptions.forEach { (index, label) ->
      FilterChip(
        selected = model.quick.modeIndex == index,
        onClick = { onIntent(ShellIntent.SetMode(index)) },
        enabled = !model.busy && model.connection.phase == ConnectionPhase.Connected,
        label = { Text(label) },
      )
    }
  }
}

@Composable
private fun NoisePanel(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  SheetHeading(
    title = "Control de ruido",
    description = "Ajusta la cancelación y cuánto sonido exterior quieres escuchar.",
  )
  SettingSwitchRow(
    title = "Cancelación activa",
    subtitle = if (model.quick.ancOn == true) "Activada" else "Desactivada",
    checked = model.quick.ancOn == true,
    enabled = !model.busy && model.connection.phase == ConnectionPhase.Connected,
    onCheckedChange = { onIntent(ShellIntent.SetAnc(it)) },
  )
  SettingSwitchRow(
    title = "Bloqueo de viento",
    subtitle = "Reduce las ráfagas captadas por los micrófonos",
    checked = model.full.windBlock == true,
    enabled = !model.busy && model.connection.phase == ConnectionPhase.Connected,
    onCheckedChange = { onIntent(ShellIntent.SetWind(it)) },
  )
  var cnc by remember(model.quick.cncLevel) {
    mutableFloatStateOf((model.quick.cncLevel ?: 5).toFloat())
  }
  Text("Nivel de entorno · ${cnc.toInt()}", style = MaterialTheme.typography.titleMedium)
  Text(
    "0 ofrece más cancelación; 10 deja pasar más sonido exterior.",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  Slider(
    value = cnc,
    onValueChange = { cnc = it },
    onValueChangeFinished = { onIntent(ShellIntent.SetCnc(cnc.toInt())) },
    valueRange = 0f..10f,
    steps = 9,
    enabled = !model.busy && model.connection.phase == ConnectionPhase.Connected,
  )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImmersivePanel(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  SheetHeading(
    title = "Audio inmersivo",
    description = "Elige cómo se posiciona el escenario sonoro alrededor de ti.",
  )
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    model.quick.spatialOptions.forEach { (id, label) ->
      FilterChip(
        selected = model.quick.spatial == id,
        onClick = { onIntent(ShellIntent.SetSpatial(id)) },
        enabled = !model.busy && model.connection.phase == ConnectionPhase.Connected,
        label = { Text(label) },
      )
    }
  }
}

@Composable
private fun EqPanel(model: ShellModel, onIntent: (ShellIntent) -> Unit, disabled: Boolean) {
  SheetHeading(
    title = "Ecualizador",
    description = "Personaliza graves, medios y agudos.",
  )
  var bass by remember(model.full.eq?.bass) {
    mutableFloatStateOf((model.full.eq?.bass ?: 0).toFloat())
  }
  var mid by remember(model.full.eq?.mid) {
    mutableFloatStateOf((model.full.eq?.mid ?: 0).toFloat())
  }
  var treble by remember(model.full.eq?.treble) {
    mutableFloatStateOf((model.full.eq?.treble ?: 0).toFloat())
  }
  listOf("Graves" to bass, "Medios" to mid, "Agudos" to treble).forEachIndexed {
      index,
      (label, value),
    ->
    Row(modifier = Modifier.fillMaxWidth()) {
      Text(label, modifier = Modifier.weight(1f))
      Text(
        value.toInt().let { if (it > 0) "+$it" else "$it" },
        color = MaterialTheme.colorScheme.primary,
      )
    }
    Slider(
      value = value,
      onValueChange = {
        when (index) {
          0 -> bass = it
          1 -> mid = it
          else -> treble = it
        }
      },
      valueRange = -10f..10f,
      steps = 19,
      enabled = !disabled,
    )
  }
  Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
    TextButton(
      onClick = {
        onIntent(ShellIntent.SetEq(bass.toInt(), mid.toInt(), treble.toInt()))
      },
      enabled = !disabled,
    ) {
      Text("Aplicar ecualizador")
    }
  }
}

@Composable
private fun SourcePanel(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  val connected = model.connection.phase == ConnectionPhase.Connected
  val canMutate = !model.busy && connected
  SheetHeading(
    title = "Fuente y multipunto",
    description = "Activa o desactiva fuentes enlazadas. La fuente activa es solo informativa.",
  )
  NowPlayingBanner(model, onIntent)
  SettingSwitchRow(
    title = "Multipunto",
    subtitle = "Permite mantener dos fuentes conectadas",
    checked = model.full.multipoint == true,
    enabled = canMutate,
    onCheckedChange = { onIntent(ShellIntent.SetMultipoint(it)) },
  )
  if (model.full.pairedDevices.isNotEmpty()) {
    Text("Fuentes guardadas", style = MaterialTheme.typography.titleMedium)
    model.full.pairedDevices.forEach { device ->
      val isActive = device.address.equals(model.full.activeSourceMac, ignoreCase = true)
      Surface(
        color =
          if (isActive) MaterialTheme.colorScheme.primaryContainer
          else MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(Icons.Outlined.Devices, contentDescription = null)
          Spacer(modifier = Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(device.name, style = MaterialTheme.typography.titleMedium)
            Text(
              when {
                isActive -> "Fuente activa"
                device.connected -> "Conectada"
                else -> "Guardada"
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Switch(
            checked = device.connected,
            enabled = canMutate,
            onCheckedChange = { enable ->
              onIntent(ShellIntent.SetPairedConnection(device.address, enable))
            },
          )
        }
      }
    }
  }
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    shape = RoundedCornerShape(18.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(Icons.Outlined.Devices, contentDescription = null)
      Spacer(modifier = Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text("Auriculares actuales", style = MaterialTheme.typography.titleMedium)
        Text(
          model.connection.selectedDeviceName ?: "Sin dispositivo seleccionado",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    TextButton(onClick = { onIntent(ShellIntent.Refresh) }, enabled = !model.busy) {
      Icon(Icons.Outlined.Refresh, contentDescription = null)
      Spacer(modifier = Modifier.width(6.dp))
      Text("Actualizar")
    }
    TextButton(
      onClick = {
        onIntent(ShellIntent.CollapseSheet)
        onIntent(ShellIntent.OpenModal(ModalDestination.Pairing))
      },
      enabled = connected,
    ) {
      Text("Emparejar otro")
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortcutPanel(model: ShellModel, onIntent: (ShellIntent) -> Unit) {
  SheetHeading(
    title = "Acceso directo",
    description = "Asigna la acción de pulsación larga del botón de los auriculares.",
  )
  val availableActions = model.full.shortcut?.options.orEmpty()
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    availableActions.forEach { (id, label) ->
      FilterChip(
        selected = model.full.shortcut?.action == id,
        onClick = { onIntent(ShellIntent.SetShortcut(id)) },
        enabled = !model.busy && model.connection.phase == ConnectionPhase.Connected,
        label = { Text(label) },
      )
    }
  }
}

@Composable
private fun CalibrationPanel() {
  SheetHeading(
    title = "Calibración",
    description = "El protocolo está identificado, pero el flujo guiado aún no está habilitado.",
  )
  AssistChip(onClick = {}, enabled = false, label = { Text("Próximamente") })
}

@Composable
private fun SheetHeading(title: String, description: String) {
  Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
  Text(
    description,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
}

@Composable
private fun SettingSwitchRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  enabled: Boolean = true,
  onCheckedChange: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(title, style = MaterialTheme.typography.titleMedium)
      Text(
        subtitle,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      enabled = enabled,
    )
  }
}

@Composable
private fun SettingsSheet(
  model: ShellModel,
  themeMode: AppThemeMode,
  onThemeModeChange: (AppThemeMode) -> Unit,
  onIntent: (ShellIntent) -> Unit,
  companionSupported: Boolean = false,
  onAssociateCompanion: () -> Unit = {},
  onRequestLocalMediaAccess: () -> Unit = {},
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(bottom = 36.dp)
        .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(18.dp),
  ) {
    Text("Ajustes", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text("Apariencia", style = MaterialTheme.typography.titleMedium)
      Text(
        "Elige un tema o deja que siga la configuración del teléfono.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      ThemeOption(
        title = "Sistema",
        icon = Icons.Outlined.BrightnessAuto,
        selected = themeMode == AppThemeMode.System,
        onClick = { onThemeModeChange(AppThemeMode.System) },
      )
      ThemeOption(
        title = "Claro",
        icon = Icons.Outlined.LightMode,
        selected = themeMode == AppThemeMode.Light,
        onClick = { onThemeModeChange(AppThemeMode.Light) },
      )
      ThemeOption(
        title = "Oscuro",
        icon = Icons.Outlined.DarkMode,
        selected = themeMode == AppThemeMode.Dark,
        onClick = { onThemeModeChange(AppThemeMode.Dark) },
      )
    }

    HorizontalDivider()

    SettingSwitchRow(
      title = "Conexión automática",
      subtitle = "Conecta con el último casco al abrir la app",
      checked = model.connection.autoConnect,
      onCheckedChange = { onIntent(ShellIntent.SetAutoConnect(it)) },
    )

    SettingSwitchRow(
      title = "Segundo plano",
      subtitle =
        "Mantiene BMAP activo con card de controles (ANC/modo) hasta desconectar los cascos",
      checked = model.connection.backgroundSession,
      onCheckedChange = { onIntent(ShellIntent.SetBackgroundSession(it)) },
    )

    if (companionSupported && model.connection.backgroundSession) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          if (model.connection.companionReady) {
            "Vinculación Companion lista: se conectará al detectar los cascos."
          } else {
            "Vincula el dispositivo Companion para conectar en segundo plano al emparejar/conectar los cascos (Android 12+)."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
          onClick = onAssociateCompanion,
          enabled = !model.connection.selectedAddress.isNullOrBlank(),
        ) {
          Text(if (model.connection.companionReady) "Volver a vincular" else "Vincular Companion")
        }
      }
    }

    HorizontalDivider()

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("Reproducción local", style = MaterialTheme.typography.titleMedium)
      Text(
        if (model.connection.localMediaAccess) {
          "Acceso concedido: si este teléfono es la fuente, se muestra título y artista en la app y en la card."
        } else {
          "Para ver título/artista cuando este teléfono reproduce, concede acceso al lector de notificaciones. El otro dispositivo multipunto solo muestra el nombre de la fuente (BMAP)."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      TextButton(onClick = onRequestLocalMediaAccess) {
        Text(
          if (model.connection.localMediaAccess) {
            "Gestionar acceso"
          } else {
            "Permitir reproducción local"
          },
        )
      }
    }

    HorizontalDivider()

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Text("Dispositivo", style = MaterialTheme.typography.titleMedium)
      SettingValue("Nombre", model.product.name)
      SettingValue("Firmware", model.product.firmware.ifBlank { "No disponible" })
      SettingValue("Dirección", model.connection.selectedAddress ?: "No seleccionada")
    }

    if (model.connection.phase == ConnectionPhase.Connected) {
      TextButton(
        onClick = { onIntent(ShellIntent.Disconnect) },
        modifier = Modifier.align(Alignment.End),
      ) {
        Text("Desconectar")
      }
    }
  }
}

@Composable
private fun ThemeOption(
  title: String,
  icon: ImageVector,
  selected: Boolean,
  onClick: () -> Unit,
) {
  Surface(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
    color =
      if (selected) MaterialTheme.colorScheme.primaryContainer
      else MaterialTheme.colorScheme.surfaceVariant,
    shape = RoundedCornerShape(18.dp),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(icon, contentDescription = null)
      Spacer(Modifier.width(12.dp))
      Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
      RadioButton(selected = selected, onClick = onClick)
    }
  }
}

@Composable
private fun SettingValue(label: String, value: String) {
  Row(modifier = Modifier.fillMaxWidth()) {
    Text(
      label,
      modifier = Modifier.weight(1f),
      style = MaterialTheme.typography.bodyMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(value, style = MaterialTheme.typography.bodyMedium)
  }
}

@Composable
private fun PairingModal(onIntent: (ShellIntent) -> Unit) {
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 36.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    SheetHeading(
      title = "Modo emparejamiento",
      description = "Los auriculares quedarán visibles para añadir una nueva fuente.",
    )
    TextButton(
      onClick = {
        onIntent(ShellIntent.EnterPairing)
        onIntent(ShellIntent.DismissModal)
      },
      modifier = Modifier.align(Alignment.End),
    ) {
      Text("Activar emparejamiento")
    }
  }
}

@Composable
private fun DevicePickerModal(
  destination: ModalDestination.DevicePicker,
  onIntent: (ShellIntent) -> Unit,
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(bottom = 36.dp)
        .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    SheetHeading(
      title = "Dispositivos",
      description = "Selecciona unos auriculares Bluetooth ya emparejados.",
    )
    if (destination.devices.isEmpty()) {
      Text(
        "No hay dispositivos emparejados. Añádelos primero desde Ajustes de Bluetooth.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    destination.devices.forEach { device ->
      Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier =
          Modifier
            .fillMaxWidth()
            .clickable {
              onIntent(ShellIntent.SelectDevice(device.address))
              onIntent(ShellIntent.Connect)
              onIntent(ShellIntent.DismissModal)
            },
      ) {
        Row(
          modifier = Modifier.padding(16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(Icons.Outlined.Headphones, contentDescription = null)
          Spacer(Modifier.width(12.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(device.name, style = MaterialTheme.typography.titleMedium)
            Text(
              if (device.preferred) "Auriculares compatibles" else "Dispositivo emparejado",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Icon(Icons.Outlined.ChevronRight, contentDescription = null)
        }
      }
    }
    TextButton(onClick = { onIntent(ShellIntent.RefreshBonded()) }) {
      Icon(Icons.Outlined.Refresh, contentDescription = null)
      Spacer(Modifier.width(6.dp))
      Text("Actualizar lista")
    }
  }
}
