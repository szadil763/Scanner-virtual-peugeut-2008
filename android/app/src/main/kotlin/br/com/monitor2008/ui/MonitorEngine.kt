package br.com.monitor2008.ui

import br.com.monitor2008.data.PainelLink

import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothManager
import br.com.monitor2008.data.BluetoothObdSource
import br.com.monitor2008.data.BtPermissions
import br.com.monitor2008.data.ConnState
import br.com.monitor2008.data.ConnectionInfo
import br.com.monitor2008.data.HealthStore
import br.com.monitor2008.data.ReadingService
import br.com.monitor2008.data.ObdSource
import br.com.monitor2008.data.Refuel
import br.com.monitor2008.data.BatteryStore
import br.com.monitor2008.data.Sample
import br.com.monitor2008.data.SimulatedSource
import br.com.monitor2008.data.Store
import br.com.monitor2008.domain.Advisor
import br.com.monitor2008.domain.AdvisorInput
import br.com.monitor2008.domain.EngineConfig
import br.com.monitor2008.domain.FlowMethod
import br.com.monitor2008.domain.FuelBlend
import br.com.monitor2008.domain.FuelCalc
import br.com.monitor2008.domain.FuelQuality
import br.com.monitor2008.domain.FuelStop
import br.com.monitor2008.domain.FuelTank
import br.com.monitor2008.domain.Station
import br.com.monitor2008.domain.StationRating
import br.com.monitor2008.domain.HealthItem
import br.com.monitor2008.domain.HealthRecorder
import br.com.monitor2008.domain.HealthRules
import br.com.monitor2008.domain.ItemStatus
import br.com.monitor2008.domain.MaintCatalog
import br.com.monitor2008.domain.MaintItem
import br.com.monitor2008.domain.Maintenance
import br.com.monitor2008.domain.OilPlan
import br.com.monitor2008.domain.OilStatus
import br.com.monitor2008.domain.RefuelState
import br.com.monitor2008.domain.Report
import br.com.monitor2008.domain.ReportInput
import br.com.monitor2008.domain.Tip
import br.com.monitor2008.domain.TripAccumulator
import br.com.monitor2008.data.SessionResume
import br.com.monitor2008.data.MicService
import br.com.monitor2008.domain.MissedDistance
import br.com.monitor2008.domain.OdometerReminder
import br.com.monitor2008.domain.RefuelCompare
import br.com.monitor2008.domain.CriticalAlert
import br.com.monitor2008.domain.BatteryLog
import br.com.monitor2008.domain.BatteryPoint
import br.com.monitor2008.domain.BatteryStat
import br.com.monitor2008.domain.CarIdentity
import br.com.monitor2008.domain.CarSource
import br.com.monitor2008.domain.CriticalAlerts
import br.com.monitor2008.domain.DriveModeSetting
import br.com.monitor2008.domain.DriveModeTracker
import br.com.monitor2008.data.VoiceAssistant
import br.com.monitor2008.domain.TripHealth
import br.com.monitor2008.domain.Vehicle
import br.com.monitor2008.domain.Vehicles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

data class UiState(
    val sample: Sample? = null,
    val kmPerL: Double? = null,
    val litersPerHour: Double? = null,
    val method: FlowMethod? = null,
    val tripAvgKmPerL: Double? = null,
    val tripAvgL100: Double? = null,
    /** Média só com o carro andando (sem o combustível gasto parado). */
    val tripAvgKmPerLMoving: Double? = null,
    /** Combustível estimado no tanque (L), a capacidade e a autonomia na média do trajeto. Só uma estimativa. */
    val tankEstimateL: Double? = null,
    val tankCapacityL: Double = 50.0,
    val rangeKm: Double? = null,
    val tripKm: Double = 0.0,
    val tripLiters: Double = 0.0,
    val tripAvgSpeed: Double = 0.0,
    val tripMinutes: Int = 0,
    /** Dia em que o trajeto foi zerado (null = nunca ou simulação). */
    val tripSinceDay: Long? = null,
    val odometerKm: Double = 0.0,
    /** Hodômetro do carro (km do app + diferença informada); null = ainda não informado. */
    val carKm: Double? = null,
    /** Lembrete mensal: conferir se o km do app bate com o do painel. */
    val odoCheckDue: Boolean = false,
    /** Modo direção: tela simples com o carro andando (domain/DriveMode). */
    val driving: Boolean = false,
    val driveMode: DriveModeSetting = DriveModeSetting.AUTO,
    /** Alertas graves (motor muito quente, bateria sem carga): faixa vermelha e aviso falado. */
    val critical: List<CriticalAlert> = emptyList(),
    val ethanolFraction: Double = 0.30,
    val calibration: Double = 1.0,
    val volumetricEfficiency: Double = 0.80,
    val fuelPrice: Double = 6.21,
    val oil: OilStatus? = null,
    val oilConfigured: Boolean = false,
    val oilIntervalKm: Int = 10_000,
    val refuels: List<Refuel> = emptyList(),
    val simulated: Boolean = true,
    val adapterName: String = "",
    val paired: PairedList = PairedList(),
    val conn: ConnectionInfo = ConnectionInfo(),
    val dtcs: List<String>? = null,
    val pendingDtcs: List<String>? = null,
    val health: List<HealthItem> = emptyList(),
    val tripsRecorded: Int = 0,
    val maint: List<MaintRow> = emptyList(),
    val pipOnLeave: Boolean = false,
    /** Aviso de km rodados sem o app conectado (até tocar em OK). */
    val missedNotice: String? = null,
    /** Perfil do carro; null = ainda não escolhido (a tela pede na primeira abertura). */
    val vehicle: Vehicle? = null,
    /** Identificar o carro sozinho pelo chassi, e o aviso de como foi identificado. */
    val autoDetect: Boolean = true,
    val vehicleNotice: String = "",
    /** Tensão da bateria por situação de rodagem (descida sem acelerar, parado, acelerando...) e total de leituras. */
    val batteryStats: List<BatteryStat> = emptyList(),
    val batteryReadings: Int = 0,
    val stations: List<Station> = emptyList(),
    /** Postos com nota de qualidade, os bons e mais perto primeiro. */
    val stationRatings: List<StationRating> = emptyList(),
    val history: List<Double> = emptyList(),
    /** Velocidade nos últimos ~2 minutos, para o gráfico do Painel. */
    val speedHistory: List<Double> = emptyList(),
) {
    /**
     * Com o carro andando, o app não aceita digitação nem registros. Só vale com o adaptador: na
     * simulação o carro de mentira "anda" e travava os Ajustes, inclusive a chave para sair dela
     * (foto do dono no C4, 0.1.33).
     */
    val moving: Boolean get() = !simulated && sample?.let {
        br.com.monitor2008.domain.MovingRules.isMoving(it.speedKmh, System.currentTimeMillis() - it.timeMs)
    } == true
}

/** Posto informado no abastecimento: local do GPS, nome (editável) e endereço. */
data class StationDraft(val lat: Double, val lon: Double, val name: String, val address: String)

/** Item de manutenção por km/data e sua situação. [status] null = ainda não informado. */
data class MaintRow(val item: MaintItem, val status: ItemStatus?)

/** Aparelhos pareados no Bluetooth, para escolher o adaptador em Ajustes. */
data class PairedList(
    val names: List<String> = emptyList(),
    /** Motivo de a lista estar vazia (Bluetooth desligado, sem permissão...), ou vazio. */
    val problem: String = "",
    val needsPermission: Boolean = false,
)

/**
 * O "motor" do app: conexão com o adaptador, cálculos, viagens e estado das telas. É um só por
 * processo ([get]), compartilhado entre a tela do app e o Android Auto: o adaptador aceita uma
 * conexão por vez, então as duas telas precisam usar a mesma.
 */
class MonitorEngine private constructor(private val app: Application) {

    // Rede de segurança: erro de Bluetooth ou rede numa tarefa do motor não fecha mais o app (0.1.175 fechava
    // com "Broken pipe" ao ler as falhas quando a conexão caiu). O erro fica no log; a tarefa simplesmente para.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("MonitorEngine", "tarefa falhou", e) }
    )

    private val store = Store(app)
    // Trajeto real: soma todas as viagens e fica gravado até "Zerar trajeto". A simulação usa outro,
    // que zera a cada início, para não misturar dados de teste com os do carro.
    private val realTrip = TripAccumulator().also { t ->
        store.loadTrip()?.let { a -> t.restore(a[0], a[1], a[2], a[3], a.getOrElse(4) { a[1] }) }
    }
    private val simTrip = TripAccumulator()
    private val trip: TripAccumulator get() = if (store.useSimulated) simTrip else realTrip
    private var source: ObdSource? = null
    private var sourceJob: Job? = null
    private var infoJob: Job? = null

    private var odometerKm = store.odometerKm
    private var uncalLiters = store.uncalLiters
    private var kmSinceFull = store.kmSinceFull
    private var tankEstimateL: Double? = store.tankEstimateL
    private fun tankCapacityL(): Double = store.tankCapacityL.takeIf { it > 0 } ?: vehicle.tankL
    private var lastTimeMs = 0L
    private var lastSaveMs = 0L

    private var lastSample: Sample? = null
    private var lastKmPerL: Double? = null
    private var lastLph: Double? = null
    private var lastMethod: FlowMethod? = null
    private var conn = ConnectionInfo()
    private var dtcs: List<String>? = null
    private val history = ArrayDeque<Double>()
    private val speedHistory = ArrayDeque<Double>()
    private var paired = PairedList()
    private var pendingDtcs: List<String>? = null

    // Saúde: viagens gravadas (só com o adaptador real) e a viagem em andamento.
    private var healthStore = HealthStore(app, store.carKey)
    private var trips: List<TripHealth> = healthStore.load().let { saved ->
        // Viagem que ficou pela metade porque o multimídia desligou: entra no histórico agora.
        healthStore.takePending()?.let { (saved + it).takeLast(400).also(healthStore::save) } ?: saved
    }
    private var lastHealthMs = 0L
    private var lastDistCounter: Double? = null
    private var lastPendingMs = 0L
    private var recorder = HealthRecorder()
    private var tripDtcsRead = false
    private var engineOffSince = 0L
    private var refuelList: List<Refuel> = store.refuels().asReversed() // mais recente primeiro
    private var stationList: List<Station> = store.stations()
    /** Onde o carro está (para a distância dos postos); atualizado pela aba Postos. */
    private var here: Pair<Double, Double>? = null

    // Registro da tensão da bateria. Tem de vir ANTES de _ui: o snapshot() que monta _ui já lê estes campos (declarados depois,
    // ainda eram nulos e o app fechava ao abrir, como na 0.1.64).
    private val batteryPoints = ArrayList<BatteryPoint>().also { it.addAll(BatteryStore(app, store.carKey).load()) }
    private val batteryPending = ArrayList<BatteryPoint>()
    private var lastBatteryPoint: BatteryPoint? = null
    /** Bateria baixa por tempo suficiente para virar alarme (lido no snapshot: tem de vir antes de _ui). */
    private val lowBattery = br.com.monitor2008.domain.LowBatteryWatch()
    @Volatile private var batteryStatsCache: List<BatteryStat> = BatteryLog.allStats(batteryPoints)
    private var batteryStatsAtMs = 0L


    // Antes de _ui e do init: os dois montam a tela (snapshot), que usa o modo direção. Declarados
    // depois, ainda eram nulos e o app fechava ao abrir (0.1.64).
    private val driveTracker = DriveModeTracker()
    private val alertSpoken = mutableMapOf<String, Long>()
    /** Última vez que o painel do multimídia disse "eu leio o adaptador" (só no celular). */
    @Volatile private var painelReaderAtMs = 0L
    /** Celular: desde quando espera o painel dizer quem lê (o multimídia já disse antes que é ele). 0 = não espera. */
    @Volatile private var esperaPainelDesdeMs = 0L

    private val _ui = MutableStateFlow(snapshot())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    init {
        // Quem já tinha informado o km antes do lembrete: conta a partir de hoje (sem lembrar logo de cara).
        if (store.odoOffset != null && store.odoCheckedMs == 0L) store.odoCheckedMs = System.currentTimeMillis()
        // Traz da nuvem o trajeto e o tanque que o outro celular deixou, antes de começar a somar.
        try { br.com.monitor2008.data.Nuvem.iniciarVivo(app, store) { reloadLive() } } catch (_: Exception) { }
        start()
        SessionResume.startHeartbeat(app, scope)
        // Relógio da sincronização: também no celular que não está lendo o carro (ele só busca o estado do outro).
        // Celular com o multimídia lendo: sem leituras, nada chama publish(); continua avisando o painel e, se ele
        // deixar de ler (outro carro, painel fechado), volta a ler o adaptador.
        scope.launch {
            while (isActive) {
                delay(10_000L)
                if (br.com.monitor2008.data.Features.mediaControl || store.useSimulated) continue
                if (painelReaderAtMs == 0L && esperaPainelDesdeMs == 0L) continue
                if (multimidiaLendo()) {
                    PainelLink.maybeSend(app, store.painelAddress, _ui.value)
                } else {
                    // O painel não respondeu (multimídia desligado, fora da rede) ou parou de dizer que lê: o celular lê.
                    painelReaderAtMs = 0L
                    if (conn.message == MULTIMIDIA_LE || conn.message == ESPERANDO_PAINEL) start()
                }
            }
        }
        scope.launch {
            while (isActive) {
                delay(30_000L)
                if (!store.useSimulated) try { br.com.monitor2008.data.Nuvem.auto(app, store) } catch (_: Exception) { }
            }
        }
    }

    private fun touchVivo() { store.vivoMs = System.currentTimeMillis() }

    /** Recarrega o trajeto, o tanque e o hodômetro do armazenamento (depois de adotar o estado vindo da nuvem). Não reconecta. */
    fun reloadLive() {
        odometerKm = store.odometerKm
        uncalLiters = store.uncalLiters
        kmSinceFull = store.kmSinceFull
        tankEstimateL = store.tankEstimateL
        realTrip.reset()
        store.loadTrip()?.let { a -> realTrip.restore(a[0], a[1], a[2], a[3], a.getOrElse(4) { a[1] }) }
        refuelList = store.refuels().asReversed()
        stationList = store.stations()
        trips = healthStore.load()
        lastTankPoint = store.tankHistory().lastOrNull()
        publish()
    }

    /**
     * O multimídia acordou (tela ligou): se a leitura estava pausada esperando o carro, tenta já, sem
     * esperar o minuto da pausa. Com o motor girando, a viagem começa a ser gravada na hora.
     */
    fun wakeUp() {
        if (store.useSimulated) return
        if (conn.state == ConnState.CONNECTED || conn.state == ConnState.CONNECTING) return
        // A leitura ainda está rodando (esperando a próxima tentativa, ou em erro "tentando de novo"): só corta a
        // espera. Reiniciar aqui criava uma segunda conexão disputando o adaptador com a primeira (conexão oscilando).
        val src = source
        if (src != null && sourceJob?.isActive == true) { src.wake(); return }
        start()
    }

    private fun multimidiaLendo(): Boolean {
        val agora = System.currentTimeMillis()
        if (painelReaderAtMs > 0 && agora - painelReaderAtMs < PAINEL_READER_MS) return true
        return store.multimidiaLe && esperaPainelDesdeMs > 0 && agora - esperaPainelDesdeMs < ESPERA_PAINEL_MS
    }

    /** Celular: o painel respondeu que quem lê é o celular (ou é um painel antigo). Volta a ler na hora. */
    fun painelSaysPhone() {
        if (br.com.monitor2008.data.Features.mediaControl) return
        val estavaEsperando = store.multimidiaLe || painelReaderAtMs > 0
        store.multimidiaLe = false
        painelReaderAtMs = 0L
        esperaPainelDesdeMs = 0L
        if (estavaEsperando && source == null && (conn.message == MULTIMIDIA_LE || conn.message == ESPERANDO_PAINEL)) start()
    }

    /**
     * Celular: o painel respondeu que o multimídia lê o adaptador. Solta o adaptador (ele aceita uma conexão por vez)
     * e fica só mandando o pedido ao painel; se o painel parar de dizer isso por 2 min, volta a ler.
     */
    fun painelReads() {
        if (br.com.monitor2008.data.Features.mediaControl) return
        painelReaderAtMs = System.currentTimeMillis()
        store.multimidiaLe = true
        if (source != null) start()
        else if (conn.message == ESPERANDO_PAINEL) { conn = ConnectionInfo(ConnState.IDLE, MULTIMIDIA_LE); publish() }
    }

    /** (Re)inicia a leitura com a fonte escolhida nos Ajustes. */
    fun start() {
        closeTrip()
        sourceJob?.cancel(); infoJob?.cancel()
        source?.shutdown() // solta o adaptador já: a fonte nova não pode disputar com a velha
        simTrip.reset(); history.clear(); speedHistory.clear(); lastTimeMs = 0L; lastDistCounter = null
        lastSample = null; lastKmPerL = null; lastLph = null; lastMethod = null; dtcs = null; pendingDtcs = null

        // Celular: o multimídia do carro está lendo o adaptador (escolha no painel). Não disputa a conexão com ele.
        // Na abertura, se o multimídia já disse antes que é ele quem lê, espera o painel até 90 s antes de pegar o adaptador.
        if (!br.com.monitor2008.data.Features.mediaControl && store.multimidiaLe && painelReaderAtMs == 0L && esperaPainelDesdeMs == 0L) {
            esperaPainelDesdeMs = System.currentTimeMillis()
        }
        if (!br.com.monitor2008.data.Features.mediaControl && !store.useSimulated && multimidiaLendo()) {
            source = null
            val confirmado = painelReaderAtMs > 0 && System.currentTimeMillis() - painelReaderAtMs < PAINEL_READER_MS
            conn = ConnectionInfo(ConnState.IDLE, if (confirmado) MULTIMIDIA_LE else ESPERANDO_PAINEL)
            publish()
            return
        }
        // Multimídia que só mostra o painel: não conecta no adaptador. Com o celular lendo o carro, os dois disputavam o
        // adaptador (uma conexão por vez) e o celular falhava ("read failed"). Liga em Ajustes > Ao ligar o carro.
        if (br.com.monitor2008.data.Features.mediaControl && !store.useSimulated && !store.backgroundReading) {
            source = null
            conn = ConnectionInfo(ConnState.IDLE, "Quem lê o carro é o celular; este multimídia só mostra o painel.")
            publish()
            return
        }
        val src: ObdSource = if (store.useSimulated) {
            SimulatedSource()
        } else {
            BluetoothObdSource(app, store.adapterName.ifBlank { null })
        }
        source = src
        infoJob = scope.launch {
            src.info.collect {
                // Conexão perdida ou carro desligado: a viagem termina aqui.
                if (it.state != ConnState.CONNECTED) closeTrip()
                val estadoAntes = conn.state
                conn = it
                if (it.state == ConnState.CONNECTED) {
                    if (estadoAntes != ConnState.CONNECTED || settledSinceMs == 0L) settledSinceMs = System.currentTimeMillis()
                    lastAddr = (src as? BluetoothObdSource)?.connectedAddress
                    store.lastVin = it.vin?.takeIf { v -> Vehicles.validVin(v) }
                    reconcileCar()
                }
                // Falhas: lidas assim que conecta, mesmo com o motor desligado (só a ignição ligada).
                if (it.state == ConnState.CONNECTED && !tripDtcsRead) readTripDtcs()
                publish()
            }
        }
        sourceJob = scope.launch {
            src.samples().collect { onSample(it) }
        }
    }

    private fun driveSetting() = DriveModeSetting.values().firstOrNull { it.name == store.driveMode } ?: DriveModeSetting.AUTO

    fun setHighContrast(on: Boolean) { store.highContrast = on; publish() }

    fun setDriveMode(m: DriveModeSetting) { store.driveMode = m.name; driveTracker.reset(); publish() }

    /** Alerta grave falado uma vez a cada 10 minutos por tipo (motor muito quente, bateria sem carga). */
    private fun speakCritical(s: Sample) {
        if (store.useSimulated) return
        val now = System.currentTimeMillis()
        (CriticalAlerts.check(s.coolantC, s.batteryV, s.rpm, lowBattery.alarm) + listOfNotNull(tankAlert())).forEach { a ->
            if (CriticalAlerts.shouldSpeak(a.id, now, alertSpoken)) {
                alertSpoken[a.id] = now
                VoiceAssistant.get(app).say(a.spoken)
            }
        }
    }

    private fun tankAlert() =
        FuelTank.reserveAlert(tankEstimateL, tankCapacityL(), FuelTank.rangeKm(tankEstimateL, trip.avgKmPerL))

    private var lastTankPoint: br.com.monitor2008.domain.TankPoint? = store.tankHistory().lastOrNull()

    /** Guarda o nível estimado no histórico (gráfico). [force]: abastecimento ou ajuste, grava sempre. */
    private fun recordTank(kind: String, force: Boolean = false) {
        val l = tankEstimateL ?: return
        val now = System.currentTimeMillis()
        if (!force && !br.com.monitor2008.domain.TankHistory.shouldRecord(lastTankPoint, l, now)) return
        val pt = br.com.monitor2008.domain.TankPoint(now, l, kind)
        store.addTankPoint(pt)
        lastTankPoint = pt
    }

    /** O dono corrige o nível à mão (ex.: "agora tem meio tanque"). */
    fun setTankLevelPercent(percent: Double) {
        tankEstimateL = FuelTank.litersFromPercent(percent, tankCapacityL())
        store.tankEstimateL = tankEstimateL
        recordTank("ajuste", force = true)
        touchVivo()
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
    }

    /** Motor girando na amostra anterior: ao ligar o motor, a escuta da palavra "Monitor" volta. */
    private var engineWasRunning = false

    // ---- Registro da tensão da bateria com a rotação, a velocidade e a carga ----

    private fun recordBattery(s: Sample) {
        val volts = s.batteryV ?: return
        val rpm = s.rpm ?: return
        if (store.useSimulated || rpm < BatteryLog.MIN_RPM) return
        val p = BatteryPoint(s.timeMs, volts, rpm, s.speedKmh ?: 0.0, s.loadPct, s.throttlePct, s.coolantC)
        if (!BatteryLog.shouldRecord(lastBatteryPoint, p)) return
        lastBatteryPoint = p
        synchronized(batteryPoints) {
            batteryPoints += p
            batteryPending += p
            if (batteryPoints.size > BatteryLog.MAX_POINTS) batteryPoints.subList(0, batteryPoints.size - BatteryLog.MAX_POINTS).clear()
        }
        if (s.timeMs - batteryStatsAtMs > 5_000L) {
            batteryStatsAtMs = s.timeMs
            batteryStatsCache = synchronized(batteryPoints) { BatteryLog.allStats(batteryPoints) }
        }
    }

    private fun flushBattery() {
        val lote = synchronized(batteryPoints) { batteryPending.toList().also { batteryPending.clear() } }
        BatteryStore(app, store.carKey).append(lote)
    }

    /** Texto para o mecânico: resumo por situação e amostra das leituras (compartilha pelo WhatsApp). */
    fun batteryReport(): String = BatteryLog.report(Vehicles.nameOf(store.carKey), synchronized(batteryPoints) { batteryPoints.toList() })

    fun clearBatteryLog() {
        synchronized(batteryPoints) { batteryPoints.clear(); batteryPending.clear() }
        lastBatteryPoint = null
        batteryStatsCache = emptyList()
        BatteryStore(app, store.carKey).clear()
        publish()
    }

    private fun onSample(s: Sample) {
        lowBattery.update(s.timeMs, s.batteryV, s.rpm)
        recordBattery(s)
        val running = (s.rpm ?: 0.0) > 300
        if (running && !engineWasRunning) MicService.update(app, renew = true)
        engineWasRunning = running
        speakCritical(s)
        val dt = if (lastTimeMs == 0L || br.com.monitor2008.data.Nuvem.aguardandoVivo(store)) 0.0 else ((s.timeMs - lastTimeMs) / 1000.0).coerceIn(0.0, 5.0)
        lastTimeMs = s.timeMs
        val speed = s.speedKmh ?: 0.0

        val engine = EngineConfig(displacementL = vehicle.displacementL, volumetricEfficiency = store.volumetricEfficiency)
        val raw = FuelCalc.estimate(s, FuelBlend(store.ethanolFraction), engine, calibration = 1.0)
        val lph = raw?.let { it.litersPerHour * store.calibration }

        // Só com o motor ligado (ou andando): parado com a ignição ligada não puxa a média para baixo.
        if ((s.rpm ?: 0.0) > 400 || speed > 1) {
            trip.add(dt, speed, lph)
            if (dt > 0.0 && !store.useSimulated) touchVivo()
            // Desconta do tanque o que o app estima ter gasto (só depois de um abastecimento cheio).
            if (lph != null) tankEstimateL = FuelTank.afterDriving(tankEstimateL, lph * dt / 3600.0)
        }
        val km = speed * dt / 3600.0
        odometerKm += km
        kmSinceFull += km
        if (raw != null) uncalLiters += raw.litersPerHour * dt / 3600.0

        lastSample = s
        lastLph = lph
        lastMethod = raw?.method
        lastKmPerL = lph?.let { FuelCalc.kmPerL(speed, it) }
        lastKmPerL?.let {
            history.addLast(it)
            if (history.size > 120) history.removeFirst()
        }
        s.speedKmh?.let {
            speedHistory.addLast(it)
            if (speedHistory.size > SPEED_POINTS) speedHistory.removeFirst()
        }

        if (!store.useSimulated) {
            recordHealth(s, dt)
            // O contador anda de 1 em 1 km: confere só quando muda (e na primeira leitura de cada conexão).
            // Espera o carro assentar (chassi, multimídia e adaptador): conferir antes podia comparar o contador de um carro
            // com o hodômetro de outro e inventar quilômetros "rodados sem o app".
            if (System.currentTimeMillis() - settledSinceMs >= SETTLE_MS) {
                s.distSinceClearKm?.let { if (it != lastDistCounter) { lastDistCounter = it; checkMissedDistance(it) } }
            }
        }

        if (s.timeMs - lastSaveMs > 20_000) {
            saveNow()
            lastSaveMs = s.timeMs
        }
        publish()
    }

    /**
     * Compara o contador de km da central com o que o app viu desde a última leitura: a diferença
     * são km rodados sem o app conectado. Acerta o hodômetro (manutenção e prazos) e tira o tanque
     * atual da calibração e da nota do posto, porque faltam os litros dessa parte.
     */
    private fun checkMissedDistance(counterKm: Double) {
        val missed = MissedDistance.missedKm(store.distCounterKm, store.distCounterAppKm, counterKm, odometerKm)
        if (missed != null) {
            odometerKm += missed
            store.tankIncomplete = true
            val total = Math.round(missed + (store.missedNotice?.let { Regex("""^(\d+)""").find(it)?.value?.toDoubleOrNull() } ?: 0.0))
            store.missedNotice = "$total km rodados sem o app conectado. O hodômetro e os prazos de manutenção foram " +
                "ajustados; o consumo deste tanque não entra na calibração nem na nota do posto."
            saveNow()
        }
        store.saveDistCounter(counterKm, odometerKm)
    }

    fun dismissMissedNotice() { store.missedNotice = null; publish() }

    /** Alimenta a viagem da tela Saúde. Simulação não grava (não pode sujar o histórico do carro). */
    private fun recordHealth(s: Sample, dt: Double) {
        // Mais de 2 min sem leitura = o multimídia dormiu (ignição desligada) e acordou: é outra viagem.
        // Sem isso, como o app nunca via o motor parado, todas as saídas viravam uma viagem só.
        if (lastHealthMs != 0L && s.timeMs - lastHealthMs > SLEEP_GAP_MS) closeTrip()
        lastHealthMs = s.timeMs
        recorder.add(s, dt)
        if (s.timeMs - lastPendingMs > 60_000) {
            recorder.finish()?.let(healthStore::savePending)
            lastPendingMs = s.timeMs
        }
        val running = (s.rpm ?: 0.0) > 400
        if (running) {
            engineOffSince = 0L
            // Falhas armazenadas e pendentes: uma leitura por viagem (normalmente já feita ao conectar).
            if (!tripDtcsRead) readTripDtcs()
        } else if (recorder.started) {
            if (engineOffSince == 0L) engineOffSince = s.timeMs
            if (s.timeMs - engineOffSince > ENGINE_OFF_TRIP_END_MS) closeTrip()
        }
    }

    private fun readTripDtcs() {
        if (store.useSimulated) return
        val src = source ?: return
        tripDtcsRead = true
        scope.launch {
            // A conexão pode cair no meio da leitura (Bluetooth "Broken pipe" ao desligar o carro): sem o try, o
            // erro fechava o app (0.1.175). Sem leitura, deixa para a próxima conexão.
            try {
                val stored = src.readDtcs()
                val pending = src.readPendingDtcs()
                recorder.setDtcs(stored, pending)
                dtcs = stored; pendingDtcs = pending
                publish()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                tripDtcsRead = false
            }
        }
    }

    /** Fecha a viagem em andamento e grava o resumo, se ela durou o suficiente. */
    private fun closeTrip() {
        recorder.finish()?.let { t ->
            trips = (trips + t).takeLast(400)
            healthStore.save(trips)
        }
        healthStore.clearPending()
        recorder = HealthRecorder()
        tripDtcsRead = false
        engineOffSince = 0L
    }

    // ---------- ações das telas ----------

    fun readDtcs() {
        val src = source ?: return
        scope.launch {
            try {
                dtcs = src.readDtcs()
                pendingDtcs = src.readPendingDtcs()
                publish()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // Conexão caiu no meio: as falhas ficam como estavam; o botão pode ser tocado de novo.
            }
        }
    }

    /** Dicas de manutenção preventiva com tudo que já foi coletado (botão da aba Saúde). */
    fun preventiveTips(): List<Tip> {
        val u = _ui.value
        return Advisor.tips(
            AdvisorInput(
                trips = trips,
                health = u.health,
                maint = u.maint.map { it.item to it.status },
                tripKmPerL = realTrip.avgKmPerL,
                tripKm = realTrip.distanceKm,
                ethanolFraction = store.ethanolFraction,
                calibrated = refuelList.any { it.realKmPerL != null },
                storedDtcs = dtcs ?: trips.lastOrNull()?.storedDtcs.orEmpty(),
                pendingDtcs = pendingDtcs ?: trips.lastOrNull()?.pendingDtcs.orEmpty(),
                vehicle = vehicle,
            ),
        )
    }

    /** Relatório em texto para o mecânico (botão da aba Saúde). */
    fun mechanicReport(appVersion: String): String {
        val u = _ui.value
        val today = LocalDate.now()
        val fuel = when {
            store.ethanolFraction >= 0.9 -> "Etanol"
            else -> "Gasolina E${Math.round(store.ethanolFraction * 100)}"
        }
        return Report.build(
            ReportInput(
                dateText = "%02d/%02d/%d".format(today.dayOfMonth, today.monthValue, today.year),
                appVersion = appVersion,
                carKm = u.carKm,
                tripsRecorded = trips.size,
                storedDtcs = dtcs ?: trips.lastOrNull()?.storedDtcs,
                pendingDtcs = pendingDtcs ?: trips.lastOrNull()?.pendingDtcs,
                health = u.health,
                maint = u.maint.map { it.item to it.status },
                tripKm = realTrip.distanceKm,
                tripKmPerL = realTrip.avgKmPerL,
                fuelName = fuel,
                tips = preventiveTips(),
                vehicle = vehicle,
            ),
        )
    }

    fun registerMaintDone(id: String) {
        if (_ui.value.moving) return
        store.setMaintDone(id, odometerKm, LocalDate.now().toEpochDay())
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
    }

    /** Item feito em outro km/data. [carKm] é o km do painel (null = km atual). */
    fun registerMaintAt(id: String, carKm: Double?, epochDay: Long) {
        if (_ui.value.moving) return
        store.setMaintDone(id, appKmOf(carKm), epochDay)
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
    }

    fun setPipOnLeave(on: Boolean) { store.pipOnLeave = on; publish() }

    /** Carro deste aparelho: muda a cilindrada do consumo (método MAP) e as dicas do modelo. */
    private val vehicle: Vehicle get() = Vehicles.byId(store.carKey) ?: Vehicles.AUTO

    /** O dono escolheu o carro: vale para o chassi conectado agora (ou, sem chassi, para o adaptador). */
    fun setVehicle(id: String) {
        if (Vehicles.byId(id) == null) return
        val vin = store.lastVin
        if (vin != null) {
            store.learnVin(vin, id)
            store.confirmVin(vin)
        } else {
            lastAddr?.let { store.learnAdapter(it, id) }
        }
        val painel = freshPainelCar()
        store.vehicleNotice = if (painel != null && painel != id) {
            "O multimídia diz ${Vehicles.nameOf(painel)}, mas você escolheu ${Vehicles.nameOf(id)} aqui. " +
                "Para trocar de vez, mude o carro no multimídia (Ajustes > Carro)."
        } else ""
        if (id != store.carKey) {
            store.vehicleId = id
            reloadForCar()
        }
        lastCarKey = "$painel|${store.lastVin}|$lastAddr" // a escolha do dono não é desfeita na hora
        publish()
    }

    // ---- Qual é o carro: multimídia (escolha fixa) > chassi > adaptador (ver domain/CarIdentity) ----
    @Volatile private var painelCar: String? = null
    @Volatile private var painelCarAtMs = 0L
    @Volatile private var lastAddr: String? = null
    private var lastCarKey = ""
    /** Quando a conexão atual (ou a última troca de carro) começou: o contador de km só é conferido depois de o carro assentar. */
    @Volatile private var settledSinceMs = 0L

    private fun freshPainelCar(): String? = painelCar?.takeIf { System.currentTimeMillis() - painelCarAtMs < 20_000L }

    /**
     * O carro que o multimídia disse por último, se ele respondeu nos últimos [PAINEL_KEEP_MS]. Usado para decidir o
     * carro: uma falha de rede de alguns segundos não pode trocar o carro (antes, sem resposta por 20 s, o adaptador
     * voltava a decidir, trocava de carro, a conexão reiniciava e o celular ficava conectando e desconectando).
     */
    private fun lastPainelCar(): String? = painelCar?.takeIf { System.currentTimeMillis() - painelCarAtMs < PAINEL_KEEP_MS }

    /** O multimídia do carro avisou qual é o carro dele (chega a cada envio). */
    fun carFromPainel(id: String) {
        if (Vehicles.byId(id) == null) return
        painelCar = id
        painelCarAtMs = System.currentTimeMillis()
        reconcileCar()
    }

    /** Junta as pistas e, se algo mudou desde a última conta, decide o carro, aprende e troca. */
    private fun reconcileCar() {
        if (!store.autoDetect) return
        val painel = lastPainelCar()
        val vin = store.lastVin
        val addr = lastAddr
        val key = "$painel|$vin|$addr"
        if (key == lastCarKey) return
        lastCarKey = key
        val vinCar = vin?.let { store.vinCars[it] ?: Vehicles.candidateByWmi(it)?.id ?: Vehicles.customKey(it) }
        val d = CarIdentity.decide(
            painel = painel, vinCar = vinCar, vinConfirmed = vin != null && vin in store.vinConfirmed,
            adapterCar = addr?.let { store.adapterCars[it.uppercase()] }, current = store.carKey,
        )
        if (vin != null && vinCar != null && store.vinCars[vin] == null) store.learnVin(vin, vinCar) // guarda o palpite
        if (d.confirmVin && vin != null) { store.learnVin(vin, d.carId); store.confirmVin(vin) }
        // O multimídia corrige o cadastro do adaptador, mesmo que estivesse gravado como de outro carro.
        if (d.learnAdapter && addr != null) store.learnAdapter(addr, d.carId)
        store.vehicleNotice = when (d.source) {
            CarSource.PAINEL ->
                d.correctedFrom?.let { "Este adaptador (ou chassi) estava gravado como do ${Vehicles.nameOf(it)}; o multimídia diz " +
                    "${Vehicles.nameOf(d.carId)} e o app corrigiu o cadastro." } ?: ""
            CarSource.VIN_GUESS ->
                if (Vehicles.isCustomKey(d.carId)) "Chassi novo ($vin): sem perfil cadastrado, usando o perfil genérico. Escolha o modelo em Ajustes, se quiser."
                else "Chassi $vin identificado como ${Vehicles.nameOf(d.carId)} (palpite pela fábrica). Escolha o carro certo em Ajustes, ou deixe o multimídia confirmar."
            CarSource.NONE ->
                if (addr != null) "O carro não informou o chassi e este adaptador ($addr) ainda não está ligado a nenhum carro, e o multimídia não disse qual é; " +
                    "o app manteve ${Vehicles.nameOf(store.carKey)}. Defina o carro no multimídia (Ajustes > Carro) ou escolha aqui em Ajustes, uma vez."
                else ""
            else -> ""
        }
        // Dentro do launch confere de novo: as pistas podem chegar mais de uma vez antes de a troca acontecer.
        if (d.carId != store.carKey) scope.launch {
            if (store.carKey != d.carId) {
                store.vehicleId = d.carId
                reloadForCar() // troca os dados do carro sem derrubar a conexão com o adaptador
            }
        }
        publish()
    }

    /** Liga ou desliga a identificação automática. Ao ligar, já confere as pistas de agora. */
    fun setAutoDetect(on: Boolean) {
        store.autoDetect = on
        if (on) { lastCarKey = ""; reconcileCar() }
        publish()
    }

    /** Recarrega o que é de cada carro (viagem, odômetro, abastecimentos, Saúde) e reconecta. */
    /** Recarrega o carro deste aparelho (depois de trazer os dados da nuvem). */
    fun recarregarCarro() = reloadForCar()

    private fun reloadForCar() {
        settledSinceMs = System.currentTimeMillis()
        flushBattery()
        synchronized(batteryPoints) { batteryPoints.clear(); batteryPending.clear(); batteryPoints.addAll(BatteryStore(app, store.carKey).load()) }
        lastBatteryPoint = null
        batteryStatsCache = BatteryLog.allStats(batteryPoints)
        br.com.monitor2008.data.Nuvem.trocouCarro()
        odometerKm = store.odometerKm
        uncalLiters = store.uncalLiters
        kmSinceFull = store.kmSinceFull
        tankEstimateL = store.tankEstimateL
        realTrip.reset()
        store.loadTrip()?.let { a -> realTrip.restore(a[0], a[1], a[2], a[3], a.getOrElse(4) { a[1] }) }
        refuelList = store.refuels().asReversed()
        stationList = store.stations()
        healthStore = HealthStore(app, store.carKey)
        trips = healthStore.load().let { saved ->
            healthStore.takePending()?.let { (saved + it).takeLast(400).also(healthStore::save) } ?: saved
        }
        recorder = HealthRecorder()
        lastHealthMs = 0L
        lastDistCounter = null
        lastPendingMs = 0L
        tripDtcsRead = false
        engineOffSince = 0L
        // Já conectado: continua lendo o mesmo adaptador; só os dados (viagem, abastecimentos, Saúde) trocam de carro.
        // Reiniciar a conexão aqui fazia o celular conectar e desconectar a cada troca.
        if (conn.state != ConnState.CONNECTED) start() else publish()
    }

    fun diagnosticLog(): List<String> = source?.diagnosticLog().orEmpty()

    fun resetTrip() {
        // Antes de zerar, guarda o resumo do trajeto para estudar depois (e envia para a nuvem, se houver conta).
        if (!store.useSimulated && br.com.monitor2008.domain.TripArchive.shouldArchive(trip.distanceKm)) {
            store.archiveTrip(
                br.com.monitor2008.domain.TripRecord(
                    endMs = System.currentTimeMillis(), distanceKm = trip.distanceKm, liters = trip.liters, seconds = trip.seconds,
                    kmWithFuel = trip.kmWithFuel, litersMoving = trip.litersMoving, pricePerLiter = store.fuelPrice,
                    calibration = store.calibration, ethanolFraction = store.ethanolFraction, odometerKm = odometerKm,
                ),
            )
            try { br.com.monitor2008.data.Nuvem.enviarTrajetos(store) } catch (_: Exception) { }
            br.com.monitor2008.data.Nuvem.mudou(app, store)
        }
        trip.reset(); history.clear()
        if (!store.useSimulated) store.tripSinceDay = LocalDate.now().toEpochDay()
        saveNow()
        touchVivo()
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
    }

    /**
     * [manualStation]: nome e endereço digitados à mão quando o GPS não achou o posto (sem coordenadas).
     * Só vale se [place] for nulo.
     */
    fun registerRefuel(
        liters: Double, price: Double, full: Boolean, ethanol: Boolean = store.ethanolFraction >= 0.9,
        place: StationDraft? = null, manualStation: Pair<String, String>? = null,
    ) {
        if (_ui.value.moving) return
        // Litros reais ÷ previstos do tanque que termina agora: só de cheio a cheio, sem parcial no meio.
        // Tanque com km rodados sem o app: faltam litros na conta, então não mede nem calibra.
        val incomplete = store.tankIncomplete
        val tankRatio = if (full && !incomplete && store.baselineValid && store.pendingRealLiters == 0.0 && uncalLiters > 1.0 && kmSinceFull > 20.0) {
            liters / uncalLiters
        } else null
        val stationId = place?.let { saveStation(it) } ?: manualStation?.let { saveManualStation(it.first, it.second) }
        // O combustível escolhido no abastecimento passa a valer no cálculo do consumo.
        if (ethanol) store.ethanolFraction = 0.95 else if (store.ethanolFraction >= 0.9) store.ethanolFraction = 0.32
        val before = RefuelState(
            // Tanque incompleto e cheio agora: recomeça a medição deste ponto, sem mexer na calibração.
            baselineValid = store.baselineValid && !(incomplete && full),
            uncalLiters = uncalLiters,
            pendingRealLiters = store.pendingRealLiters,
            kmSinceFull = kmSinceFull,
            factor = store.calibration,
        )
        val result = FuelCalc.applyRefuel(before, liters, full)
        store.baselineValid = result.state.baselineValid
        store.pendingRealLiters = result.state.pendingRealLiters
        store.calibration = result.state.factor
        uncalLiters = result.state.uncalLiters
        kmSinceFull = result.state.kmSinceFull
        store.fuelPrice = price
        if (full) store.tankIncomplete = false
        tankEstimateL = FuelTank.afterRefuel(tankEstimateL, tankCapacityL(), liters, full)
        store.tankEstimateL = tankEstimateL
        recordTank("abasteceu", force = true)
        touchVivo()
        store.addRefuel(
            Refuel(
                LocalDate.now().toEpochDay(), liters, price, full, odometerKm, result.realKmPerL,
                timeMs = System.currentTimeMillis(), stationId = stationId, ethanol = ethanol, tankRatio = tankRatio,
            ),
        )
        store.saveProgress(odometerKm, uncalLiters, kmSinceFull)
        refuelList = store.refuels().asReversed()
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
    }

    /** Posto digitado à mão (sem GPS): o mesmo nome reaproveita o posto; senão cria um sem localização. */
    private fun saveManualStation(name: String, address: String): String {
        val existing = stationList.firstOrNull { it.semLocalizacao && it.name.equals(name, ignoreCase = true) }
        if (existing != null) return existing.id
        val s = Station(java.util.UUID.randomUUID().toString(), name, address, 0.0, 0.0)
        stationList = stationList + s
        store.saveStations(stationList)
        return s.id
    }

    /**
     * Apaga um abastecimento (identificado pela hora). Não desfaz o que ele mudou na calibração do consumo:
     * se foi uma simulação que mexeu no fator, ajuste o fator em Ajustes.
     */
    fun deleteRefuel(timeMs: Long) {
        if (_ui.value.moving) return
        store.updateRefuels { list -> list.filter { it.timeMs != timeMs } }
        refuelList = store.refuels().asReversed()
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
    }

    /** Corrige um abastecimento já registrado. Campos nulos ficam como estão. Não recalcula a calibração. */
    fun editRefuel(timeMs: Long, liters: Double?, price: Double?, full: Boolean?, ethanol: Boolean?, stationName: String?) {
        if (_ui.value.moving) return
        val all = store.refuels()
        val i = all.indexOfFirst { it.timeMs == timeMs }
        if (i < 0) return
        var r = all[i]
        if (liters != null && liters > 0) r = r.copy(liters = liters)
        if (price != null && price > 0) r = r.copy(pricePerLiter = price)
        if (full != null) r = r.copy(full = full)
        if (ethanol != null) r = r.copy(ethanol = ethanol)
        val nome = stationName?.trim().orEmpty()
        if (nome.isNotEmpty()) {
            val id = r.stationId
            if (id != null && stationList.any { it.id == id }) {
                stationList = stationList.map { if (it.id == id) it.copy(name = nome) else it }
                store.saveStations(stationList)
            } else {
                r = r.copy(stationId = saveManualStation(nome, ""))
            }
        }
        val editado = r
        // Troca pela hora (não pela posição lida antes): se a lista mudou no meio, não grava por cima de outro.
        store.updateRefuels { list -> list.map { if (it.timeMs == timeMs) editado else it } }
        refuelList = store.refuels().asReversed()
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
    }

    /** Posto já registrado a menos de 150 m vira o mesmo (atualiza o nome); senão cria um novo. Devolve o id. */
    private fun saveStation(d: StationDraft): String {
        val existing = FuelQuality.nearest(stationList, d.lat, d.lon)
        stationList = if (existing != null) {
            stationList.map { if (it.id == existing.id) it.copy(name = d.name.ifBlank { it.name }) else it }
        } else {
            stationList + Station(java.util.UUID.randomUUID().toString(), d.name.ifBlank { "Posto" }, d.address, d.lat, d.lon)
        }
        store.saveStations(stationList)
        return existing?.id ?: stationList.last().id
    }

    /** Posto já registrado perto deste ponto (para o diálogo do abastecimento mostrar o nome). */
    fun stationNear(lat: Double, lon: Double): Station? = FuelQuality.nearest(stationList, lat, lon)

    fun renameStation(id: String, name: String) {
        if (name.isBlank()) return
        stationList = stationList.map { if (it.id == id) it.copy(name = name.trim()) else it }
        store.saveStations(stationList)
        publish()
    }

    fun updateLocation(lat: Double, lon: Double) { here = lat to lon; publish() }

    fun registerOilChange() {
        if (_ui.value.moving) return
        store.oilLastKm = odometerKm
        store.oilLastDay = LocalDate.now().toEpochDay()
        publish()
    }

    /** Converte km do hodômetro do carro para km do app (é como as trocas ficam gravadas). */
    private fun appKmOf(carKm: Double?): Double = carKm?.let { k -> store.odoOffset?.let { k - it } } ?: odometerKm

    /** Troca de óleo feita em outro km/data (ex.: na oficina, antes de instalar o app). */
    fun registerOilAt(carKm: Double?, epochDay: Long) {
        if (_ui.value.moving) return
        store.oilLastKm = appKmOf(carKm)
        store.oilLastDay = epochDay
        publish()
    }

    /** Informa o km do painel do carro. Daí em diante a manutenção usa o hodômetro real. */
    fun setCarOdometer(carKm: Double) {
        if (_ui.value.moving || carKm < 0) return
        store.odoOffset = carKm - odometerKm
        store.odoCheckedMs = System.currentTimeMillis()
        publish()
    }

    /** "Está batendo" no lembrete mensal do hodômetro. */
    fun confirmOdometer() {
        store.odoCheckedMs = System.currentTimeMillis()
        publish()
    }

    fun setFuelPrice(v: Double) { store.fuelPrice = v.coerceIn(1.0, 20.0); publish() }

    fun setEthanolFraction(f: Double) { store.ethanolFraction = f; publish() }
    /** Texto para explicar um bloqueio por "carro andando": a velocidade lida e há quanto tempo. */
    fun leituraDeVelocidade(): String {
        val s = _ui.value.sample ?: return "sem leitura de velocidade"
        val idade = (System.currentTimeMillis() - s.timeMs) / 1000
        return String.format(java.util.Locale("pt", "BR"), "%.1f km/h há %d s", s.speedKmh ?: 0.0, idade)
    }

    /** Capacidade do tanque (L). Se a estimativa ficar acima da nova capacidade, desce para ela. */
    fun setTankCapacity(l: Double) {
        val v = l.coerceIn(FuelTank.MIN_CAPACITY_L, FuelTank.MAX_CAPACITY_L)
        store.tankCapacityL = v
        tankEstimateL = tankEstimateL?.let { minOf(it, v) }
        store.tankEstimateL = tankEstimateL
        publish()
    }

    fun setCalibration(v: Double) { store.calibration = v.coerceIn(FuelCalc.MIN_FACTOR, FuelCalc.MAX_FACTOR); publish() }

    /**
     * Calibra pelo consumo médio do painel do carro (zerado junto com o trajeto do app): ajusta o fator e
     * corrige o combustível já somado, então a média do trajeto passa a bater com a do carro. Devolve o texto
     * para o aviso na tela.
     */
    fun calibrateByCar(carKmPerL: Double): String {
        if (_ui.value.moving) return "Calibrar só com o carro parado (o app leu ${leituraDeVelocidade()})."
        if (!(carKmPerL in 2.0..40.0)) return "O consumo do painel do carro deve estar entre 2 e 40 km/l."
        val ours = trip.avgKmPerL ?: return "O trajeto do app ainda não mediu consumo. Rode alguns km."
        if (trip.distanceKm < 5.0) return "Rode pelo menos 5 km com os dois trajetos zerados juntos."
        val before = store.calibration
        val next = FuelCalc.factorFromCarComputer(before, ours, carKmPerL)
        store.calibration = next
        trip.scaleFuel(next / before)
        saveNow()
        touchVivo()
        br.com.monitor2008.data.Nuvem.mudou(app, store)
        publish()
        val nova = trip.avgKmPerL
        return String.format(
            java.util.Locale("pt", "BR"),
            "Calibrado: fator %.2f (era %.2f). A média do trajeto agora é %.1f km/l.", next, before, nova ?: carKmPerL,
        )
    }
    fun setVolumetricEfficiency(v: Double) { store.volumetricEfficiency = v.coerceIn(0.5, 1.0); publish() }
    fun setAdapterName(name: String) {
        if (store.adapterName == name) return
        store.adapterName = name
        if (store.useSimulated) publish() else start() // reconecta já com o adaptador escolhido
    }

    @SuppressLint("MissingPermission") // a permissão é conferida logo abaixo
    /** Lê os aparelhos pareados. O pareamento em si é feito nas configurações de Bluetooth do aparelho. */
    fun refreshPaired() {
        val ctx = app
        paired = if (BtPermissions.missing(ctx).isNotEmpty()) {
            PairedList(problem = "O app ainda não tem permissão para usar o Bluetooth.", needsPermission = true)
        } else {
            val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter
            when {
                adapter == null -> PairedList(problem = "Este aparelho não tem Bluetooth.")
                !adapter.isEnabled -> PairedList(problem = "Bluetooth desligado. Ligue o Bluetooth e toque em Atualizar.")
                else -> try {
                    val names = adapter.bondedDevices.mapNotNull { it.name ?: it.address }.distinct().sorted()
                    PairedList(names, if (names.isEmpty()) {
                        // Adaptador BLE (como o OBDBLE) não é pareado: a lista vazia é normal com ele (relato da 0.1.66).
                        if (conn.state == ConnState.CONNECTED) "" else
                            "Nenhum aparelho clássico pareado. Normal para adaptador BLE (como o OBDBLE): ele conecta sem parear."
                    } else "")
                } catch (e: SecurityException) {
                    PairedList(problem = "O app ainda não tem permissão para usar o Bluetooth.", needsPermission = true)
                }
            }
        }
        publish()
    }

    fun setSimulated(simulated: Boolean) {
        if (store.useSimulated == simulated) return
        store.useSimulated = simulated
        ReadingService.update(app, enabled = !simulated)
        start()
    }

    /** Grava o progresso (odômetro, acumuladores e trajeto). Chamado a cada 20 s e quando o app sai da tela. */
    fun saveNow() {
        flushBattery()
        store.saveProgress(odometerKm, uncalLiters, kmSinceFull)
        store.tankEstimateL = tankEstimateL
        recordTank("rodando")
        if (!store.useSimulated) br.com.monitor2008.data.Nuvem.auto(app, store)
        realTrip.let { store.saveTrip(it.distanceKm, it.liters, it.seconds, it.kmWithFuel, it.litersMoving) }
    }

    private fun stationRatings(): List<StationRating> {
        if (stationList.isEmpty()) return emptyList()
        val stops = refuelList.map { FuelStop(it.timeMs, it.stationId, it.full, it.liters, it.pricePerLiter, it.ethanol, it.tankRatio) }
        val evals = FuelQuality.tanks(stops, trips, System.currentTimeMillis())
        return FuelQuality.rank(stationList, stops, evals, here)
    }

    // ---------- estado exposto ----------

    private fun publish() {
        _ui.value = snapshot()
        PainelLink.maybeSend(app, store.painelAddress, _ui.value)
    }

    private fun snapshot(): UiState {
        val today = LocalDate.now().toEpochDay()
        val plan = OilPlan(
            intervalKm = store.oilIntervalKm,
            intervalMonths = store.oilIntervalMonths,
            lastChangeKm = store.oilLastKm,
            lastChangeEpochDay = store.oilLastDay,
        )
        return UiState(
            sample = lastSample,
            kmPerL = lastKmPerL,
            litersPerHour = lastLph,
            method = lastMethod,
            tripAvgKmPerL = trip.avgKmPerL,
            tripAvgL100 = trip.avgLPer100Km,
            tripAvgKmPerLMoving = trip.avgKmPerLMoving,
            tankEstimateL = tankEstimateL,
            tankCapacityL = tankCapacityL(),
            rangeKm = FuelTank.rangeKm(tankEstimateL, trip.avgKmPerL),
            tripKm = trip.distanceKm,
            tripLiters = trip.liters,
            tripAvgSpeed = trip.avgSpeedKmh,
            tripMinutes = (trip.seconds / 60).toInt(),
            tripSinceDay = if (store.useSimulated) null else store.tripSinceDay,
            odometerKm = odometerKm,
            carKm = store.odoOffset?.let { odometerKm + it },
            driving = driveSetting().let { setting ->
                if (store.useSimulated) setting == DriveModeSetting.ALWAYS_SIMPLE
                else driveTracker.update(System.currentTimeMillis(), lastSample?.speedKmh, setting)
            },
            driveMode = driveSetting(),
            critical = if (store.useSimulated || conn.state != ConnState.CONNECTED) emptyList()
                else lastSample?.let { CriticalAlerts.check(it.coolantC, it.batteryV, it.rpm, lowBattery.alarm) }.orEmpty() + listOfNotNull(tankAlert()),
            odoCheckDue = OdometerReminder.due(System.currentTimeMillis(), store.odoCheckedMs, store.odoOffset != null,
                moving = !store.useSimulated && lastSample?.let {
                    br.com.monitor2008.domain.MovingRules.isMoving(it.speedKmh, System.currentTimeMillis() - it.timeMs)
                } == true),
            ethanolFraction = store.ethanolFraction,
            calibration = store.calibration,
            volumetricEfficiency = store.volumetricEfficiency,
            fuelPrice = store.fuelPrice,
            oil = Maintenance.oilStatus(plan, odometerKm, today),
            oilConfigured = store.oilConfigured,
            oilIntervalKm = store.oilIntervalKm,
            refuels = refuelList,
            simulated = store.useSimulated,
            adapterName = store.adapterName,
            paired = paired,
            conn = conn,
            dtcs = dtcs,
            pendingDtcs = pendingDtcs,
            // Antes e depois do último abastecimento: linha no gráfico e médias para comparar.
            health = RefuelCompare.apply(HealthRules.evaluate(trips, lastSample), trips, refuelList.firstOrNull()?.timeMs),
            tripsRecorded = trips.size,
            maint = MaintCatalog.itemsFor(vehicle).map { item ->
                MaintRow(
                    item,
                    if (store.maintConfigured(item.id)) {
                        Maintenance.itemStatus(item, store.maintLastKm(item.id), store.maintLastDay(item.id), odometerKm, today)
                    } else null,
                )
            },
            pipOnLeave = store.pipOnLeave,
            missedNotice = store.missedNotice,
            vehicle = vehicle,
            autoDetect = store.autoDetect,
            vehicleNotice = store.vehicleNotice,
            batteryStats = batteryStatsCache,
            batteryReadings = batteryPoints.size,
            stations = stationList,
            stationRatings = stationRatings(),
            history = history.toList(),
            speedHistory = speedHistory.toList(),
        )
    }

    companion object {
        /** Por quanto tempo vale o último carro que o multimídia disse (ver lastPainelCar). */
        private const val PAINEL_KEEP_MS = 10 * 60_000L
        /** O celular volta a ler o adaptador se o multimídia ficar esse tempo sem dizer que está lendo. */
        private const val PAINEL_READER_MS = 2 * 60_000L
        /** Quanto o celular espera o painel ao abrir, quando o multimídia já disse antes que é ele quem lê. */
        private const val ESPERA_PAINEL_MS = 90_000L
        const val ESPERANDO_PAINEL = "Esperando o painel do multimídia (é ele que lê o adaptador neste carro). " +
            "Se o painel não responder em 90 segundos, o celular lê."
        const val MULTIMIDIA_LE = "O multimídia do carro está lendo o adaptador: os números aparecem na tela do carro. " +
            "Para o celular voltar a ler, no painel do multimídia: Ajustes > Quem lê o adaptador > O celular."
        /** Tempo depois de conectar (ou trocar de carro) antes de conferir o contador de km da central. */
        private const val SETTLE_MS = 8_000L
        /** Motor parado por mais que isso = fim da viagem. */
        private const val ENGINE_OFF_TRIP_END_MS = 30_000L
        private const val SPEED_POINTS = 240
        private const val SLEEP_GAP_MS = 120_000L

        @Volatile private var instance: MonitorEngine? = null

        fun get(app: Application): MonitorEngine =
            instance ?: synchronized(this) { instance ?: MonitorEngine(app).also { instance = it } }
    }
}
