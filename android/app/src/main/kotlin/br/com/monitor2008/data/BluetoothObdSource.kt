package br.com.monitor2008.data

import br.com.monitor2008.domain.AdapterSweep
import br.com.monitor2008.domain.ReconnectRules
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import br.com.monitor2008.obd.Elm327Client
import br.com.monitor2008.obd.ObdParser
import br.com.monitor2008.obd.Pid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/**
 * Adaptador ELM327 por Bluetooth. Tenta primeiro o clássico (RFCOMM/SPP), se o adaptador estiver
 * pareado nas configurações do aparelho; senão procura por BLE ([BleLink]), que não usa PIN.
 *
 * Reconecta sozinho se a conexão cair e pausa a leitura com o carro desligado
 * (consultar com a ignição desligada mantém os módulos acordados e descarrega a bateria).
 *
 * NUNCA TESTADO NO CARRO. Primeira tarefa da fase 1: validar com o adaptador real.
 */
@SuppressLint("MissingPermission") // BLUETOOTH_CONNECT e BLUETOOTH_SCAN são pedidas na MainActivity
class BluetoothObdSource(
    private val context: Context,
    private val preferredName: String?,
    /** Diz se pode conectar neste endereço (o motor recusa o adaptador de outro carro quando o multimídia diz qual é o carro). */
    private val adapterAllowed: (String) -> Boolean = { true },
) : ObdSource {

    override val name = "Adaptador Bluetooth"

    private val _info = MutableStateFlow(ConnectionInfo())
    /** Endereço do adaptador que conectou (para saber de qual carro ele é). */
    @Volatile var connectedAddress: String? = null
    @Volatile private var connectedLabel: String? = null

    // Dois adaptadores por perto (carros lado a lado): o do carro com o motor ligado é o que vale (ver AdapterSweep).
    private val sweep = AdapterSweep()
    @Volatile private var relaxed = false

    /** Pode tentar este adaptador agora? Não, se o carro dele acabou de dizer que está desligado; e, com o multimídia por perto, só os do carro dele. */
    private fun allowedNow(address: String): Boolean =
        !sweep.isOff(address, System.currentTimeMillis()) && (relaxed || adapterAllowed(address))
    override val info: StateFlow<ConnectionInfo> = _info.asStateFlow()

    private val store = Store(context)
    private var socket: BluetoothSocket? = null
    private var bleLink: BleLink? = null
    private var client: Elm327Client? = null
    private val lock = Any() // o ELM327 atende um comando por vez

    // Registro para diagnóstico: conversa de inicialização e a primeira resposta de cada dado.
    private val logLines = ArrayList<String>()
    private var logging = false
    private val seen = HashSet<Pid>()

    override fun diagnosticLog(): List<String> = synchronized(logLines) { logLines.toList() }

    private fun log(line: String) {
        synchronized(logLines) {
            logLines.add(line)
            while (logLines.size > 300) logLines.removeAt(0)
        }
    }

    // wake(): corta a espera entre tentativas. Antes, a tela ligar, o celular ser desbloqueado ou o adaptador
    // "aparecer" com a conexão em erro reiniciava a fonte inteira (MonitorEngine.start), e a fonte velha ainda
    // segurava o adaptador enquanto a nova tentava: as duas se derrubavam e a conexão ficava oscilando.
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var shutDown = false

    override fun wake() { wakeSignal.trySend(Unit) }

    override fun shutdown() {
        shutDown = true
        close()
    }

    /** Espera [ms], ou menos se alguém chamar [wake]. */
    private suspend fun pause(ms: Long) {
        withTimeoutOrNull(ms) { wakeSignal.receive() }
    }

    override fun samples(): Flow<Sample> = flow {
        // Esperas que vão espaçando (domain/ReconnectRules): não insistir a noite toda no adaptador.
        var failures = 0
        var offTimes = 0
        var muteTimes = 0
        while (currentCoroutineContext().isActive && !shutDown) {
            _info.value = ConnectionInfo(ConnState.CONNECTING, "Procurando o adaptador...")
            wakeSignal.tryReceive() // um wake de antes desta tentativa não vale para a próxima espera
            val c = connect()
            if (c != null && (shutDown || !currentCoroutineContext().isActive)) { close(); break }
            if (c == null) { // connect() já deixou a mensagem de erro em _info
                if (!relaxed) {
                    // O filtro do multimídia pode ter escondido o adaptador certo: tenta de novo com todos.
                    relaxed = true
                    log("Nenhum adaptador permitido: tentando todos os que aparecem")
                    delay(1_000)
                    continue
                }
                if (sweep.anyOff(System.currentTimeMillis())) {
                    // Todos os adaptadores vistos estão com o carro desligado: espera (poupa a bateria dos carros).
                    _info.value = ConnectionInfo(ConnState.IDLE, "Carro desligado: leitura pausada. Volta sozinha quando ligar.")
                    pause(ReconnectRules.afterEngineOff(offTimes++))
                    sweep.clear()
                    relaxed = false
                    continue
                }
                relaxed = false
                pause(ReconnectRules.afterFailure(failures++))
                continue
            }
            failures = 0

            var engineOff = false
            var connectedAt = 0L
            try {
                logging = true
                seen.clear()
                val protocol = synchronized(lock) { c.initialize() }
                // Conectou mas não respondeu nada: adaptador travado (só volta tirando e pondo na tomada).
                if (ReconnectRules.mute(c.initResponses)) {
                    muteTimes++
                    log("O adaptador conectou, mas não respondeu a nenhum comando (tentativa $muteTimes).")
                    if (muteTimes >= 2) {
                        _info.value = ConnectionInfo(ConnState.ERROR,
                            "O adaptador conectou, mas não responde (travou). Tire o adaptador da tomada OBD, espere 5 segundos e coloque de novo.")
                    }
                    throw IOException("adaptador sem resposta")
                }
                muteTimes = 0
                // Sem resposta de rotação = ignição desligada: não vale insistir agora.
                val rpm0 = synchronized(lock) { c.query(Pid.RPM) }
                if (rpm0 == null) {
                    logging = false
                    engineOff = true
                } else {
                    val supported = synchronized(lock) { c.supportedPids() }
                    val vin = synchronized(lock) { c.readVin() }
                    if (vin != null) log("0902 (Chassi/VIN) -> $vin")
                    logging = false
                    _info.value = ConnectionInfo(ConnState.CONNECTED, "Conectado", protocol, supported, vin, connectedLabel)
                    connectedAt = System.currentTimeMillis()
                    // Achou o carro com o motor ligado: a próxima rodada recomeça respeitando o multimídia.
                    sweep.quickSwitches = 0
                    relaxed = false

                    val values = mutableMapOf<Pid, Double>()
                    var adapterVolts: Double? = null
                    var cycle = 0
                    var stoppedSince = 0L
                    while (currentCoroutineContext().isActive) {
                        for (pid in plan(cycle, supported)) {
                            val raw = synchronized(lock) { c.send(pid.command) }
                            val v = if (pid == Pid.MONITOR_STATUS) ObdParser.monitorStatus(raw) else ObdParser.parse(pid, raw)
                            note(pid, raw, v)
                            if (v != null) values[pid] = v
                        }
                        // O 2008 não informa o PID 42: a bateria vem da medição do próprio adaptador.
                        if (cycle % 10 == 0 && Pid.MODULE_VOLTAGE.code !in supported) {
                            val raw = synchronized(lock) { c.send("ATRV") }
                            ObdParser.voltage(raw)?.let { adapterVolts = it }
                            if (cycle == 0) log("ATRV (Bateria pelo adaptador) -> ${raw.shownRaw()} => ${adapterVolts ?: "sem valor"}")
                        }
                        emit(toSample(values, adapterVolts))
                        cycle++

                        val rpm = values[Pid.RPM]
                        if (rpm != null && rpm > 0) {
                            offTimes = 0
                            stoppedSince = 0L
                        } else {
                            val now = System.currentTimeMillis()
                            if (stoppedSince == 0L) stoppedSince = now
                            if (now - stoppedSince > ENGINE_OFF_MS) { engineOff = true; break }
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Qualquer erro (não só IOException) volta a tentar: antes, um erro de outro tipo encerrava a leitura
                // e ela só voltava ao abrir o app de novo.
                val tempo = if (connectedAt > 0) " depois de ${(System.currentTimeMillis() - connectedAt) / 1000} s conectado" else ""
                log("ERRO$tempo: ${e.message ?: e.javaClass.simpleName}")
                // Adaptador travado: mantém o aviso de tirar e pôr na tomada.
                if (muteTimes < 2) {
                    _info.value = ConnectionInfo(ConnState.ERROR, "Conexão perdida: ${e.message ?: "sem resposta"}. Tentando de novo...")
                }
            } finally {
                logging = false
                close()
            }

            if (engineOff) {
                connectedAddress?.let { sweep.markOff(it, System.currentTimeMillis()) }
                if (sweep.shouldTryAnotherNow()) {
                    // Pode ser o adaptador do carro ao lado: passa já para o outro, o do carro que está com o motor ligado.
                    sweep.quickSwitches++
                    log("Carro desligado neste adaptador (${connectedLabel ?: "?"}): procurando o outro adaptador")
                    _info.value = ConnectionInfo(ConnState.CONNECTING, "Carro desligado neste adaptador: procurando o outro...")
                    delay(1_500)
                } else {
                    _info.value = ConnectionInfo(ConnState.IDLE, "Carro desligado: leitura pausada. Volta sozinha quando ligar.")
                    pause(ReconnectRules.afterEngineOff(offTimes++))
                    sweep.clear()
                    relaxed = false
                }
            } else if (_info.value.state == ConnState.ERROR && muteTimes >= 2) {
                pause(ReconnectRules.afterFailure(muteTimes))
            } else {
                pause(RETRY_MS)
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .catch { e ->
            _info.value = ConnectionInfo(ConnState.ERROR, e.message ?: "Falha na conexão")
        }
        .onCompletion { close() }

    override suspend fun readDtcs(): List<String> = withContext(Dispatchers.IO) {
        val c = client ?: return@withContext emptyList()
        synchronized(lock) { c.readDtcs() }
    }

    override suspend fun readPendingDtcs(): List<String> = withContext(Dispatchers.IO) {
        val c = client ?: return@withContext emptyList()
        synchronized(lock) { c.readPendingDtcs() }
    }

    /** Guarda no registro a primeira resposta de cada dado, para ver o que o carro realmente devolve. */
    private fun note(pid: Pid, raw: String, value: Double?) {
        if (!seen.add(pid)) return
        val shown = raw.shownRaw()
        log("${pid.command} (${pid.label}) -> $shown => ${value ?: "sem valor"}")
    }

    /**
     * PIDs rápidos a cada ciclo; os lentos (temperaturas, bateria, nível) a cada 10 ciclos.
     * A sonda antes do catalisador e a correção curta ficam nos rápidos: a saúde da sonda é medida
     * pelo quanto ela oscila.
     */
    private fun plan(cycle: Int, supported: Set<Int>): List<Pid> {
        val fast = listOf(Pid.RPM, Pid.SPEED, Pid.FUEL_RATE, Pid.MAF, Pid.MAP, Pid.LOAD, Pid.O2_S1, Pid.STFT)
        val slow = listOf(
            Pid.COOLANT_TEMP, Pid.INTAKE_TEMP, Pid.MODULE_VOLTAGE, Pid.FUEL_LEVEL, Pid.THROTTLE,
            Pid.LTFT, Pid.TIMING, Pid.O2_S2, Pid.MONITOR_STATUS, Pid.DIST_SINCE_CLEAR,
        )
        val wanted = if (cycle % 10 == 0) fast + slow else fast
        // Se o filtro esvaziar a lista (máscara mal lida), consulta tudo: o que não existir volta NO DATA.
        return wanted.filter { it.code in supported }.ifEmpty { wanted }
    }

    private fun toSample(v: Map<Pid, Double>, adapterVolts: Double?) = Sample(
        timeMs = System.currentTimeMillis(),
        rpm = v[Pid.RPM],
        speedKmh = v[Pid.SPEED],
        coolantC = v[Pid.COOLANT_TEMP],
        loadPct = v[Pid.LOAD],
        mapKpa = v[Pid.MAP],
        intakeC = v[Pid.INTAKE_TEMP],
        mafGs = v[Pid.MAF],
        throttlePct = v[Pid.THROTTLE],
        fuelLevelPct = v[Pid.FUEL_LEVEL],
        batteryV = v[Pid.MODULE_VOLTAGE] ?: adapterVolts,
        fuelRateLph = v[Pid.FUEL_RATE],
        stftPct = v[Pid.STFT],
        ltftPct = v[Pid.LTFT],
        timingDeg = v[Pid.TIMING],
        o2s1V = v[Pid.O2_S1],
        o2s2V = v[Pid.O2_S2],
        milOn = v[Pid.MONITOR_STATUS]?.let { (it.toInt() and 0x80) != 0 },
        dtcCount = v[Pid.MONITOR_STATUS]?.let { it.toInt() and 0x7F },
        distSinceClearKm = v[Pid.DIST_SINCE_CLEAR],
    )

    private fun fail(msg: String): Elm327Client? {
        log("ERRO: $msg")
        _info.value = ConnectionInfo(ConnState.ERROR, msg)
        return null
    }

    /**
     * Ordem: BLE primeiro, depois o clássico pareado. O adaptador do dono é duplo (OBDII clássico +
     * OBDBLE): no C4 o multimídia conseguiu parear o OBDII, e o app ficava preso tentando o clássico
     * (cada tentativa espera até o Android desistir) antes de chegar ao BLE, que é o caminho que
     * funciona no 2008. Agora o BLE vem antes, e o clássico tem limite de tempo.
     */
    private fun connect(): Elm327Client? {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: return fail("Este aparelho não tem Bluetooth")
        if (!adapter.isEnabled) return fail("Bluetooth desligado")

        val bonded = adapter.bondedDevices.toList().firstOrNull { matches(it.name) && allowedNow(it.address) }

        // Adaptador só clássico (ex.: ELM327 mini azul do C4) que já conectou antes: direto nele, sem a busca BLE.
        if (bonded != null && store.classicWorks) {
            log("Dispositivo: ${bonded.name} (${bonded.address})")
            adapter.cancelDiscovery()
            openClassic(bonded)?.let { s ->
                socket = s
                connectedAddress = bonded.address
                connectedLabel = "${bonded.name} ${bonded.address}"
                return Elm327Client(s.inputStream, s.outputStream, ::exchanged).also { client = it }
            }
        }

        // 1) BLE (por exemplo "OBDBLE"): não precisa parear nem de PIN. Busca mais curta se ainda há o clássico para tentar.
        val ble = try {
            connectBle(adapter, scanMs = if (bonded != null) 8_000 else 15_000)
        } catch (e: SecurityException) {
            return fail("Sem permissão para procurar o adaptador. Toque em Permitir Bluetooth em Ajustes.")
        }
        if (ble != null) {
            log("Dispositivo BLE: ${ble.deviceName}")
            bleLink = ble
            return Elm327Client(ble.input, ble.output, ::exchanged).also { client = it }
        }

        // 2) Bluetooth clássico, se o adaptador estiver pareado.
        if (bonded != null) {
            _info.value = ConnectionInfo(ConnState.CONNECTING, "Tentando o ${bonded.name} pelo Bluetooth clássico...")
            log("Dispositivo: ${bonded.name} (${bonded.address})")
            adapter.cancelDiscovery()
            val s = openClassic(bonded)
            if (s != null) {
                socket = s
                connectedAddress = bonded.address
                connectedLabel = "${bonded.name} ${bonded.address}"
                return Elm327Client(s.inputStream, s.outputStream, ::exchanged).also { client = it }
            }
            return fail(
                "O ${bonded.name} não respondeu. Confira a ignição ligada e se nenhum outro app (OBD do próprio multimídia, " +
                    "celular) está conectado nele. Se for um adaptador duplo (OBDII e OBDBLE), esqueça o ${bonded.name} no " +
                    "Bluetooth do aparelho para o app usar o OBDBLE. Tentando de novo...",
            )
        }
        // A busca BLE não viu NENHUM aparelho (nem vizinhos): o rádio não está recebendo anúncios.
        if (lastBleSeen == 0) {
            return fail(
                "O Bluetooth deste aparelho não está vendo nenhum aparelho BLE, nem vizinhos. Tire o adaptador da tomada OBD, " +
                    "espere 10 segundos e coloque de volta com a ignição ligada. Se continuar, atualize o sistema do multimídia " +
                    "(Informações > Verifique se há atualizações). Tentando de novo...",
            )
        }
        return fail(
            "Adaptador não encontrado. Ligue a ignição. Se o Monitor estiver aberto em outro aparelho (celular), " +
                "feche lá: o adaptador aceita uma conexão por vez (com o celular ligado no OBDII, o OBDBLE some). " +
                "Se ninguém estiver conectado, tire o adaptador da tomada OBD por 10 segundos. Tentando de novo...",
        )
    }

    /**
     * Adaptadores clássicos baratos ("ELM327 mini", nome OBDII, endereço 01:23:45:67:89:BA como o do C4)
     * nem sempre aceitam o jeito padrão. Tenta, nesta ordem: padrão (seguro), sem criptografia
     * (insecure, o que mais funciona nesses clones) e direto no canal 1, nas duas formas.
     */
    private fun openClassic(device: BluetoothDevice): BluetoothSocket? {
        val attempts: List<Pair<String, () -> BluetoothSocket>> = listOf(
            "padrão" to { device.createRfcommSocketToServiceRecord(SPP_UUID) },
            "sem criptografia" to { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            "canal 1" to {
                device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket
            },
            "canal 1 sem criptografia" to {
                device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType).invoke(device, 1) as BluetoothSocket
            },
        )
        for ((label, create) in attempts) {
            _info.value = ConnectionInfo(ConnState.CONNECTING, "Conectando no ${device.name} pelo Bluetooth clássico ($label)...")
            log("Clássico: tentando $label")
            try {
                val s = create()
                connectWithTimeout(s)
                log("Clássico: conectou ($label)")
                store.classicWorks = true
                return s
            } catch (e: Exception) {
                log("Clássico ($label) falhou: ${e.cause?.message ?: e.message ?: e.javaClass.simpleName}")
            }
        }
        return null
    }

    /** O connect() do Bluetooth clássico pode travar meio minuto; fecha o socket se passar de 12 s. */
    private fun connectWithTimeout(s: BluetoothSocket) {
        val watchdog = Thread {
            try {
                Thread.sleep(12_000)
                s.close()
            } catch (_: InterruptedException) {
            } catch (_: IOException) {
            }
        }.apply { isDaemon = true; start() }
        try {
            s.connect()
        } finally {
            watchdog.interrupt()
        }
    }

    /**
     * Conecta por BLE. Primeiro direto no endereço que já conectou antes (sem busca: com o celular
     * tocando música pelo multimídia, a busca fica lenta e às vezes não acha o adaptador); se falhar,
     * procura pelo nome. Cada conexão tenta 3 vezes, porque o chip do multimídia costuma falhar a
     * primeira (status 133) quando já tem áudio Bluetooth ativo.
     */
    /** Quantos aparelhos a última busca BLE viu (0 = o rádio não recebeu nenhum anúncio). */
    private var lastBleSeen = -1

    private fun connectBle(adapter: BluetoothAdapter, scanMs: Long): BleLink? {
        val addr = store.bleAddress
        if (addr != null && BluetoothAdapter.checkBluetoothAddress(addr) && matches(store.bleName) && allowedNow(addr)) {
            _info.value = ConnectionInfo(ConnState.CONNECTING, "Conectando no adaptador ${store.bleName}...")
            log("BLE: conectando direto em ${store.bleName} ($addr)")
            // Uma tentativa só: se o adaptador não estiver anunciando, a busca abaixo acha mais rápido
            // (antes eram 3 tentativas de 10 s antes de começar a procurar).
            openWithRetry(adapter.getRemoteDevice(addr), tries = 1)?.let { return it }
        }

        _info.value = ConnectionInfo(ConnState.CONNECTING, "Procurando o adaptador BLE...")
        val seen = mutableSetOf<String>()
        val device = BleLink.find(adapter, ::matches, scanMs = scanMs, seen = seen, allowAddress = ::allowedNow)
        if (device == null) {
            lastBleSeen = synchronized(seen) { seen.size }
            log("BLE: a busca não achou o adaptador. Aparelhos BLE vistos: ${synchronized(seen) { seen.joinToString(", ") }.ifBlank { "nenhum" }}")
            return null
        }
        return openWithRetry(device)?.also {
            store.bleAddress = device.address
            store.bleName = it.deviceName
        }
    }

    private fun openWithRetry(device: BluetoothDevice, tries: Int = 3): BleLink? {
        repeat(tries) { attempt ->
            BleLink.open(context, device, ::log)?.let {
                connectedAddress = device.address
                connectedLabel = "${it.deviceName ?: "BLE"} ${device.address}"
                return it
            }
            if (attempt < tries - 1) Thread.sleep(1_500)
        }
        return null
    }

    private fun exchanged(cmd: String, resp: String) {
        if (logging) log("$cmd -> ${resp.shownRaw()}")
    }

    /** Resposta para o registro: "|" marca cada quebra de linha, para ver como as centrais chegam. */
    private fun String.shownRaw() = trim().replace("\r\n", "|").replace('\r', '|').replace('\n', '|')
        .replace(Regex("[\\x00-\\x1F]"), "·")

    private fun matches(n: String?): Boolean {
        if (n == null) return false
        if (!preferredName.isNullOrBlank()) return n.equals(preferredName, ignoreCase = true)
        return KNOWN_NAMES.any { n.contains(it, ignoreCase = true) }
    }

    private fun close() {
        try { socket?.close() } catch (_: IOException) { }
        socket = null
        bleLink?.close()
        bleLink = null
        client = null
    }

    private companion object {
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        val KNOWN_NAMES = listOf("OBD", "ELM", "V-LINK", "VLINK", "VGATE", "IOS-")
        const val RETRY_MS = 5_000L
        const val PAUSE_MS = 60_000L
        const val ENGINE_OFF_MS = 5 * 60_000L
    }
}
