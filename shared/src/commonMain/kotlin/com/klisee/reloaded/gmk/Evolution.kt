package com.klisee.reloaded.gmk

import androidx.compose.animation.animateContentSize
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.material.icons.filled.Person
import androidx.compose.foundation.layout.aspectRatio
import coil3.compose.AsyncImage
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Language
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Versión de Reloaded Evolution que se muestra en la app. */
const val EVOLUTION_VERSION = "7.3.9"

private val EvoCyan = Color(0xFF7FE3FF)
private val EvoSky = Color(0xFF38BDF8)
private val EvoYellow = Color(0xFFFDE047)
private val EvoViolet = Color(0xFFC084FC)
private val EvoText = Color(0xFFE8EDF8)
private val EvoMuted = Color(0xFF9AA6BF)
private val EvoGreen = Color(0xFF34D399)

/** Botón con hundimiento, ripple y vibración suave al tocar. */
@Composable
private fun evoPress(enabled: Boolean = true, onClick: () -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, label = "evoPress")
    return Modifier
        .scale(scale)
        .clickable(
            interactionSource = source,
            indication = LocalIndication.current,
            enabled = enabled,
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onClick()
        }
}

@Composable
fun EvolutionHome(
    installed: GameStatus.Ready?,
    launching: Boolean,
    busy: Boolean,
    onlineEnabled: Boolean,
    onLaunch: () -> Unit,
    onDownload: () -> Unit,
    onImport: () -> Unit,
    onOnline: () -> Unit,
    slot: SaveSlot? = null,
    art: SlotArt? = null,
    zibelanOn: Boolean = false,
    zibelanState: Int? = null,
    onZibelan: () -> Unit = {},
    skin: Int? = null,
    savedSkin: Int? = null,
    skinAvailable: (Int) -> Boolean = { true },
    skinPreview: (Int) -> String? = { null },
    onSkin: (Int) -> Unit = {},
    toolAvailable: Boolean = false,
    onTool: () -> Unit = {},
    evolution: Boolean = false,
) {
    val canPlay = installed != null && !busy && !launching
    val pulse by rememberInfiniteTransition(label = "evoPulse").animateFloat(
        initialValue = 0.65f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse),
        label = "evoPulseValue",
    )
    var creditsOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Tarjeta de la partida: entrenador grande y los 6 huecos del equipo
        EvoTrainerCard(evolution = evolution, slot = slot, art = art, glow = pulse, skin = skin, savedSkin = savedSkin, skinAvailable = skinAvailable, skinPreview = skinPreview, onSkin = onSkin)

        // Estado del juego
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).background(if (installed != null) EvoGreen else EvoYellow, CircleShape))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    if (installed != null) "Listo para jugar" else "Falta el juego",
                    color = EvoText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (installed != null) "Juego ${installed.version ?: "?"} · ${formatBytes(installed.sizeBytes)}"
                    else "Descárgalo o importa el zip que ya tengas",
                    color = EvoMuted, fontSize = 12.sp,
                )
            }
        }

        // Jugar
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .then(evoPress(enabled = canPlay, onClick = onLaunch))
                .alpha(if (canPlay || launching) 1f else 0.5f)
                .clip(RoundedCornerShape(20.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF8BE8FF), EvoSky)))
                .border(2.dp, Color.White.copy(alpha = 0.25f + 0.35f * pulse), RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color(0xFF04121F), modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    if (launching) "Cargando…" else "Jugar",
                    color = Color(0xFF04121F), fontSize = 20.sp, fontWeight = FontWeight.Bold,
                )
            }
        }

        // Descargar / Importar
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            EvoSmallButton(Icons.Filled.Download, "Descargar", Modifier.weight(1f), enabled = !busy, onClick = onDownload)
            EvoSmallButton(Icons.Filled.FolderOpen, "Importar", Modifier.weight(1f), enabled = !busy, onClick = onImport)
        }

        // LAN / Online
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(evoPress(onClick = onOnline))
                .clip(RoundedCornerShape(18.dp))
                .background(EvoYellow.copy(alpha = 0.08f))
                .border(1.dp, EvoYellow.copy(alpha = 0.30f), RoundedCornerShape(18.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Public, contentDescription = null, tint = EvoYellow, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Navilan LAN / Online", color = EvoText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Juega con tus amigos", color = Color(0xFFC9B57E), fontSize = 12.sp)
            }
            Text(
                if (onlineEnabled) "Activado" else "Desactivado",
                color = EvoYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(EvoYellow.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        // Herramientas (7.3.24): programas extra que trae el propio juego
        if (toolAvailable) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (canPlay) evoPress(onClick = onTool) else Modifier)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Build, contentDescription = null, tint = EvoMuted, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Zona Evolution", color = EvoText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Prueba ataques, formas y sprites", color = EvoMuted, fontSize = 11.sp)
                }
            }
        }

        // Créditos
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White.copy(alpha = 0.03f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp))
                .animateContentSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(evoPress { creditsOpen = !creditsOpen })
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Info, contentDescription = null, tint = EvoMuted, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Créditos", color = EvoMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Icon(
                    Icons.Filled.ExpandMore,
                    contentDescription = if (creditsOpen) "Cerrar créditos" else "Abrir créditos",
                    tint = EvoMuted,
                    modifier = Modifier.rotate(if (creditsOpen) 180f else 0f),
                )
            }
            if (creditsOpen) {
                Column(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    EvoCredit("Reloaded Evolution", "versión $EVOLUTION_VERSION, por Navilan.", EvoCyan)
                    EvoCredit("Pokémon Reloaded", "juego creado por Fer.")
                    EvoCredit("Reloaded OpenGMK", "aplicación original de Klisee, base de esta app.")
                    EvoCredit("Reloaded Online", "modo online de Zibelan.")
                    EvoCredit("OpenGMK", "motor que ejecuta el juego.")
                    Text("Licencias y avisos en Ajustes › Acerca de.", color = Color(0xFF7D889E), fontSize = 12.sp)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun EvoSmallButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(52.dp)
            .then(evoPress(enabled = enabled, onClick = onClick))
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(16.dp)),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = EvoCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = EvoText, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun EvoCredit(title: String, text: String, titleColor: Color = EvoText) {
    Row {
        Text(title, color = titleColor, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        Text(" · $text", color = Color(0xFFAEB8CC), fontSize = 12.5.sp)
    }
}

@Composable
private fun EvoTrainerCard(
    slot: SaveSlot?,
    art: SlotArt?,
    glow: Float,
    skin: Int? = null,
    savedSkin: Int? = null,
    skinAvailable: (Int) -> Boolean = { true },
    skinPreview: (Int) -> String? = { null },
    onSkin: (Int) -> Unit = {},
    evolution: Boolean = false,
) {
    // 7.3.17: las flechas solo sirven para mirar; la skin se pide al pulsar "Poner".
    var browse by remember(slot?.index, skin) { mutableStateOf(skin) }
    // Siguiente skin con dibujo hacia ese lado (las que no tienen dibujo se saltan).
    fun step(from: Int, dir: Int): Int {
        var n = from
        repeat(372) {
            n += dir
            if (n > 372) n = 1
            if (n < 1) n = 372
            if (skinAvailable(n)) return n
        }
        return from
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(
                Brush.linearGradient(
                    listOf(EvoSky.copy(alpha = 0.16f), EvoViolet.copy(alpha = 0.12f), EvoYellow.copy(alpha = 0.06f)),
                ),
            )
            .border(1.dp, EvoCyan.copy(alpha = 0.18f + 0.14f * glow), RoundedCornerShape(24.dp))
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(modifier = Modifier.width(140.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .width(124.dp)
                .height(166.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xFF070B16).copy(alpha = 0.6f))
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(150.dp)
                    .alpha(glow)
                    .background(Brush.radialGradient(listOf(EvoYellow.copy(alpha = 0.22f), Color.Transparent)), CircleShape),
            )
            // Copias recortadas: todas centradas y del mismo alto, en un recuadro fijo.
            // 7.3.23: sin plan B con el sprite pequeno; hasta la primera carga el cuadro queda vacio.
            val portrait = browse?.let(skinPreview) ?: art?.bigPath
            if (portrait != null) {
                // La imagen anterior se queda debajo hasta que la nueva carga: sin brincos.
                var shown by remember { mutableStateOf<String?>(null) }
                val previous = shown
                if (previous != null && previous != portrait) {
                    AsyncImage(
                        model = previous,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp),
                    )
                }
                AsyncImage(
                    model = portrait,
                    contentDescription = "Tu entrenador",
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.None,
                    onSuccess = { shown = portrait },
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 8.dp),
                )
            } else {
                Icon(Icons.Filled.Person, contentDescription = null, tint = EvoMuted, modifier = Modifier.size(64.dp))
            }
        }
        // Selector de skin: numeracion del truco CARA (P1-P10 principales, 1-362 entrenadores en 1.9.3).
        val b = browse
        if (slot != null && b != null) {
            var typed by remember(b) { mutableStateOf(if (b <= 10) "P$b" else (b - 10).toString()) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EvoRoundArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Anterior") { browse = step(b, -1) }
                BasicTextField(
                    value = typed,
                    onValueChange = { value ->
                        typed = value.filter { it.isDigit() }.take(3)
                        typed.toIntOrNull()?.takeIf { it in 1..362 && skinAvailable(it + 10) }?.let { browse = it + 10 }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = TextStyle(color = EvoText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                    cursorBrush = SolidColor(EvoCyan),
                    modifier = Modifier
                        .width(50.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF161D33))
                        .padding(vertical = 6.dp),
                )
                EvoRoundArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Siguiente") { browse = step(b, 1) }
            }
            val showPut = b != skin
            val showMine = savedSkin != null && (b != savedSkin || skin != savedSkin)
            if (showPut || showMine) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (showPut) {
                        EvoPill(Icons.Filled.Check, "Poner", filled = true) { onSkin(b) }
                    }
                    if (showMine) {
                        EvoPill(Icons.Filled.Refresh, "Mi skin", filled = false) {
                            browse = savedSkin
                            savedSkin?.let { mine -> if (skin != mine) onSkin(mine) }
                        }
                    }
                }
            }
            if (!showPut && savedSkin != null && skin != savedSkin) {
                Text("Se pondrá al cargar", color = EvoYellow, fontSize = 10.sp)
            }
        }
        }
        Column(
            modifier = Modifier.weight(1f).height(200.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (slot != null) "PARTIDA ${slot.index}" else "SIN PARTIDA",
                    color = EvoCyan, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.4.sp,
                )
                // 7.3.41: sello del modo de partidas (O = Original, E = Evolution)
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(if (evolution) 45f else 0f)
                        .background(if (evolution) EvoYellow else EvoCyan, if (evolution) RoundedCornerShape(5.dp) else CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (evolution) "E" else "O",
                        color = Color(0xFF04121F), fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.rotate(if (evolution) -45f else 0f),
                    )
                }
            }
            for (rowIndex in 0 until 2) {
                // Repartidos por todo el ancho (en horizontal se separan solos).
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (col in 0 until 3) {
                        val i = rowIndex * 3 + col
                        val party = art?.party.orEmpty()
                        val path = party.getOrNull(i)
                        // Tamano fijo: igual en vertical y en horizontal, sin montarse.
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.05f))
                                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (path != null) {
                                AsyncImage(
                                    model = path,
                                    contentDescription = "Pokémon ${i + 1}",
                                    contentScale = ContentScale.Fit,
                                    filterQuality = FilterQuality.None,
                                    modifier = Modifier.fillMaxSize().padding(3.dp),
                                )
                            } else {
                                Box(Modifier.size(6.dp).background(Color.White.copy(alpha = 0.15f), CircleShape))
                            }
                        }
                    }
                }
            }
            Column {
                Text(
                    if (slot == null) "Empieza una partida" else if (art?.party.orEmpty().isNotEmpty()) slot.name.orEmpty() else "",
                    color = EvoText, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                )
                Text(
                    if (slot == null) "Tu equipo saldrá aquí" else if (art?.party.orEmpty().isNotEmpty()) slot.place.orEmpty() else "",
                    color = EvoMuted, fontSize = 11.5.sp, maxLines = 1,
                )
            }
        }
    }
}


@Composable
private fun EvoRoundArrow(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .then(evoPress(onClick = onClick))
            .background(Color(0xFF123542))
            .border(1.dp, Color(0xFF2E5F73), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = EvoCyan, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun EvoPill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, filled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .then(evoPress(onClick = onClick))
            .background(if (filled) EvoCyan else Color(0xFF161D33))
            .border(1.dp, if (filled) EvoCyan else Color(0xFF2E5F73), shape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val tint = if (filled) Color(0xFF07202A) else EvoCyan
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}
