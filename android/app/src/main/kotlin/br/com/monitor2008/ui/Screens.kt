@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package br.com.monitor2008.ui

import br.com.monitor2008.data.SystemSettings
import br.com.monitor2008.data.FloatingPanel
import br.com.monitor2008.domain.FloatItem
import br.com.monitor2008.domain.DriveModeSetting
import br.com.monitor2008.domain.FloatRules
import android.app.Application
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.widget.Toast
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip as M3FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import br.com.monitor2008.data.AppChoice
import br.com.monitor2008.data.AppLauncher
import br.com.monitor2008.data.AutoConnect
import br.com.monitor2008.data.BtPermissions
import br.com.monitor2008.data.Features
import br.com.monitor2008.data.MediaWatcher
import br.com.monitor2008.data.PlaceFinder
import br.com.monitor2008.domain.RefuelMath
import br.com.monitor2008.data.VoiceAssistant
import br.com.monitor2008.domain.VoiceIntent
import br.com.monitor2008.domain.VoiceCommands
import br.com.monitor2008.data.RadioPlayer
import br.com.monitor2008.data.RadioBrowser
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.lifecycle.withResumed
import br.com.monitor2008.domain.VoiceNav
import br.com.monitor2008.domain.VoiceRefuel
import br.com.monitor2008.data.Store
import br.com.monitor2008.data.Updater
import br.com.monitor2008.data.ConnState
import br.com.monitor2008.domain.DtcInfo
import br.com.monitor2008.domain.FlowMethod
import br.com.monitor2008.domain.FuelGrade
import br.com.monitor2008.domain.HealthItem
import br.com.monitor2008.domain.HealthStatus
import br.com.monitor2008.domain.RefLine
import br.com.monitor2008.domain.Station
import br.com.monitor2008.domain.Tip
import br.com.monitor2008.domain.TipLevel
import br.com.monitor2008.domain.Vehicles
import br.com.monitor2008.domain.MaintState
import br.com.monitor2008.obd.Pid
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.util.Locale

internal val OkGreen = Color(0xFF4ADE80)
internal val Warn = Color(0xFFFBBF24)
internal val Bad = Color(0xFFF87171)

internal val BR = Locale("pt", "BR")
internal fun Double.f(d: Int = 1): String = String.format(BR, "%.${d}f", this)
internal fun Double?.f(d: Int = 1): String = this?.f(d) ?: "--"
private fun parse(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

enum class Tab(val label: String, val icon: String) {
    PAINEL("Painel", "⏱"), MIDIAS("Mídias", "🎵"), CONSUMO("Consumo", "⛽"), POSTOS("Postos", "📍"), SAUDE("Saúde", "❤"),
    MANUTENCAO("Manutenção", "🔧"), DIAGNOSTICO("Diagnóstico", "🔍"), AJUSTES("Ajustes", "⚙")
}

/**
 * Abas do menu: todas, sempre, com ícone, em qualquer velocidade. A versão 0.1.64 escondia as
 * abas com o carro andando (modo direção); o dono pediu para tirar isso e manter o resto.
 */
@Suppress("UNUSED_PARAMETER")
private fun visibleTabs(ui: UiState): List<Tab> = Tab.values().toList()

/**
 * Quatro tamanhos, escolhidos pela tela: multimídia (menu lateral); tela dividida com mapas ou
 * música (layout compacto, abaixo de [COMPACT_WIDTH]); celular (abas embaixo, uma coluna); e
 * janela flutuante (só os números principais).
 */
private val COMPACT_WIDTH = 800.dp

/** Abas que cabem na barra do celular; as outras ficam em "Mais". */
private val PHONE_TABS = listOf(Tab.PAINEL, Tab.MIDIAS, Tab.SAUDE, Tab.CONSUMO)

@Composable
fun MonitorApp(vm: MonitorEngine) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    // Ao ligar o carro o app volta na aba em que estava.
    val store = remember { Store(ctx.applicationContext) }
    var tab by remember { mutableStateOf(Tab.values().firstOrNull { it.name == store.lastTab } ?: Tab.PAINEL) }
    LaunchedEffect(tab) { store.lastTab = tab.name }
    // Confere se há versão nova ao abrir (no máximo a cada 6 h; sem internet, não mostra nada).
    LaunchedEffect(Unit) { Updater.get(ctx.applicationContext as Application).checkQuietly() }
    // Comando de voz: "abrir a saúde", "abrir o mapa", "tocar rádio", "abasteci cem reais...".
    val voice = remember { VoiceAssistant.get(ctx.applicationContext as Application) }
    val voiceAction by voice.action.collectAsStateWithLifecycle()
    // Rota, mapa, rádio, música e pausar são atendidos em data/VoiceActions (funcionam com o Monitor atrás);
    // aqui ficam os que precisam da tela: abrir uma aba e o registro de abastecimento.
    LaunchedEffect(voiceAction) {
        val a = voiceAction ?: return@LaunchedEffect
        val app = ctx.applicationContext as Application
        when (a.intent) {
            VoiceIntent.ABRIR -> when (val nav = a.nav) {
                // A aba Mídias atende (troca para Música ou Rádio e, se pediu "tocar", toca).
                VoiceNav.MUSICA, VoiceNav.RADIO -> tab = Tab.MIDIAS
                null -> voice.consumeAction()
                else -> { voice.consumeAction(); Tab.values().firstOrNull { it.name == nav.name }?.let { tab = it } }
            }
            // A aba Consumo abre o registro preenchido.
            VoiceIntent.ABASTECER -> tab = Tab.CONSUMO
            else -> voice.consumeAction()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < COMPACT_WIDTH
        // Janela flutuante: baixa, ou estreita e baixa. Celular em pé é estreito, mas alto.
        val mini = maxHeight < 320.dp || (maxWidth < 420.dp && maxHeight < 420.dp)
        val phone = maxWidth < 600.dp || maxHeight < 560.dp
        // Modo direção: se a aba aberta sumiu do menu, volta para o Painel.
        val tabs = visibleTabs(ui)
        LaunchedEffect(tabs) { if (tab !in tabs) tab = Tab.PAINEL }
        if (mini) MiniPanel(ui) else if (phone) PhoneLayout(ui, vm, tab) { tab = it } else Row(Modifier.fillMaxSize()) {
            NavigationRail(header = {
                // Botão de voz grande no menu da esquerda, visível em todas as abas (pedido do dono).
                BigVoiceButton(compact)
            }) {
                // Permite rolar as abas em multimídias de altura menor para nunca cortar Diagnóstico/Ajustes.
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Ícone grande e aba escolhida com fundo azul: dá para achar sem ler (análise de uso dirigindo).
                    val itemHeight = if (compact) 60.dp else 66.dp
                    tabs.forEach { t ->
                        NavigationRailItem(
                            selected = tab == t,
                            onClick = { tab = t },
                            icon = { Text(t.icon, fontSize = if (compact) 20.sp else 22.sp) },
                            label = {
                                Text(t.label, fontSize = if (compact) 13.sp else 15.sp,
                                    fontWeight = if (tab == t) FontWeight.Bold else FontWeight.Normal)
                            },
                            alwaysShowLabel = true,
                            colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                                indicatorColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier.height(itemHeight),
                        )
                    }
                }
            }
            // Margem maior à direita: a moldura do multimídia cobre a borda direita da tela (fotos da 0.1.15).
            Column(Modifier.fillMaxSize().padding(start = if (compact) 10.dp else 16.dp, top = 10.dp, bottom = 10.dp, end = 32.dp)) {
                CriticalBanner(ui)
                if (!ui.driving) {
                    UpdateBanner(ui.moving)
                    ui.missedNotice?.let { MissedBanner(it) { vm.dismissMissedNotice() } }
                    OdoCheckBanner(ui, vm) { tab = Tab.MANUTENCAO }
                }
                Box(Modifier.fillMaxWidth().weight(1f)) { TabContent(tab, ui, vm, compact, phone = false) }
                // Mapa, música e mini player em todas as abas (sem o mini player onde o player grande já aparece).
                Spacer(Modifier.height(8.dp))
                MediaBar(compact, showPlayer = tab != Tab.MIDIAS)
            }
        }
    }
    // Primeira abertura num aparelho novo: qual é o carro (consumo e dicas dependem do motor).
    if (ui.vehicle == null) VehicleDialog(vm)
    // Conversa do comando de voz (botão 🎤 Voz).
    VoiceOverlay(ui)
}

@Composable
private fun TabContent(tab: Tab, ui: UiState, vm: MonitorEngine, compact: Boolean, phone: Boolean) {
    when (tab) {
        Tab.PAINEL -> if (ui.driving) PainelDrive(ui, compact || phone) else if (compact) PainelCompact(ui) else PainelScreen(ui)
        Tab.MIDIAS -> MidiasScreen(ui, compact)
        Tab.CONSUMO -> ConsumoScreen(ui, vm, phone)
        Tab.POSTOS -> PostosScreen(ui, vm)
        Tab.SAUDE -> if (ui.driving) SaudeDrive(ui) else SaudeScreen(ui, vm, compact)
        Tab.MANUTENCAO -> ManutencaoScreen(ui, vm)
        Tab.DIAGNOSTICO -> DiagnosticoScreen(ui, vm)
        Tab.AJUSTES -> AjustesScreen(ui, vm)
    }
}

/**
 * Celular (ou tela pequena): telas em uma coluna e abas embaixo, ao alcance do polegar. Quatro abas
 * fixas e "Mais" com as outras. Sem a barra de mapa e música: a aba Mídias faz esse papel.
 */
@Composable
private fun PhoneLayout(ui: UiState, vm: MonitorEngine, tab: Tab, onTab: (Tab) -> Unit) {
    var more by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp, vertical = 10.dp)) {
            CriticalBanner(ui)
            if (!ui.driving) {
                UpdateBanner(ui.moving)
                ui.missedNotice?.let { MissedBanner(it) { vm.dismissMissedNotice() } }
                OdoCheckBanner(ui, vm) { onTab(Tab.MANUTENCAO) }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) { TabContent(tab, ui, vm, compact = true, phone = true) }
        }
        NavigationBar {
            val tabs = visibleTabs(ui)
            PHONE_TABS.filter { it in tabs }.forEach { t ->
                NavigationBarItem(
                    selected = tab == t, onClick = { onTab(t) }, icon = { Text(t.icon, fontSize = 20.sp) },
                    label = { Text(t.label, fontSize = 13.sp, maxLines = 1, fontWeight = if (tab == t) FontWeight.Bold else FontWeight.Normal) },
                    alwaysShowLabel = true,
                    colors = androidx.compose.material3.NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.primary),
                )
            }
            val voiceStart = rememberVoiceStart()
            NavigationBarItem(
                selected = false, onClick = voiceStart, icon = { Text("🎤", fontSize = 20.sp) },
                label = { Text("Voz", fontSize = 13.sp, maxLines = 1) }, alwaysShowLabel = true,
            )
            val inMore = tab !in PHONE_TABS
            // Modo direção andando: sem "Mais" (Postos, Manutenção etc. não servem dirigindo).
            val moreTabs = Tab.values().filter { it !in PHONE_TABS && it in tabs }
            if (moreTabs.isNotEmpty()) NavigationBarItem(
                selected = inMore, onClick = { more = true },
                icon = {
                    Box {
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            moreTabs.forEach { t ->
                                DropdownMenuItem(
                                    text = { Text(t.label, fontSize = 18.sp) },
                                    onClick = { onTab(t); more = false },
                                    modifier = Modifier.height(56.dp),
                                )
                            }
                        }
                    }
                },
                label = { Text(if (inMore) tab.label else "Mais", fontSize = 14.sp, maxLines = 1) }, alwaysShowLabel = true,
            )
        }
    }
}

/** Alerta grave (motor muito quente, bateria sem carga): faixa vermelha na largura toda, em todas as abas. */
@Composable
private fun CriticalBanner(ui: UiState) {
    ui.critical.forEach { a ->
        Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFB91C1C))) {
            Text("⚠ " + a.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        }
    }
}

/**
 * Painel no modo direção: 4 números grandes, sem textos explicativos (dá para ler numa olhada).
 * Velocidade, consumo agora, temperatura do motor e média do trajeto.
 */
@Composable
private fun PainelDrive(ui: UiState, narrow: Boolean) {
    val s = ui.sample
    val cv = consumoView(ui)
    val size = if (narrow) 60.sp else 110.sp
    val hot = (s?.coolantC ?: 0.0) > 105
    val gap = Arrangement.spacedBy(if (narrow) 10.dp else 16.dp)
    Column(Modifier.fillMaxSize(), verticalArrangement = gap) {
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = gap) {
            Metric("Velocidade", s?.speedKmh?.let { Math.round(it).toString() } ?: "—", "km/h", Modifier.weight(1f).fillMaxHeight(), valueSize = size)
            Metric("Consumo agora", cv.value, cv.unit, Modifier.weight(1f).fillMaxHeight(), valueSize = size, color = cv.color)
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = gap) {
            Metric("Motor", s?.coolantC?.let { Math.round(it).toString() } ?: "—", "°C", Modifier.weight(1f).fillMaxHeight(),
                valueSize = size, color = if (hot) Bad else Color.Unspecified)
            Metric("Média do trajeto", ui.tripAvgKmPerL.f(), "km/l", Modifier.weight(1f).fillMaxHeight(), valueSize = size)
        }
    }
}

/** Saúde no modo direção: só o que está fora do normal, em letra grande; detalhes com o carro parado. */
@Composable
private fun SaudeDrive(ui: UiState) {
    val off = ui.health.filter { it.status == HealthStatus.ALERTA || it.status == HealthStatus.ATENCAO }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (off.isEmpty()) {
            Text("✓ Tudo normal", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = OkGreen)
        }
        off.forEach { item ->
            val color = statusColor(item.status)
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(item.title, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(statusLabel(item.status), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color)
                }
            }
        }
        Text("Detalhes e gráficos com o carro parado.", fontSize = 18.sp)
    }
}

/** Aviso de km rodados sem o app conectado (domain/MissedDistance). */
@Composable
private fun MissedBanner(text: String, onOk: () -> Unit) {
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, fontSize = 15.sp, color = Warn, modifier = Modifier.weight(1f))
            OutlinedButton(onOk, Modifier.height(56.dp)) { Text("OK", fontSize = 17.sp) }
        }
    }
}

/** Escolha do carro na primeira abertura. Não fecha sem escolher. */
@Composable
private fun VehicleDialog(vm: MonitorEngine) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text("Qual é este carro?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("O consumo e as dicas de manutenção dependem do motor. Dá para mudar depois em Ajustes.", fontSize = 16.sp)
                Vehicles.all.forEach { v ->
                    Button({ vm.setVehicle(v.id) }, Modifier.fillMaxWidth().height(64.dp)) {
                        Text("${v.name} ${v.engine.substringBefore(" (")}", fontSize = 18.sp)
                    }
                }
            }
        },
        confirmButton = {},
    )
}

/** Janela flutuante: só o que importa dirigindo, em letra grande. */
@Composable
private fun MiniPanel(ui: UiState) {
    val s = ui.sample
    Column(Modifier.fillMaxSize().padding(8.dp), verticalArrangement = Arrangement.SpaceEvenly) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(s?.speedKmh?.let { Math.round(it).toString() } ?: "--", fontSize = 40.sp, fontWeight = FontWeight.Bold)
            Text(" km/h", fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
            Spacer(Modifier.weight(1f))
            val cv = consumoView(ui)
            Text(cv.value, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = cv.color)
            Text(" ${cv.unit}", fontSize = 14.sp, modifier = Modifier.padding(bottom = 6.dp))
        }
        Row {
            Text("${s?.rpm?.let { Math.round(it).toString() } ?: "--"} rpm", fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            val hot = (s?.coolantC ?: 0.0) > 105
            Text("${s?.coolantC?.let { Math.round(it).toString() } ?: "--"} °C", fontSize = 16.sp, color = if (hot) Bad else Color.Unspecified)
        }
        val alerts = ui.health.count { it.status == HealthStatus.ALERTA }
        if (alerts > 0) Text("$alerts alerta(s) em Saúde", color = Bad, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---------- componentes ----------

/**
 * Botões de destaque e opção selecionada: contorno grosso e texto na cor de destaque, sem fundo.
 * Nos multimídias do dono, botão com fundo azul (claro ou escuro) sai quase branco na tela e o texto
 * some (fotos da 0.1.17, 0.1.23 e 0.1.40: "Mapa", "Ler falhas", opção selecionada); os botões de
 * contorno sempre saíram legíveis.
 */
internal val StrongBlue = Color(0xFF1E3A8A)

@Composable
internal fun Button(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit,
) = OutlinedButton(
    onClick, modifier, enabled,
    border = BorderStroke(3.dp, if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline),
    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
    content = content,
)

@Composable
internal fun FilterChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val check: (@Composable () -> Unit)? = if (selected) { { Text("✓", fontWeight = FontWeight.Bold) } } else null
    M3FilterChip(
    selected = selected, onClick = onClick, label = label, modifier = modifier, enabled = enabled,
    leadingIcon = check,
    colors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = Color.Transparent,
        selectedLabelColor = MaterialTheme.colorScheme.primary,
        selectedLeadingIconColor = MaterialTheme.colorScheme.primary,
    ),
    border = FilterChipDefaults.filterChipBorder(
        enabled = enabled, selected = selected,
        selectedBorderColor = MaterialTheme.colorScheme.primary, selectedBorderWidth = 3.dp,
    ),
    )
}

@Composable
internal fun Metric(
    label: String, value: String, unit: String, modifier: Modifier = Modifier, big: Boolean = false,
    color: Color = Color.Unspecified, valueSize: TextUnit = if (big) 96.sp else 40.sp,
) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp)) {
            Text(label.uppercase(), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = valueSize, fontWeight = FontWeight.Bold, color = color)
                Spacer(Modifier.width(6.dp))
                Text(unit, fontSize = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = if (big) 14.dp else 6.dp))
            }
        }
    }
}

@Composable
private fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit, enabled: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onMinus, enabled = enabled, modifier = Modifier.size(56.dp), contentPadding = PaddingValues(0.dp)) { Text("−", fontSize = 26.sp) }
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(80.dp), textAlign = TextAlign.Center)
        OutlinedButton(onClick = onPlus, enabled = enabled, modifier = Modifier.size(56.dp), contentPadding = PaddingValues(0.dp)) { Text("+", fontSize = 26.sp) }
    }
}

/** Linha dos últimos valores; [capacity] pontos ocupam a largura toda, [gridStep] marca as linhas de fundo. */
@Composable
private fun Spark(
    values: List<Double>, modifier: Modifier = Modifier, max: Double = 30.0, capacity: Int = 120,
    gridStep: Double = 10.0, color: Color = OkGreen,
) {
    Canvas(modifier) {
        var g = 0.0
        while (g <= max) {
            val y = size.height - (g / max * size.height).toFloat()
            drawLine(Color(0x33FFFFFF), Offset(0f, y), Offset(size.width, y), 1f)
            g += gridStep
        }
        if (values.size < 2) return@Canvas
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (capacity - 1).toFloat()
            val y = size.height - (v.coerceIn(0.0, max) / max * size.height).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 6f, cap = StrokeCap.Round))
    }
}

/** Consumo para mostrar: andando = km/l; parado com o motor ligado = L/h; motor desligado = aviso. */
internal data class ConsumoView(val value: String, val unit: String, val note: String, val color: Color)

internal fun consumoView(ui: UiState): ConsumoView {
    val s = ui.sample
    val running = (s?.rpm ?: 0.0) > 400
    val moving = (s?.speedKmh ?: 0.0) >= 1
    return when {
        s == null -> ConsumoView("—", "", "sem dados", Color.Unspecified)
        !running && !moving -> ConsumoView("—", "", "Motor desligado", Color.Unspecified)
        !moving -> ConsumoView(ui.litersPerHour.f(1).replace("--", "—"), "L/h", "Parado · ${methodLabel(ui.method)}", OkGreen)
        else -> ConsumoView(ui.kmPerL.f().replace("--", "—"), "km/l", "${ui.litersPerHour.f(2)} L/h · ${methodLabel(ui.method)}",
            if ((ui.kmPerL ?: 99.0) < 7) Warn else OkGreen)
    }
}

/** Resumo da Saúde numa linha, para o Painel. Null = tudo ok. */
internal fun saudeResumo(ui: UiState): Pair<String, Color>? {
    val alerts = ui.health.filter { it.status == HealthStatus.ALERTA }
    val warns = ui.health.filter { it.status == HealthStatus.ATENCAO }
    if (alerts.isEmpty() && warns.isEmpty()) return null
    val names = (alerts + warns).take(2).joinToString(" · ") { it.title.substringBefore(" (") }
    return "Saúde: $names" to (if (alerts.isNotEmpty()) Bad else Warn)
}

// ---------- telas ----------

@Composable
private fun PainelScreen(ui: UiState) {
    val s = ui.sample
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (ui.simulated) {
        Text("DADOS SIMULADOS · ligue o adaptador em Ajustes", color = Warn, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    } else if (ui.conn.state != ConnState.CONNECTED) {
        Text(ui.conn.message.ifBlank { "Aguardando o adaptador..." }, color = Warn, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
    Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.fillMaxWidth().weight(1f), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp).fillMaxSize()) {
                    Text("VELOCIDADE", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(s?.speedKmh?.let { Math.round(it).toString() } ?: "—", fontSize = 120.sp, fontWeight = FontWeight.Bold)
                        Text(" km/h", fontSize = 24.sp, modifier = Modifier.padding(bottom = 20.dp))
                    }
                    saudeResumo(ui)?.let { (t, c) -> Text(t, color = c, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Spacer(Modifier.height(8.dp))
                    Spark(ui.speedHistory, Modifier.fillMaxWidth().weight(1f), max = 140.0, capacity = 240, gridStep = 40.0, color = Color(0xFF38BDF8))
                }
            }
            Metric("Rotação", s?.rpm?.let { Math.round(it).toString() } ?: "—", "rpm", Modifier.fillMaxWidth())
        }
        Column(Modifier.weight(1.2f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card(Modifier.fillMaxWidth().weight(1f), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp).fillMaxSize()) {
                    Text("CONSUMO AGORA", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                    val cv = consumoView(ui)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(cv.value, fontSize = 96.sp, fontWeight = FontWeight.Bold, color = cv.color)
                        Text(" ${cv.unit}", fontSize = 22.sp, modifier = Modifier.padding(bottom = 14.dp))
                    }
                    Text(cv.note, fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Spark(ui.history, Modifier.fillMaxWidth().weight(1f))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("Média do trajeto", ui.tripAvgKmPerL.f(), "km/l", Modifier.weight(1f))
                Metric("Distância", ui.tripKm.f(1), "km", Modifier.weight(1f))
            }
        }
        Column(Modifier.weight(0.8f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Metric("Temp. do motor", s?.coolantC?.let { Math.round(it).toString() } ?: "--", "°C", Modifier.fillMaxWidth(),
                color = if ((s?.coolantC ?: 0.0) > 105) Bad else Color.Unspecified)
            Metric("Bateria", s?.batteryV.f(1), "V", Modifier.fillMaxWidth())
            // Carro que não informa o nível de combustível (o 2008 não informa): no lugar, o custo do trajeto.
            if (s?.fuelLevelPct != null) {
                Metric("Combustível", Math.round(s.fuelLevelPct).toString(), "%", Modifier.fillMaxWidth(),
                    color = if (s.fuelLevelPct < 12) Bad else Color.Unspecified)
            } else {
                Metric("Custo do trajeto", "R$ " + (ui.tripLiters * ui.fuelPrice).f(2), "", Modifier.fillMaxWidth(), valueSize = 34.sp)
            }
            // Pedido do dono: velocidade média do trajeto no Painel (o ar de admissão segue no Diagnóstico).
            Metric("Vel. média do trajeto", ui.tripAvgSpeed.f(0), "km/h", Modifier.fillMaxWidth())
        }
    }
    }
}

/** Painel para meia tela (ao lado de mapas ou música): os mesmos dados, em duas colunas. */
@Composable
private fun PainelCompact(ui: UiState) {
    val s = ui.sample
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (ui.simulated) {
            Text("DADOS SIMULADOS", color = Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        } else if (ui.conn.state != ConnState.CONNECTED) {
            Text(ui.conn.message.ifBlank { "Aguardando o adaptador..." }, color = Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        val gap = Arrangement.spacedBy(10.dp)
        Row(horizontalArrangement = gap) {
            Metric("Velocidade", s?.speedKmh?.let { Math.round(it).toString() } ?: "--", "km/h", Modifier.weight(1f), valueSize = 56.sp)
            val cv = consumoView(ui)
            Metric("Consumo", cv.value, cv.unit, Modifier.weight(1f), valueSize = 56.sp, color = cv.color)
        }
        Row(horizontalArrangement = gap) {
            Metric("Rotação", s?.rpm?.let { Math.round(it).toString() } ?: "--", "rpm", Modifier.weight(1f), valueSize = 32.sp)
            Metric("Temp. motor", s?.coolantC?.let { Math.round(it).toString() } ?: "--", "°C", Modifier.weight(1f), valueSize = 32.sp,
                color = if ((s?.coolantC ?: 0.0) > 105) Bad else Color.Unspecified)
        }
        Row(horizontalArrangement = gap) {
            Metric("Média trajeto", ui.tripAvgKmPerL.f(), "km/l", Modifier.weight(1f), valueSize = 32.sp)
            Metric("Vel. média", ui.tripAvgSpeed.f(0), "km/h", Modifier.weight(1f), valueSize = 32.sp)
        }
        Row(horizontalArrangement = gap) {
            Metric("Distância", ui.tripKm.f(1), "km", Modifier.weight(1f), valueSize = 32.sp)
            Metric("Bateria", s?.batteryV.f(1), "V", Modifier.weight(1f), valueSize = 32.sp)
        }
        saudeResumo(ui)?.let { (t, c) -> Text(t, color = c, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
    }
}

// ---------- mapa e música ao lado ----------

/**
 * Atalhos para abrir o mapa ou a música na outra metade da tela, e o mini player do que está
 * tocando. No layout compacto (tela dividida) os botões ficam em cima e o player embaixo.
 */
@Composable
private fun MediaBar(compact: Boolean, showPlayer: Boolean) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as Application
    val media = remember { MediaWatcher.get(app) }
    val launcher = remember { AppLauncher(app) }
    val activity = remember(ctx) { ctx.findActivity() }
    val now by media.now.collectAsStateWithLifecycle()
    val allowed by media.allowed.collectAsStateWithLifecycle()
    fun open(result: String?) { if (result != null) Toast.makeText(ctx, result, Toast.LENGTH_LONG).show() }

    val buttons: @Composable () -> Unit = {
        Button({ open(launcher.openMap(activity)) }, Modifier.height(56.dp)) { Text("Mapa", fontSize = 17.sp) }
        OutlinedButton({ open(launcher.openMusic(activity)) }, Modifier.height(56.dp)) { Text("Música", fontSize = 17.sp) }
        VoiceButton()
    }
    // Botões antes do nome da música: no fim da linha eles ficavam cortados pela moldura do multimídia.
    val player: @Composable (Modifier) -> Unit = { mod ->
        Row(mod, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val n = now
            if (compact && allowed && n != null) {
                MediaKey("⏮") { media.previous() }
                MediaKey(if (n.playing) "⏸" else "▶") { media.playPause() }
                MediaKey("⏭") { media.next() }
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                when {
                    !allowed && Features.mediaControl -> OutlinedButton({ SystemSettings.notificationAccess(ctx) }, Modifier.height(56.dp)) {
                        Text("Liberar a música tocando", fontSize = 15.sp)
                    }
                    n == null -> Text("Nada tocando", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {
                        // O app Bluetooth do multimídia (música do celular) costuma não mandar o nome da faixa.
                        val bt = n.app.contains("bluetooth", ignoreCase = true)
                        val title = n.title?.takeIf { it.isNotBlank() && it != n.app } ?: if (bt) "Música do celular (Bluetooth)" else n.app
                        val sub = listOfNotNull(n.artist, n.app.takeIf { !bt || n.title != null }).distinct().filter { it != title }
                        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (sub.isNotEmpty()) Text(sub.joinToString(" · "), fontSize = 14.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        if (compact) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons() }
                if (showPlayer) player(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                // Música primeiro, à esquerda (mais perto do motorista) e maiores: é o que mais se usa dirigindo.
                val n = now
                if (showPlayer && allowed && n != null) {
                    MediaKey("⏮", 72.dp) { media.previous() }
                    MediaKey(if (n.playing) "⏸" else "▶", 72.dp) { media.playPause() }
                    MediaKey("⏭", 72.dp) { media.next() }
                    Spacer(Modifier.width(6.dp))
                }
                buttons()
                if (showPlayer) {
                    Spacer(Modifier.width(6.dp))
                    player(Modifier.weight(1f))
                }
            }
        }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
internal fun MediaKey(symbol: String, size: androidx.compose.ui.unit.Dp = 56.dp, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.size(size), contentPadding = PaddingValues(0.dp)) {
        Text(symbol, fontSize = if (size > 60.dp) 28.sp else 22.sp)
    }
}

/** Escolha dos apps de mapa e música e liberação do mini player. */
@Composable
private fun MapMusicSettings() {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as Application
    val launcher = remember { AppLauncher(app) }
    val media = remember { MediaWatcher.get(app) }
    val allowed by media.allowed.collectAsStateWithLifecycle()
    val maps = remember { launcher.mapApps() }
    val musics = remember { launcher.musicApps() }
    var mapPkg by remember { mutableStateOf(launcher.mapPackage ?: maps.firstOrNull()?.pkg) }
    var musicPkg by remember { mutableStateOf(launcher.musicPackage ?: musics.firstOrNull()?.pkg) }

    Text("Mapa e música", fontSize = 22.sp, fontWeight = FontWeight.Bold)
    Text("Com a tela dividida, Mapa e Música abrem na outra metade. Em tela cheia, o Monitor vira janela flutuante.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
    Text("App de mapa", fontSize = 18.sp)
    AppChips(maps, mapPkg, "Nenhum app de mapa instalado.") { mapPkg = it; launcher.mapPackage = it }
    Text("App de música", fontSize = 18.sp)
    AppChips(musics, musicPkg, "Nenhum app de música instalado.") { musicPkg = it; launcher.musicPackage = it }
    if (!Features.mediaControl) {
        // APK do celular: sem acesso a notificações (bloqueado pelo Play Protect fora da loja).
    } else if (allowed) {
        Text("Mini player ativado: o Painel mostra a música tocando.", color = OkGreen, fontSize = 15.sp)
    } else {
        Button({ SystemSettings.notificationAccess(ctx) }, Modifier.height(56.dp)) {
            Text("Mostrar a música tocando no Painel", fontSize = 17.sp)
        }
        Text("Abre \"acesso a notificações\": ative o Monitor 2008. É o que permite ver e controlar a música; " +
            "o app não lê nem guarda suas notificações.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

@Composable
private fun AppChips(apps: List<AppChoice>, selected: String?, empty: String, onSelect: (String) -> Unit) {
    if (apps.isEmpty()) {
        Text(empty, color = Warn)
        return
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        apps.forEach { a ->
            FilterChip(selected = a.pkg == selected, onClick = { onSelect(a.pkg) },
                label = { Text(a.label, fontSize = 18.sp) }, modifier = Modifier.height(56.dp))
        }
    }
}

private fun methodLabel(m: FlowMethod?) = when (m) {
    FlowMethod.FUEL_RATE -> "taxa de combustível"
    FlowMethod.MAF -> "fluxo de ar (MAF)"
    FlowMethod.MAP -> "pressão do coletor (MAP)"
    null -> "sem dados"
}

@Composable
private fun ConsumoScreen(ui: UiState, vm: MonitorEngine, phone: Boolean = false) {
    val ctx = LocalContext.current
    var dialog by remember { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Consumo", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        val since = ui.tripSinceDay?.let { LocalDate.ofEpochDay(it) }
        Text(
            "Trajeto: soma todas as viagens " +
                (since?.let { "desde %02d/%02d/%d".format(it.dayOfMonth, it.monthValue, it.year) } ?: "até você zerar") +
                " · ${Math.round(ui.tripKm)} km em ${ui.tripMinutes / 60} h ${ui.tripMinutes % 60} min",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
        )
        if (phone) {
            Metric("Média do trajeto", ui.tripAvgKmPerL.f(), "km/l", Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Metric("Combustível", ui.tripLiters.f(1), "L", Modifier.weight(1f), valueSize = 30.sp)
                Metric("Vel. média", ui.tripAvgSpeed.f(0), "km/h", Modifier.weight(1f), valueSize = 30.sp)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("Média do trajeto", ui.tripAvgKmPerL.f(), "km/l", Modifier.weight(1f))
                Metric("Combustível usado", ui.tripLiters.f(2), "L", Modifier.weight(1f))
                Metric("Velocidade média", ui.tripAvgSpeed.f(0), "km/h", Modifier.weight(1f))
            }
        }
        Text("Custo do trajeto: R$ ${(ui.tripLiters * ui.fuelPrice).f(2)} · ${ui.tripAvgL100.f(1)} L/100 km")
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.padding(16.dp)) {
                Text("km/l nos últimos minutos", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (ui.history.size < 2) {
                    Text("O gráfico aparece com o carro andando (parado não existe km/l).", fontSize = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                }
                Spark(ui.history, Modifier.fillMaxWidth().height(140.dp).padding(top = 8.dp))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { dialog = true }, enabled = !ui.moving, modifier = Modifier.height(60.dp)) { Text("Registrar abastecimento", fontSize = 18.sp) }
            OutlinedButton(onClick = { confirmReset = true }, modifier = Modifier.height(60.dp)) { Text("Zerar trajeto", fontSize = 18.sp) }
            if (ui.moving) Text("Pare o carro para registrar.")
        }
        Text("Abastecimentos", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        if (ui.refuels.isEmpty()) Text("Nenhum registro ainda. Dois tanques cheios seguidos calibram o consumo.")
        ui.refuels.take(8).forEach { r ->
            val day = LocalDate.ofEpochDay(r.epochDay)
            Text("%02d/%02d · %s L · R$ %s/L%s%s".format(day.dayOfMonth, day.monthValue, r.liters.f(1), r.pricePerLiter.f(2),
                if (r.full) " · cheio" else " · parcial", r.realKmPerL?.let { " · ${it.f(1)} km/l real" } ?: ""))
        }
    }
    // Abastecimento falado ("abasteci cem reais a seis e onze"): abre o registro já preenchido.
    val voice = remember { VoiceAssistant.get(ctx.applicationContext as Application) }
    val voiceAction by voice.action.collectAsStateWithLifecycle()
    var prefill by remember { mutableStateOf<VoiceRefuel?>(null) }
    LaunchedEffect(voiceAction) {
        val a = voiceAction ?: return@LaunchedEffect
        if (a.intent != VoiceIntent.ABASTECER) return@LaunchedEffect
        voice.consumeAction()
        if (!ui.moving) { prefill = a.refuel; dialog = true }
    }
    if (dialog) RefuelDialog(ui.fuelPrice, ui.ethanolFraction >= 0.9, vm, prefill, onDismiss = { dialog = false; prefill = null }) { l, p, full, eth, place ->
        vm.registerRefuel(l, p, full, eth, place); dialog = false; prefill = null
    }
    if (confirmReset) AlertDialog(
        onDismissRequest = { confirmReset = false },
        title = { Text("Zerar trajeto") },
        text = { Text("Apaga a soma de ${Math.round(ui.tripKm)} km: média de consumo, velocidade média, combustível e custo. Os abastecimentos e a Saúde não são apagados.") },
        confirmButton = { TextButton(onClick = { vm.resetTrip(); confirmReset = false }) { Text("Zerar") } },
        dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancelar") } },
    )
}

/**
 * Abastecimento: litros, preço, tanque cheio, combustível e o posto. O local vem do GPS do
 * multimídia e o endereço pela internet; se já houver posto registrado a menos de 150 m, é ele.
 */
private enum class LocProblem { NO_PERMISSION, LOCATION_OFF, NO_FIX }

@Composable
private fun RefuelDialog(
    price: Double, ethanolNow: Boolean, vm: MonitorEngine, prefill: VoiceRefuel?, onDismiss: () -> Unit,
    onSave: (Double, Double, Boolean, Boolean, StationDraft?) -> Unit,
) {
    val ctx = LocalContext.current
    val prefs = remember { Store(ctx.applicationContext) }
    // Preenchido pelo comando de voz, quando veio de lá: valor pago (ou litros), preço, cheio, combustível.
    var liters by remember { mutableStateOf(prefill?.takeIf { it.amount == null }?.liters?.f(2) ?: "") }
    var money by remember { mutableStateOf(prefill?.amount?.f(2) ?: "") }
    var byMoney by remember { mutableStateOf(prefill?.let { it.amount != null || it.liters == null && prefs.refuelByMoney } ?: prefs.refuelByMoney) }
    var p by remember { mutableStateOf((prefill?.pricePerLiter ?: price).f(2)) }
    var full by remember { mutableStateOf(prefill?.full ?: true) }
    var ethanol by remember { mutableStateOf(prefill?.ethanol ?: ethanolNow) }
    var allowed by remember { mutableStateOf(PlaceFinder.allowed(ctx)) }
    var loc by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var locState by remember { mutableStateOf("Localizando o posto...") }
    var name by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var known by remember { mutableStateOf<Station?>(null) }
    var useLocation by remember { mutableStateOf(true) }
    // Por que não achou o posto: decide o botão de solução que aparece (permitir, ligar a localização, tentar de novo).
    var problem by remember { mutableStateOf<LocProblem?>(null) }
    var attempt by remember { mutableStateOf(0) }
    var searching by remember { mutableStateOf(true) }
    var askedByButton by remember { mutableStateOf(false) }
    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok
        // Recusada antes com "não perguntar de novo": o Android nem mostra o pedido; abre os ajustes do app.
        if (!ok && askedByButton) {
            SystemSettings.app(ctx)
        }
        askedByButton = false
    }
    LaunchedEffect(Unit) { if (!allowed) askLocation.launch(PlaceFinder.permission) }
    // Volta dos ajustes do Android (permissão ou localização ligada): tenta de novo sozinho.
    LifecycleResumeEffect(Unit) {
        val now = PlaceFinder.allowed(ctx)
        if (now != allowed) allowed = now
        else if (loc == null && !searching && problem != LocProblem.NO_FIX) attempt++
        onPauseOrDispose { }
    }
    LaunchedEffect(allowed, attempt) {
        if (loc != null) return@LaunchedEffect
        problem = null
        if (!allowed) { problem = LocProblem.NO_PERMISSION; searching = false; locState = "O app não tem permissão de localização."; return@LaunchedEffect }
        if (!PlaceFinder.locationOn(ctx)) { problem = LocProblem.LOCATION_OFF; searching = false; locState = "A localização do aparelho está desligada."; return@LaunchedEffect }
        searching = true
        locState = "Localizando o posto..."
        val fix = PlaceFinder.current(ctx, timeoutMs = 10_000)
        searching = false
        if (fix == null) {
            problem = LocProblem.NO_FIX
            locState = "O GPS não achou a posição agora (cobertura do posto atrapalha). Tente de novo ou escolha um posto já registrado."
            return@LaunchedEffect
        }
        loc = fix.latitude to fix.longitude
        val k = vm.stationNear(fix.latitude, fix.longitude)
        known = k
        if (k != null) {
            name = k.name; address = k.address
            locState = "Posto já registrado"
        } else {
            address = PlaceFinder.address(ctx, fix.latitude, fix.longitude) ?: ""
            name = if (address.isNotBlank()) "Posto - " + address.substringBefore(" - ") else "Posto"
            locState = if (address.isNotBlank()) "Posto novo: confira o nome (ex.: Shell, Ipiranga)" else "Posto novo (sem internet para o endereço)"
        }
    }
    val pr = parse(p)
    // Valor pago: litros = valor ÷ preço da bomba.
    val l = if (byMoney) RefuelMath.litersFromAmount(parse(money), pr) else parse(liters)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Registrar abastecimento") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = byMoney, onClick = { byMoney = true; prefs.refuelByMoney = true },
                        label = { Text("Valor pago (R$)", fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
                    FilterChip(selected = !byMoney, onClick = { byMoney = false; prefs.refuelByMoney = false },
                        label = { Text("Litros", fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
                }
                if (byMoney) {
                    OutlinedTextField(money, { money = it }, label = { Text("Valor pago (R$)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                } else {
                    OutlinedTextField(liters, { liters = it }, label = { Text("Litros") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                OutlinedTextField(p, { p = it }, label = { Text("Preço por litro na bomba (R$)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (byMoney) Text(
                    if (l != null) "= ${l.f(2)} litros" else "Digite o valor pago e o preço do litro: o app calcula os litros.",
                    fontSize = if (l != null) 22.sp else 14.sp, fontWeight = if (l != null) FontWeight.Bold else FontWeight.Normal,
                    color = if (l != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) { Switch(full, { full = it }); Spacer(Modifier.width(10.dp)); Text("Tanque cheio") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !ethanol, onClick = { ethanol = false }, label = { Text("Gasolina", fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
                    FilterChip(selected = ethanol, onClick = { ethanol = true }, label = { Text("Etanol", fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
                }
                Text("Posto", fontWeight = FontWeight.SemiBold)
                Text(locState, fontSize = 14.sp, color = if (loc == null && !searching) Warn else MaterialTheme.colorScheme.onSurfaceVariant)
                if (loc == null) when (problem) {
                    LocProblem.NO_PERMISSION -> Button({ askedByButton = true; askLocation.launch(PlaceFinder.permission) }, Modifier.height(56.dp)) {
                        Text("Permitir localização", fontSize = 17.sp)
                    }
                    LocProblem.LOCATION_OFF -> Button({
                        SystemSettings.location(ctx)
                    }, Modifier.height(56.dp)) { Text("Ligar a localização", fontSize = 17.sp) }
                    LocProblem.NO_FIX -> Button({ attempt++ }, Modifier.height(56.dp)) { Text("Tentar de novo", fontSize = 17.sp) }
                    null -> {}
                }
                // Sem GPS: escolher um posto já registrado.
                val known0 = vm.ui.value.stations
                if (loc == null && !searching && known0.isNotEmpty()) {
                    Text("Ou escolha o posto:", fontSize = 14.sp)
                    known0.take(6).forEach { st ->
                        Button({
                            loc = st.lat to st.lon; known = st; name = st.name; address = st.address
                            locState = "Posto escolhido da lista"
                        }, Modifier.fillMaxWidth().height(56.dp)) { Text(st.name, fontSize = 16.sp, maxLines = 1) }
                    }
                }
                if (loc != null) {
                    if (address.isNotBlank()) Text(address, fontSize = 14.sp)
                    OutlinedTextField(name, { name = it }, label = { Text("Nome do posto") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(useLocation, { useLocation = it }); Spacer(Modifier.width(10.dp)); Text("Registrar este posto")
                    }
                }
                if (!full) Text("Parcial não mede o combustível do posto (mistura com o que já havia). Para a nota, prefira tanque cheio.",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val place = loc?.takeIf { useLocation }?.let { (la, lo) -> StationDraft(la, lo, name, address) }
                onSave(l!!, pr!!, full, ethanol, place)
            }, enabled = l != null && l > 0 && pr != null && pr > 0) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---------- Postos (qualidade do combustível) ----------

private fun gradeView(g: FuelGrade) = when (g) {
    FuelGrade.BOA -> "COMBUSTÍVEL BOM" to OkGreen
    FuelGrade.NORMAL -> "NORMAL" to Color(0xFF38BDF8)
    FuelGrade.SUSPEITA -> "SUSPEITO · EVITAR" to Bad
    FuelGrade.POUCOS_DADOS -> "POUCOS DADOS" to Color(0xFF94A3B8)
}

@Composable
private fun PostosScreen(ui: UiState, vm: MonitorEngine) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val launcher = remember { AppLauncher(ctx.applicationContext) }
    var renaming by remember { mutableStateOf<Station?>(null) }
    // Distância dos postos: pega a localização ao abrir a aba (se a permissão já foi dada no abastecimento).
    LaunchedEffect(Unit) {
        PlaceFinder.current(ctx, timeoutMs = 8_000)?.let { vm.updateLocation(it.latitude, it.longitude) }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Postos", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(
            "A nota vem do que o seu carro mostrou rodando com o combustível de cada posto: litros gastos para o ar " +
                "admitido, avanço de ignição e correção da mistura, comparados com o normal do carro. É estimativa, não laudo.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
        )
        if (ui.stationRatings.isEmpty()) {
            Text("Nenhum posto ainda. Ao registrar um abastecimento (aba Consumo), o app guarda o posto pelo GPS.", fontSize = 17.sp)
            Text("Para a nota: abasteça com tanque cheio. Depois de 3 tanques do mesmo combustível o app já compara.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
        }
        ui.stationRatings.forEach { r ->
            val (label, color) = gradeView(r.grade)
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(r.station.name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val info = listOfNotNull(
                            r.distanceKm?.let { if (it < 1) "${Math.round(it * 1000)} m" else "${it.f(1)} km" },
                            r.lastPrice?.let { "R$ ${it.f(2)}/L" },
                            "${r.visits} abastecimento(s)",
                        ).joinToString(" · ")
                        Text(info, fontSize = 15.sp)
                        if (r.station.address.isNotBlank()) Text(r.station.address, fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.summary, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({
                            launcher.navigateTo(r.station.lat, r.station.lon, r.station.name, activity)
                                ?.let { Toast.makeText(ctx, it, Toast.LENGTH_LONG).show() }
                        }, Modifier.height(56.dp)) { Text("Ir", fontSize = 18.sp) }
                        OutlinedButton({ renaming = r.station }, Modifier.height(56.dp), enabled = !ui.moving) { Text("Renomear", fontSize = 15.sp) }
                    }
                }
            }
        }
    }
    renaming?.let { st ->
        var name by remember(st.id) { mutableStateOf(st.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Nome do posto") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Ex.: Shell Av. Brasil") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.renameStation(st.id, name); renaming = null }, enabled = name.isNotBlank()) { Text("Salvar") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } },
        )
    }
}

// ---------- Saúde (manutenção preventiva) ----------

private fun statusColor(st: HealthStatus) = when (st) {
    HealthStatus.OK -> OkGreen
    HealthStatus.ATENCAO -> Warn
    HealthStatus.ALERTA -> Bad
    HealthStatus.APRENDENDO -> Color(0xFF94A3B8)
}

private fun statusLabel(st: HealthStatus) = when (st) {
    HealthStatus.OK -> "OK"
    HealthStatus.ATENCAO -> "ATENÇÃO"
    HealthStatus.ALERTA -> "ALERTA"
    HealthStatus.APRENDENDO -> "APRENDENDO"
}

@Composable
private fun SaudeScreen(ui: UiState, vm: MonitorEngine, compact: Boolean) {
    var tips by remember { mutableStateOf<List<Tip>?>(null) }
    // Alertas primeiro, depois atenção; "aprendendo" por último.
    val order = listOf(HealthStatus.ALERTA, HealthStatus.ATENCAO, HealthStatus.OK, HealthStatus.APRENDENDO)
    val items = ui.health.sortedBy { order.indexOf(it.status) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Saúde do carro", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        val alerts = items.count { it.status == HealthStatus.ALERTA }
        val warns = items.count { it.status == HealthStatus.ATENCAO }
        Text(
            when {
                alerts > 0 -> "$alerts alerta(s) e $warns ponto(s) de atenção"
                warns > 0 -> "$warns ponto(s) de atenção"
                else -> "Nenhum alerta"
            },
            fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
            color = if (alerts > 0) Bad else if (warns > 0) Warn else OkGreen,
        )
        Text(
            "Baseado em ${ui.tripsRecorded} viagem(ns) gravada(s). Indicadores que costumam mudar antes de uma falha; " +
                "não substituem o diagnóstico de um mecânico.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
        )
        if (ui.simulated) {
            Text("Dados simulados: as viagens só são gravadas com o adaptador conectado.", color = Warn, fontSize = 15.sp)
        }
        val ctx = LocalContext.current
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button({ tips = vm.preventiveTips() }, Modifier.height(60.dp)) { Text("Gerar dicas de manutenção", fontSize = 18.sp) }
            OutlinedButton({
                val version = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (_: Exception) { null }
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Relatório do ${ui.vehicle?.name ?: "carro"}")
                    .putExtra(Intent.EXTRA_TEXT, vm.mechanicReport(version ?: ""))
                ctx.startActivity(Intent.createChooser(send, "Enviar relatório para o mecânico"))
            }, Modifier.height(60.dp)) { Text("Relatório para o mecânico", fontSize = 18.sp) }
            if (tips != null) OutlinedButton({ tips = null }, Modifier.height(60.dp)) { Text("Fechar dicas", fontSize = 18.sp) }
        }
        tips?.let { list ->
            Text("Dicas para o ${ui.vehicle?.fullName ?: "carro"}, com base em ${ui.tripsRecorded} viagem(ns) e nos dados atuais. " +
                "Confirme intervalos e peças no manual.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            list.forEach { TipCard(it) }
        }
        val perRow = if (compact) 1 else 2
        items.chunked(perRow).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { HealthCard(it, Modifier.weight(1f)) }
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun TipCard(tip: Tip) {
    val (label, color) = when (tip.level) {
        TipLevel.ALTA -> "PRIORIDADE ALTA" to Bad
        TipLevel.MEDIA -> "ATENÇÃO" to Warn
        TipLevel.BAIXA -> "DICA" to Color(0xFF94A3B8)
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = color, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Text(tip.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(tip.text, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HealthCard(item: HealthItem, modifier: Modifier = Modifier) {
    val color = statusColor(item.status)
    Card(modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(statusLabel(item.status), color = color, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Text(item.value, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = if (item.status == HealthStatus.OK) Color.Unspecified else color)
            if (item.series.count { it != null } >= 2) {
                TrendChart(item.series, item.lines, color, Modifier.fillMaxWidth().height(80.dp), marker = item.refuelIndex)
                Text("Últimas ${item.series.size} viagens · ${item.unit}" + if (item.refuelIndex != null) " · ⛽ linha = abastecimento" else "",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // Comparativo antes x depois do último abastecimento.
                if (item.refuelIndex != null && (item.beforeRefuel != null || item.afterRefuel != null)) {
                    fun fmt(v: Double?) = v?.let { (if (Math.abs(it) >= 100) it.f(0) else it.f(1)) + if (item.unit.isNotBlank() && item.unit != "códigos") " ${item.unit}" else "" } ?: "—"
                    val after = if (item.tripsAfterRefuel < 3) " (${item.tripsAfterRefuel} viagem(ns): pouco ainda)" else " (${item.tripsAfterRefuel} viagens)"
                    Text("Antes do abastecimento: ${fmt(item.beforeRefuel)} · Depois: ${fmt(item.afterRefuel)}$after",
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(item.advice, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Um ponto por viagem; linhas tracejadas = limites de atenção (amarelo) e alerta (vermelho). */
@Composable
private fun TrendChart(values: List<Double?>, lines: List<RefLine>, color: Color, modifier: Modifier = Modifier, marker: Int? = null) {
    Canvas(modifier) {
        val all = values.filterNotNull() + lines.map { it.value }
        var lo = all.minOrNull() ?: return@Canvas
        var hi = all.maxOrNull() ?: return@Canvas
        val pad = ((hi - lo) * 0.1).coerceAtLeast(0.5)
        lo -= pad; hi += pad
        fun y(v: Double) = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
        val step = if (values.size > 1) size.width / (values.size - 1) else 0f
        val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
        lines.forEach { l ->
            drawLine(if (l.alert) Bad else Warn, Offset(0f, y(l.value)), Offset(size.width, y(l.value)), 2f, pathEffect = dash)
        }
        // Abastecimento: linha vertical entre a última viagem de antes e a primeira de depois.
        marker?.let { m ->
            val x = step * (m - 0.5f)
            drawLine(Color(0xFFCBD5E1), Offset(x, 0f), Offset(x, size.height), 3f,
                pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
        }
        val path = Path()
        var open = false
        values.forEachIndexed { i, v ->
            if (v == null) { open = false; return@forEachIndexed }
            val p = Offset(step * i, y(v))
            if (open) path.lineTo(p.x, p.y) else path.moveTo(p.x, p.y)
            open = true
            drawCircle(color, 4f, p)
        }
        drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
}

@Composable
private fun ManutencaoScreen(ui: UiState, vm: MonitorEngine) {
    var confirm by remember { mutableStateOf(false) }
    var itemToConfirm by remember { mutableStateOf<MaintRow?>(null) }
    var itemToInform by remember { mutableStateOf<MaintRow?>(null) }
    var informOil by remember { mutableStateOf(false) }
    var odoDialog by remember { mutableStateOf(false) }
    val oil = ui.oil
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Manutenção", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("HODÔMETRO DO CARRO", fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                    if (ui.carKm != null) {
                        Text("${String.format(BR, "%,d", Math.round(ui.carKm))} km", fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    } else {
                        Text("Não informado", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Warn)
                        Text("Informe o km do painel uma vez: os prazos passam a usar o hodômetro real.", fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.End) {
                    OutlinedButton({ odoDialog = true }, enabled = !ui.moving, modifier = Modifier.height(56.dp)) {
                        Text(if (ui.carKm == null) "Informar km" else "Corrigir km", fontSize = 16.sp)
                    }
                    // Sem digitar: foto do painel, o app lê o km.
                    OdometerPhotoButton(ui, vm)
                }
            }
        }
        if (oil != null) {
            val color = when (oil.state) { MaintState.OK -> OkGreen; MaintState.SOON -> Warn; MaintState.DUE -> Bad }
            Metric("Troca de óleo", Math.round(oil.kmLeft).toString(), "km restantes", big = true, color = color)
            LinearProgressIndicator(progress = { (oil.kmLeft / ui.oilIntervalKm).toFloat().coerceIn(0f, 1f) }, color = color, modifier = Modifier.fillMaxWidth().height(14.dp))
            Text("Por data: ${oil.daysLeft} dias restantes · intervalo ${ui.oilIntervalKm} km ou 12 meses (confirme no manual).")
            if (!ui.oilConfigured) Text("Informe quando foi a última troca: toque em \"Registrei a troca\" se foi hoje.", color = Warn)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { confirm = true }, enabled = !ui.moving, modifier = Modifier.height(60.dp)) { Text("Troquei hoje", fontSize = 18.sp) }
            OutlinedButton(onClick = { informOil = true }, enabled = !ui.moving, modifier = Modifier.height(60.dp)) { Text("Informar troca anterior", fontSize = 18.sp) }
        }
        Text("O app não lê o nível de óleo pelo OBD2; o controle é por km rodados desde a última troca e por data.", color = MaterialTheme.colorScheme.onSurfaceVariant)

        Text("Outros itens", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Intervalos comuns para o ${ui.vehicle?.fullName ?: "carro"}: confirme no manual e no plano de revisões da ${ui.vehicle?.brand ?: "marca"}.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        ui.maint.forEach { row -> MaintCard(row, ui.moving, onDone = { itemToConfirm = row }, onInform = { itemToInform = row }) }
        if (ui.moving) Text("Pare o carro para registrar.", color = Warn)
    }
    if (odoDialog) NumberDialog(
        title = "Hodômetro do carro",
        label = "Km que aparece no painel",
        initial = ui.carKm?.let { Math.round(it).toString() } ?: "",
        onDismiss = { odoDialog = false },
    ) { vm.setCarOdometer(it); odoDialog = false }
    itemToInform?.let { row ->
        PastServiceDialog(row.item.name, ui.carKm, onDismiss = { itemToInform = null }) { km, day ->
            vm.registerMaintAt(row.item.id, km, day); itemToInform = null
        }
    }
    if (informOil) PastServiceDialog("Troca de óleo", ui.carKm, onDismiss = { informOil = false }) { km, day ->
        vm.registerOilAt(km, day); informOil = false
    }
    itemToConfirm?.let { row ->
        AlertDialog(
            onDismissRequest = { itemToConfirm = null },
            title = { Text(row.item.name) },
            text = { Text("Registrar que foi feito hoje, com a quilometragem atual do app. O prazo volta a contar a partir de agora.") },
            confirmButton = { TextButton(onClick = { vm.registerMaintDone(row.item.id); itemToConfirm = null }) { Text("Confirmar") } },
            dismissButton = { TextButton(onClick = { itemToConfirm = null }) { Text("Cancelar") } },
        )
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Registrar troca de óleo") },
        text = { Text("O contador reinicia na quilometragem de hoje e o prazo volta a contar.") },
        confirmButton = { TextButton(onClick = { vm.registerOilChange(); confirm = false }) { Text("Confirmar") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancelar") } },
    )
}

/** Pede um número (sem vírgula de milhar). Só abre parado (regra: sem digitação andando). */
@Composable
private fun NumberDialog(title: String, label: String, initial: String, onDismiss: () -> Unit, onSave: (Double) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    val v = text.replace(".", "").replace(" ", "").toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        },
        confirmButton = { TextButton(onClick = { onSave(v!!) }, enabled = v != null && v >= 0) { Text("Salvar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** Troca feita antes (oficina, antes de instalar o app): data e, se o hodômetro foi informado, km. */
@Composable
private fun PastServiceDialog(name: String, carKm: Double?, onDismiss: () -> Unit, onSave: (Double?, Long) -> Unit) {
    val today = LocalDate.now()
    var date by remember { mutableStateOf("%02d/%02d/%d".format(today.dayOfMonth, today.monthValue, today.year)) }
    var km by remember { mutableStateOf(carKm?.let { Math.round(it).toString() } ?: "") }
    val day = try {
        val (d, m, y) = date.trim().split('/').map { it.toInt() }
        LocalDate.of(y, m, d).takeIf { !it.isAfter(today) }?.toEpochDay()
    } catch (e: Exception) {
        null
    }
    val kmValue = km.replace(".", "").replace(" ", "").toDoubleOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(date, { date = it }, label = { Text("Data (dd/mm/aaaa)") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (carKm != null) {
                    OutlinedTextField(km, { km = it }, label = { Text("Km do painel na troca") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                } else {
                    Text("Informe o hodômetro do carro (no topo da tela) para registrar também o km da troca.", fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(if (carKm != null) kmValue else null, day!!) },
                enabled = day != null && (carKm == null || (kmValue != null && kmValue <= carKm))) { Text("Salvar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun MaintCard(row: MaintRow, moving: Boolean, onDone: () -> Unit, onInform: () -> Unit) {
    val st = row.status
    val color = when (st?.state) { MaintState.OK -> OkGreen; MaintState.SOON -> Warn; MaintState.DUE -> Bad; null -> Color(0xFF94A3B8) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.item.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                val interval = listOfNotNull(
                    row.item.intervalKm?.let { "${String.format(BR, "%,d", it)} km" },
                    row.item.intervalMonths?.let { "$it meses" },
                ).joinToString(" ou ")
                val left = if (st == null) {
                    "Informe a última troca (\"Fiz hoje\" ou \"Informar\") · a cada $interval"
                } else {
                    listOfNotNull(
                        st.kmLeft?.let { if (it <= 0) "vencido por km" else "${String.format(BR, "%,d", Math.round(it))} km" },
                        st.daysLeft?.let { if (it <= 0) "vencido por data" else "$it dias" },
                    ).joinToString(" · ") + " · a cada $interval"
                }
                Text(left, color = color, fontSize = 15.sp)
                Text(row.item.why, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onDone, enabled = !moving, modifier = Modifier.height(56.dp)) { Text("Fiz hoje", fontSize = 16.sp) }
                OutlinedButton(onClick = onInform, enabled = !moving, modifier = Modifier.height(56.dp)) { Text("Informar", fontSize = 16.sp) }
            }
        }
    }
}

@Composable
private fun DtcRow(code: String, color: Color) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(12.dp)) {
            Text(code, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color)
            Text(DtcInfo.describe(code), fontSize = 16.sp)
        }
    }
}

@Composable
private fun DiagnosticoScreen(ui: UiState, vm: MonitorEngine) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Diagnóstico", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        val context = LocalContext.current
        val version = remember {
            try { context.packageManager.getPackageInfo(context.packageName, 0).versionName } catch (_: Exception) { null }
        }
        Text("Versão do app: ${version ?: "?"}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
        val c = ui.conn
        val color = when (c.state) { ConnState.CONNECTED -> OkGreen; ConnState.ERROR -> Bad; else -> Warn }
        Text("Conexão: ${c.message.ifBlank { "aguardando" }}${if (c.protocol.isNotBlank()) " · protocolo ${c.protocol}" else ""}", color = color, fontSize = 18.sp)
        if (c.vin != null) Text("Chassi (VIN): ${c.vin}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
        else if (c.state == ConnState.CONNECTED) Text("Chassi (VIN): o carro não informou", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
        c.adapter?.let { Text("Adaptador conectado: $it", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp) }
        if (!br.com.monitor2008.data.Features.mediaControl) {
            Text("Painel do multimídia: ${br.com.monitor2008.data.PainelLink.diag}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            br.com.monitor2008.data.PainelLink.syncPainel.takeIf { it.isNotBlank() }?.let {
                Text("Dados com o multimídia: $it", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            }
        }
        Text("Carro: ${ui.vehicle?.fullName ?: "?"}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
        if (ui.vehicleNotice.isNotBlank()) Text(ui.vehicleNotice, color = Warn, fontSize = 15.sp)
        OutlinedButton(onClick = vm::start, modifier = Modifier.height(60.dp)) { Text("Reconectar", fontSize = 18.sp) }
        // Tensão da bateria por situação: mostra quando o alternador deixa de carregar (ex.: descida sem acelerar).
        Text("Tensão da bateria por situação", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        if (ui.batteryStats.isEmpty()) {
            Text("Sem leituras ainda. Rode um pouco com o motor ligado e o app conectado.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
        } else {
            ui.batteryStats.forEach { st ->
                val ruim = st.avgV < 13.0
                Text("${st.label}: média ${"%.2f".format(java.util.Locale.US, st.avgV)} V (${"%.2f".format(java.util.Locale.US, st.minV)} a ${"%.2f".format(java.util.Locale.US, st.maxV)}) · ${st.count} leituras",
                    color = if (ruim) Warn else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            }
            Text("Com o motor ligado e o alternador carregando, o normal fica perto de 13,5 a 14,7 V. Perto de 12,5 V é a bateria sozinha.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
        }
        var confirmarLimparBateria by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Tensão da bateria")
                    .putExtra(Intent.EXTRA_TEXT, vm.batteryReport())
                context.startActivity(Intent.createChooser(send, "Enviar o registro da bateria"))
            }, modifier = Modifier.height(56.dp)) { Text("Compartilhar registro", fontSize = 16.sp) }
            OutlinedButton(onClick = { confirmarLimparBateria = true }, modifier = Modifier.height(56.dp)) { Text("Apagar registro", fontSize = 16.sp) }
        }
        if (confirmarLimparBateria) {
            AlertDialog(
                onDismissRequest = { confirmarLimparBateria = false },
                title = { Text("Apagar registro da bateria?") },
                text = { Text("Remove todas as medições acumuladas por situação do carro. Não dá para desfazer.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirmarLimparBateria = false
                        vm.clearBatteryLog()
                    }) { Text("Apagar", color = Bad) }
                },
                dismissButton = {
                    TextButton(onClick = { confirmarLimparBateria = false }) { Text("Cancelar") }
                },
            )
        }
        Text("Falhas armazenadas", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        when (val d = ui.dtcs) {
            null -> Text("Ainda não lidas: o app lê sozinho ao conectar, ou toque em \"Ler falhas\".")
            else -> if (d.isEmpty()) Text("Nenhuma falha armazenada.", color = OkGreen) else d.forEach { DtcRow(it, Bad) }
        }
        ui.pendingDtcs?.let { p ->
            if (p.isEmpty()) Text("Nenhuma falha pendente.") else {
                Text("Pendentes (a central viu, mas ainda não acendeu a luz):", color = Warn)
                p.forEach { DtcRow(it, Warn) }
            }
        }
        Button(onClick = vm::readDtcs, modifier = Modifier.height(60.dp)) { Text("Ler falhas", fontSize = 18.sp) }
        Text("Somente leitura. O app não apaga falhas.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Dados que o carro declarou suportar", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        if (c.supportedPids.isEmpty()) Text("Ainda sem informação (conecte o adaptador).")
        Pid.values().forEach { pid ->
            val ok = pid.code in c.supportedPids
            Text("${if (ok) "✔" else "—"}  ${pid.label}", color = if (ok) OkGreen else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (c.supportedPids.isNotEmpty()) {
            Text("Códigos declarados pelo carro (hex): " + c.supportedPids.sorted().joinToString(" ") { Pid.hex2(it) },
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Text("Registro do adaptador", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        val clipboard = LocalClipboardManager.current
        var logLines by remember { mutableStateOf(emptyList<String>()) }
        LaunchedEffect(Unit) {
            while (true) {
                logLines = vm.diagnosticLog()
                delay(1000)
            }
        }
        OutlinedButton(
            onClick = { clipboard.setText(AnnotatedString(logLines.joinToString("\n"))) },
            modifier = Modifier.height(60.dp),
        ) { Text("Copiar registro", fontSize = 18.sp) }
        Text(
            if (logLines.isEmpty()) "Sem registro ainda." else logLines.joinToString("\n"),
            fontSize = 13.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun AjustesScreen(ui: UiState, vm: MonitorEngine) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Ajustes", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Carro", fontSize = 18.sp)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = ui.autoDetect, onClick = { vm.setAutoDetect(!ui.autoDetect) }, enabled = !ui.moving,
                label = { Text("Automático (pelo chassi)", fontSize = 18.sp) }, modifier = Modifier.height(56.dp))
            Vehicles.all.forEach { v ->
                FilterChip(selected = ui.vehicle?.id == v.id, onClick = { vm.setVehicle(v.id) }, enabled = !ui.moving,
                    label = { Text("${v.name} ${v.engine.substringBefore(" (")}", fontSize = 18.sp) }, modifier = Modifier.height(56.dp))
            }
        }
        Text("Carro atual: ${ui.vehicle?.fullName ?: "não identificado"}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text("Com o automático ligado, ao conectar o app lê o chassi (VIN) do carro e usa os dados dele; carros diferentes nunca se misturam. " +
            "Se o carro não informar o chassi, vale o adaptador. Escolher o modelo aqui corrige o palpite para o chassi conectado.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
        if (ui.vehicleNotice.isNotBlank()) Text(ui.vehicleNotice, color = Warn, fontSize = 15.sp)
        UpdateSection(ui.moving)
        Text("Combustível no tanque", fontSize = 18.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Gasolina E30" to 0.30, "Gasolina E32" to 0.32, "Etanol" to 0.95).forEach { (name, f) ->
                FilterChip(selected = Math.abs(ui.ethanolFraction - f) < 0.001, onClick = { vm.setEthanolFraction(f) },
                    label = { Text(name, fontSize = 18.sp) }, modifier = Modifier.height(56.dp))
            }
        }
        Text("Fator de calibração (ajustado pelos abastecimentos)", fontSize = 18.sp)
        Stepper(ui.calibration.f(2), { vm.setCalibration(ui.calibration - 0.01) }, { vm.setCalibration(ui.calibration + 0.01) })
        Text("Preço do combustível (R$/litro)", fontSize = 18.sp)
        Stepper(ui.fuelPrice.f(2), { vm.setFuelPrice(ui.fuelPrice - 0.05) }, { vm.setFuelPrice(ui.fuelPrice + 0.05) })
        Text("Eficiência volumétrica (usada só no método MAP)", fontSize = 18.sp)
        Stepper(ui.volumetricEfficiency.f(2), { vm.setVolumetricEfficiency(ui.volumetricEfficiency - 0.01) }, { vm.setVolumetricEfficiency(ui.volumetricEfficiency + 0.01) })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(!ui.simulated, { vm.setSimulated(!it) }, enabled = !ui.moving)
            Spacer(Modifier.width(12.dp))
            Text(if (ui.simulated) "Dados simulados (ligue para usar o adaptador)" else "Usando o adaptador Bluetooth", fontSize = 18.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(ui.pipOnLeave, { vm.setPipOnLeave(it) })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Janela flutuante ao sair do app", fontSize = 18.sp)
                Text("Ao tocar em Início, o Monitor fica numa janelinha sobre o mapa.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            }
        }
        DriveSection(ui, vm)
        if (Features.ownFloatingWindow) FloatingSection()
        if (!ui.simulated && ui.conn.message.isNotBlank()) {
            Text(ui.conn.message, color = if (ui.conn.state == ConnState.ERROR) Warn else MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
        }
        AdapterPicker(ui, vm)
        AutoConnectSection(ui.moving)
        StartupSection()
        VoiceSection(ui.moving)
        VoiceChoiceSection()
        PainelSection()
        ContaSection()
        // Palavra "Monitor" pausada (Features.wakeWord): o som do carro acionava. Só o botão 🎤 Voz.
        if (Features.wakeWord) WakeWordSection()
        PlacesSection(ui.moving)
        MapMusicSettings()
    }
}

/** Ao ligar o carro: abrir o app sozinho (multimídia) e continuar a rádio ou a música. */
@Composable
private fun StartupSection() {
    val ctx = LocalContext.current
    val store = remember { Store(ctx.applicationContext) }
    var resume by remember { mutableStateOf(store.resumeMedia) }
    var autoOpen by remember { mutableStateOf(store.autoOpen) }
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    LifecycleResumeEffect(Unit) {
        canOverlay = Settings.canDrawOverlays(ctx)
        onPauseOrDispose { }
    }
    Text("Ao ligar o carro", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    if (Features.mediaControl) {
        var background by remember { mutableStateOf(store.backgroundReading) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(background, {
                background = it; store.backgroundReading = it
                MonitorEngine.get(ctx.applicationContext as android.app.Application).start()
            })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Este multimídia lê o adaptador do carro", fontSize = 18.sp)
                Text("Deixe DESLIGADO quando o celular lê o carro e manda os números para o painel: o adaptador aceita uma " +
                    "conexão por vez, e com os dois tentando o celular não conecta. Ligado, o multimídia lê sozinho, em segundo plano.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            }
        }
    }
    if (Features.mediaControl) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(autoOpen, { autoOpen = it; store.autoOpen = it })
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Abrir o Monitor sozinho", fontSize = 18.sp)
                Text("Quando o multimídia liga, o app abre na aba em que estava.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
            }
        }
        if (autoOpen && !canOverlay) {
            Text("Falta uma permissão: o Android só deixa o app abrir sozinho com \"sobrepor a outros apps\" ligado.",
                color = Warn, fontSize = 15.sp)
            Button({
                try {
                    SystemSettings.overlay(ctx)
                } catch (e: Exception) { }
            }, Modifier.height(56.dp)) { Text("Permitir abrir sozinho", fontSize = 18.sp) }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(resume, { resume = it; store.resumeMedia = it })
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Continuar a rádio ou a música", fontSize = 18.sp)
            Text("Se estava tocando quando o carro desligou, volta a tocar a mesma rádio ou o mesmo app de música.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
        }
    }
}

/**
 * Conexão automática (celular): o adaptador vira dispositivo companheiro e o Android liga a leitura
 * quando ele aparece, com o app fechado. Só aparece onde o Android oferece o recurso (12 ou mais novo).
 */
@Composable
private fun AutoConnectSection(moving: Boolean) {
    val ctx = LocalContext.current
    if (!AutoConnect.supported(ctx)) return
    var address by remember { mutableStateOf(AutoConnect.activeAddress(ctx)) }
    var message by remember { mutableStateOf<String?>(null) }
    val chooser = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            address = AutoConnect.onChosen(ctx, r.data)
            message = if (address == null) "Não foi possível ativar. Tente de novo." else null
        }
    }
    Text("Conectar sozinho ao ligar o carro", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Text("Para o celular: o Android avisa o app quando o adaptador fica ao alcance, mesmo com o app fechado, e a viagem " +
        "é gravada sem abrir nada. Precisa do Bluetooth do celular ligado. No multimídia não é necessário.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
    if (address != null) {
        Text("Ativa para o adaptador $address.", color = OkGreen, fontSize = 16.sp)
        OutlinedButton({ AutoConnect.disable(ctx); address = null }, Modifier.height(56.dp), enabled = !moving) {
            Text("Desativar", fontSize = 18.sp)
        }
    } else {
        Button({
            message = "Procurando o adaptador (ignição ligada)..."
            AutoConnect.associate(ctx,
                onChooser = { chooser.launch(IntentSenderRequest.Builder(it).build()); message = null },
                onError = { message = it })
        }, Modifier.height(56.dp), enabled = !moving) { Text("Ativar conexão automática", fontSize = 18.sp) }
    }
    message?.let { Text(it, color = Warn, fontSize = 15.sp) }
}

/** Tela ao dirigir (modo direção) e tema "sol forte". */
@Composable
private fun DriveSection(ui: UiState, vm: MonitorEngine) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx.applicationContext) }
    Text("Tela ao dirigir", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DriveModeSetting.values().forEach { m ->
            FilterChip(selected = ui.driveMode == m, onClick = { vm.setDriveMode(m) },
                label = { Text(m.label, fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
        }
    }
    Text(
        when (ui.driveMode) {
            DriveModeSetting.AUTO -> "Andando (mais de 10 s acima de 20 km/h), o Painel mostra 4 números grandes e a Saúde só o que está " +
                "fora do normal. O menu continua com todas as abas. Volta ao completo depois de 1 minuto parado (no semáforo continua simples)."
            DriveModeSetting.ALWAYS_FULL -> "A tela fica sempre completa, como antes."
            DriveModeSetting.ALWAYS_SIMPLE -> "O Painel e a Saúde ficam sempre simples. O menu continua com todas as abas."
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(UiPrefs.highContrast, { UiPrefs.highContrast = it; store.highContrast = it })
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Tema sol forte", fontSize = 18.sp)
            Text("Fundo preto e textos brancos, para ler com o sol batendo na tela.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
        }
    }
}

/**
 * Janela flutuante (multimídia): a própria do Monitor, com tamanho e números escolhidos, ou a do
 * Android. A própria precisa de "sobrepor a outros apps".
 */
@Composable
private fun FloatingSection() {
    val ctx = LocalContext.current
    val store = remember { Store(ctx.applicationContext) }
    var mode by remember { mutableStateOf(store.floatMode) }
    var size by remember { mutableStateOf(store.floatSize) }
    var items by remember { mutableStateOf(FloatRules.parse(store.floatItems)) }
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    LifecycleResumeEffect(Unit) {
        canOverlay = Settings.canDrawOverlays(ctx)
        onPauseOrDispose { }
    }
    Text("Tipo de janela flutuante", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = mode == "MONITOR", onClick = { mode = "MONITOR"; store.floatMode = "MONITOR" },
            label = { Text("Do Monitor (tamanho à escolha)", fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
        FilterChip(selected = mode == "ANDROID", onClick = { mode = "ANDROID"; store.floatMode = "ANDROID"; FloatingPanel.hide(ctx) },
            label = { Text("Do Android", fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
    }
    if (mode != "MONITOR") return
    if (!canOverlay) {
        Text("Falta liberar \"sobrepor a outros apps\" para o Monitor. Sem isso, fica a janela do Android.", color = Warn, fontSize = 15.sp)
        Button({ SystemSettings.overlay(ctx) }, Modifier.height(56.dp)) { Text("Permitir a janela do Monitor", fontSize = 17.sp) }
    }
    Text("Arraste a janela para onde quiser; um toque nela volta para o Monitor. Os botões − e + mudam o tamanho na própria janela.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
    Text("Tamanho", fontSize = 17.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FloatRules.SIZES.forEachIndexed { i, s ->
            FilterChip(selected = size == i, onClick = { size = i; store.floatSize = i; FloatingPanel.refresh(ctx) },
                label = { Text(s.label, fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
        }
    }
    Text("Números na janela", fontSize = 17.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FloatItem.values().forEach { item ->
            FilterChip(selected = item in items, onClick = {
                items = FloatRules.toggle(items, item)
                store.floatItems = FloatRules.serialize(items)
                FloatingPanel.refresh(ctx)
            }, label = { Text(item.label, fontSize = 17.sp) }, modifier = Modifier.height(56.dp))
        }
    }
    if (canOverlay) OutlinedButton({ if (FloatingPanel.showing) FloatingPanel.hide(ctx) else FloatingPanel.show(ctx) }, Modifier.height(56.dp)) {
        Text("Ver como fica / esconder", fontSize = 17.sp)
    }
}

/** Lista os aparelhos pareados para tocar no adaptador, em vez de digitar o nome. */
@Composable
private fun AdapterPicker(ui: UiState, vm: MonitorEngine) {
    val context = LocalContext.current
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        vm.refreshPaired()
        // Negada antes com "não perguntar de novo": o Android nem mostra o pedido; abre a tela do app.
        if (r.values.any { !it }) SystemSettings.app(context)
    }
    // Atualiza ao abrir a tela e ao voltar das configurações de Bluetooth.
    LifecycleResumeEffect(Unit) {
        vm.refreshPaired()
        onPauseOrDispose { }
    }

    Text("Adaptador OBD2", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Text("BLE (como o OBDBLE): deixe em Detectar sozinho, sem parear. Clássico: pareie antes no Bluetooth do aparelho.",
        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 16.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ vm.refreshPaired() }, Modifier.height(56.dp)) { Text("Atualizar lista", fontSize = 18.sp) }
        OutlinedButton({ SystemSettings.bluetooth(context) }, Modifier.height(56.dp), enabled = !ui.moving) {
            Text("Abrir Bluetooth do aparelho", fontSize = 18.sp)
        }
    }
    if (ui.paired.problem.isNotBlank()) Text(ui.paired.problem, color = Warn, fontSize = 16.sp)
    if (ui.paired.needsPermission) {
        Button({ askPermission.launch(BtPermissions.needed) }, Modifier.height(56.dp)) {
            Text("Permitir Bluetooth", fontSize = 18.sp)
        }
    }
    FilterChip(selected = ui.adapterName.isBlank(), onClick = { vm.setAdapterName("") }, enabled = !ui.moving,
        label = { Text("Detectar sozinho (nome com OBD, ELM ou V-LINK)", fontSize = 18.sp) }, modifier = Modifier.height(56.dp).fillMaxWidth())
    ui.paired.names.forEach { n ->
        FilterChip(selected = n.equals(ui.adapterName, ignoreCase = true), onClick = { vm.setAdapterName(n) }, enabled = !ui.moving,
            label = { Text(n, fontSize = 18.sp) }, modifier = Modifier.height(56.dp).fillMaxWidth())
    }
}
