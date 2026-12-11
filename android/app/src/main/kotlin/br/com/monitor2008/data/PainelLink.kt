package br.com.monitor2008.data

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.location.Geocoder
import android.os.Handler
import android.os.Looper
import android.graphics.Bitmap
import br.com.monitor2008.domain.DriveModeSetting
import br.com.monitor2008.domain.DtcInfo
import br.com.monitor2008.domain.MaintCatalog
import br.com.monitor2008.domain.PainelHttpRules
import br.com.monitor2008.domain.RefuelMath
import br.com.monitor2008.domain.VoiceCommands
import br.com.monitor2008.domain.VoiceRefuel
import br.com.monitor2008.ui.MonitorEngine
import br.com.monitor2008.ui.StationDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import br.com.monitor2008.ui.UiState
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.util.Collections
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Liga o app do celular ao painel do multimídia (PainelServerActivity). A cada segundo, em segundo
 * plano, manda POST /estado com os números do carro e o que está tocando. A resposta traz os
 * comandos que o multimídia pediu (botões de música e rádio), que o celular executa. Sem endereço
 * em Ajustes, não faz nada.
 */
object PainelLink {
    private val pool: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "painel-envio").apply { isDaemon = true }
    }
    private val scanner: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "painel-busca").apply { isDaemon = true }
    }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var lastSentMs = 0L
    /** Endereço achado pela busca (ou o último que funcionou). */
    @Volatile private var discovered: String? = null
    /**
     * Rede Wi-Fi em que o multimídia foi achado. Com o Android Auto sem fio, o celular entra no Wi-Fi do próprio
     * multimídia, que não tem internet; o Android manda tudo pelo 4G (rede padrão) e o envio nunca chegava. Abrindo
     * a conexão por esta rede, os números chegam ao painel mesmo com o Android Auto ligado. Nulo = rede padrão
     * (hotspot do celular, como antes).
     */
    @Volatile private var discoveredNet: Network? = null
    @Volatile private var appCtx: Application? = null
    /** O que a busca e o envio ao multimídia fizeram por último (mostrado no Diagnóstico do celular). */
    @Volatile var diag: String = "Ainda não procurou o multimídia."
        private set
    private fun hora(): String = java.text.SimpleDateFormat("HH:mm:ss", Locale("pt", "BR")).format(java.util.Date())
    private val failCount = AtomicInteger(0)
    @Volatile private var lastScanMs = 0L
    private val scanning = AtomicBoolean(false)
    /** Chave (app|título|artista) da capa já enviada ao multimídia e se um envio está em curso. */
    @Volatile private var capaSent: String? = null
    private val capaSending = AtomicBoolean(false)
    /** Pedido feito pelo multimídia: a resposta vai para o painel, que fala pelo som do carro. */
    @Volatile private var vozPainelAte = 0L
    @Volatile private var falaId = 0
    @Volatile private var falaTexto = ""
    /** Abastecimento ditado pela voz do multimídia, esperando a confirmação no painel. */
    @Volatile private var pendente: JSONObject? = null
    @Volatile private var pendenteAteMs = 0L
    @Volatile private var pendenteId = 0
    /** Resultado do último abastecimento pelo painel (posto identificado ou o motivo de não ter achado). */
    @Volatile private var avisoAbastecimento = ""
    /** Posto achado a pedido do multimídia (coordenadas e endereço), para mostrar antes de registrar. */
    @Volatile private var postoAchado: JSONObject? = null

    /** Acha o posto pelo GPS do celular e guarda para o multimídia mostrar. */
    private fun localizarPosto(app: Application) {
        scope.launch(Dispatchers.IO) {
            val fix = PlaceFinder.current(app, timeoutMs = 10_000)
            postoAchado = if (fix == null) {
                JSONObject().apply { put("ok", false); put("motivo", "O GPS do celular não respondeu. Confira a localização ligada.") }
            } else {
                val endereco = PlaceFinder.address(app, fix.latitude, fix.longitude) ?: ""
                JSONObject().apply {
                    put("ok", true)
                    put("lat", fix.latitude)
                    put("lon", fix.longitude)
                    put("endereco", endereco.ifBlank { "Endereço não encontrado" })
                }
            }
        }
    }
    /** Mapa no painel: posição do celular, destino e rota (OpenStreetMap no multimídia). */
    @Volatile private var meuLugar: Pair<Double, Double>? = null
    @Volatile private var meuLugarMs = 0L
    @Volatile private var destino: JSONObject? = null
    @Volatile private var rota: JSONArray? = null

    /** Marca o destino (geocodificado pelo celular) e busca a rota a partir da posição atual. */
    fun marcarDestino(app: Application, nome: String) {
        scope.launch(Dispatchers.IO) {
            val achado = try {
                Geocoder(app, Locale("pt", "BR")).getFromLocationName(nome, 1)?.firstOrNull()
            } catch (_: Exception) { null }
            if (achado == null) {
                destino = null
                rota = null
                enviarFala("Não achei o endereço $nome no mapa.")
                return@launch
            }
            destino = JSONObject().apply {
                put("nome", nome)
                put("lat", achado.latitude)
                put("lon", achado.longitude)
            }
            rota = null
            meuLugar?.let { rota = buscarRota(it, achado.latitude to achado.longitude) }
        }
    }

    fun limparMapa() {
        destino = null
        rota = null
    }

    /** Rota de carro entre dois pontos (OSRM), reduzida para o desenho no multimídia. */
    private fun buscarRota(a: Pair<Double, Double>, b: Pair<Double, Double>): JSONArray? = try {
        val c = URL("https://router.project-osrm.org/route/v1/driving/${a.second},${a.first};${b.second},${b.first}?overview=full&geometries=geojson")
            .openConnection() as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 5000
        val txt = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        c.disconnect()
        val coords = JSONObject(txt).getJSONArray("routes").getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates")
        val passo = maxOf(1, coords.length() / 200)
        JSONArray().apply {
            var i = 0
            while (i < coords.length()) {
                val p = coords.getJSONArray(i)
                put(JSONArray().put(p.getDouble(1)).put(p.getDouble(0)))
                i += passo
            }
        }
    } catch (_: Exception) {
        null
    }

    /** Posição do celular para o mapa, atualizada a cada 15 s (se a localização estiver liberada). */
    private fun atualizarLugar(app: Application) {
        val agora = System.currentTimeMillis()
        if (agora - meuLugarMs < 15_000) return
        meuLugarMs = agora
        scope.launch(Dispatchers.IO) {
            PlaceFinder.current(app, timeoutMs = 3_000)?.let { meuLugar = it.latitude to it.longitude }
        }
    }

    private fun mapaJson(): JSONObject = JSONObject().apply {
        val eu = meuLugar
        if (eu != null) put("eu", JSONArray().put(eu.first).put(eu.second)) else put("eu", JSONObject.NULL)
        put("destino", destino ?: JSONObject.NULL)
        put("rota", rota ?: JSONObject.NULL)
    }

    /** Pedido de voz do abastecimento: guarda para o painel confirmar (não abre tela no celular). */
    fun pedirAbastecimento(r: VoiceRefuel) {
        val preco = r.pricePerLiter
        val litros = r.liters ?: if (r.amount != null && preco != null && preco > 0) RefuelMath.litersFromAmount(r.amount, preco) else null
        if (preco == null || litros == null || litros <= 0) {
            enviarFala("Diga o valor e o preço do litro, por exemplo: abasteci cem reais a seis e onze.")
            return
        }
        pendente = JSONObject().apply {
            put("litros", Math.round(litros * 100) / 100.0)
            put("preco", Math.round(preco * 100) / 100.0)
            put("cheio", r.full ?: true)
            put("etanol", r.ethanol ?: false)
        }
        pendenteAteMs = System.currentTimeMillis() + 120_000
        pendenteId++
    }

    fun cancelarPendente() {
        pendente = null
    }

    /** Vale enquanto o pedido de voz veio do multimídia (até 60 s depois do botão). */
    fun vozNoPainel(): Boolean = System.currentTimeMillis() < vozPainelAte

    /** Resposta de voz que o multimídia deve falar (a próxima leitura do painel a entrega). */
    fun enviarFala(texto: String) {
        falaTexto = texto
        falaId++
    }

    /**
     * Envia os números para o multimídia. Usa o endereço achado pela busca, ou o digitado em
     * Ajustes. Se falhar várias vezes, procura o multimídia de novo na rede do celular.
     */
    fun maybeSend(app: Application, manual: String, ui: UiState) {
        // O multimídia só recebe: se mandasse os próprios números (o motor dele também roda), o painel piscava
        // entre os dados do celular e os dele, com o trajeto antigo.
        if (Features.mediaControl) return
        val now = System.currentTimeMillis()
        if (now - lastSentMs < 1000) return
        lastSentMs = now
        appCtx = app
        val target = discovered ?: normalize(manual)
        if (target == null) {
            scheduleScan()
            return
        }
        atualizarLugar(app)
        val body = toJson(app, ui).toString().toByteArray(Charsets.UTF_8)
        pool.execute { post(app, target, body) }
        val np = if (Features.mediaControl) MediaWatcher.get(app).now.value else null
        val art = np?.art
        val chave = np?.let { chaveDaMusica(it) }
        if (art != null && chave != null && chave != capaSent && capaSending.compareAndSet(false, true)) {
            pool.execute {
                try {
                    if (postCapa(target, art)) capaSent = chave
                } finally {
                    capaSending.set(false)
                }
            }
        }
    }

    /** "10.12.38.252" ou "10.12.38.252:8080" viram "10.12.38.252:8080"; vazio ou inválido vira null. */
    fun normalize(address: String): String? = PainelHttpRules.normalizePainelAddress(address, PORT)

    private fun scheduleScan() {
        val now = System.currentTimeMillis()
        if (now - lastScanMs < 10_000 || !scanning.compareAndSet(false, true)) return
        lastScanMs = now
        scanner.execute {
            try {
                val achado = findPainel()
                discoveredNet = achado?.second
                discovered = achado?.first
            } finally {
                scanning.set(false)
            }
        }
    }

    /** Abre a conexão pela rede indicada (Wi-Fi do Android Auto) ou, sem ela, pela rede padrão. */
    private fun abrir(url: String, net: Network?): HttpURLConnection =
        (net?.openConnection(URL(url)) ?: URL(url).openConnection()) as HttpURLConnection

    /** Redes Wi-Fi do celular (inclusive sem internet, como a do Android Auto sem fio), com as sub-redes e o roteador. */
    private fun wifiNetworks(): List<Triple<Network, List<String>, String?>> = try {
        val cm = appCtx?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        @Suppress("DEPRECATION")
        cm?.allNetworks.orEmpty().mapNotNull { n ->
            val caps = cm?.getNetworkCapabilities(n) ?: return@mapNotNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return@mapNotNull null
            val lp = cm.getLinkProperties(n) ?: return@mapNotNull null
            val bases = lp.linkAddresses.mapNotNull { la -> (la.address as? Inet4Address)?.hostAddress?.substringBeforeLast('.') }.distinct()
            val gw = lp.routes.mapNotNull { r -> (r.gateway as? Inet4Address)?.hostAddress }.firstOrNull { it != "0.0.0.0" }
            if (bases.isEmpty()) null else Triple(n, bases, gw)
        }
    } catch (_: Exception) { emptyList() }

    /**
     * Procura o /ping do multimídia em todas as redes do celular, com 32 conexões ao mesmo tempo:
     * 1) cada rede Wi-Fi, abrindo a conexão por ela (o Wi-Fi do Android Auto sem fio não tem internet e o Android
     *    não o usa sozinho); o roteador primeiro, porque nesse caso o multimídia costuma ser o próprio roteador;
     * 2) as redes de sempre pela rota padrão (hotspot do celular).
     */
    private fun findPainel(): Pair<String, Network?>? {
        val wifis = wifiNetworks()
        val redes = wifis.joinToString("; ") { (_, b, gw) -> "Wi-Fi ${b.joinToString(",") { "$it.x" }}${gw?.let { " (roteador $it)" } ?: ""}" }
            .ifBlank { "nenhuma rede Wi-Fi visível para o app" }
        val outras = localSubnets().joinToString(",") { "$it.x" }.ifBlank { "nenhuma" }
        diag = "${hora()} procurando. $redes. Outras redes: $outras."
        // Atalho: o roteador do Wi-Fi do Android Auto costuma ser o próprio multimídia.
        for ((net, _, gw) in wifis) {
            if (gw != null && isPainel(gw, net)) {
                diag = "${hora()} achado em $gw pelo Wi-Fi (roteador). $redes."
                return "$gw:$PORT" to net
            }
        }
        val found = AtomicReference<Pair<String, Network?>?>(null)
        val probes = Executors.newFixedThreadPool(32)
        val futures = ArrayList<Future<*>>()
        fun varrer(base: String, net: Network?) {
            for (h in 1..254) {
                val ip = "$base.$h"
                futures.add(probes.submit {
                    if (found.get() == null && isPainel(ip, net)) found.compareAndSet(null, "$ip:$PORT" to net)
                })
            }
        }
        val jaVarridas = HashSet<String>()
        for ((net, bases, _) in wifis) for (b in bases) { varrer(b, net); jaVarridas += b }
        for (base in localSubnets()) if (base !in jaVarridas) varrer(base, null)
        futures.forEach { try { it.get() } catch (_: Exception) { } }
        probes.shutdownNow()
        val r = found.get()
        diag = if (r != null) "${hora()} achado em ${r.first}${if (r.second != null) " pelo Wi-Fi" else " pela rede padrão (hotspot)"}. $redes. Outras redes: $outras."
        else "${hora()} não achou o multimídia. $redes. Outras redes: $outras."
        return r
    }

    private fun isPainel(ip: String, net: Network? = null): Boolean = try {
        val c = abrir("http://$ip:$PORT/ping", net)
        c.connectTimeout = 400
        c.readTimeout = 600
        val ok = c.responseCode == 200 &&
            c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.trim() == "monitor2008"
        c.disconnect()
        ok
    } catch (_: Exception) {
        false
    }

    /** Redes IPv4 do celular, sem o 4G (a busca não varre a operadora). Ex.: "192.168.43". */
    private fun localSubnets(): List<String> = try {
        Collections.list(NetworkInterface.getNetworkInterfaces())
            .filter { it.isUp && !it.isLoopback && !isCellular(it.name) }
            .flatMap { Collections.list(it.inetAddresses) }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress }
            .mapNotNull { it.hostAddress?.substringBeforeLast('.') }
            .distinct()
    } catch (_: Exception) {
        emptyList()
    }

    private fun isCellular(name: String): Boolean =
        listOf("rmnet", "ccmni", "v4-", "tun", "dummy").any { name.startsWith(it) }

    private fun chaveDaMusica(n: NowPlaying): String = "${n.pkg}|${n.title}|${n.artist}"

    /** Capa reduzida (300 px, JPEG) para o painel. Devolve true se o multimídia recebeu. */
    private fun postCapa(target: String, art: Bitmap): Boolean = try {
        val pequena = Bitmap.createScaledBitmap(art, 300, 300, true)
        val out = ByteArrayOutputStream()
        pequena.compress(Bitmap.CompressFormat.JPEG, 80, out)
        val bytes = out.toByteArray()
        val c = abrir("http://$target/capa", discoveredNet)
        c.requestMethod = "POST"
        c.connectTimeout = 1500
        c.readTimeout = 1500
        c.doOutput = true
        c.setFixedLengthStreamingMode(bytes.size)
        c.setRequestProperty("Content-Type", "image/jpeg")
        c.outputStream.use { it.write(bytes) }
        val ok = c.responseCode == 204
        c.disconnect()
        ok
    } catch (_: Exception) {
        false
    }

    /** Nome que a pessoa deu ao celular (Configurações) ou, sem ele, o modelo. */
    private fun nomeDoCelular(app: Application): String = try {
        (android.provider.Settings.Global.getString(app.contentResolver, "device_name")?.takeIf { it.isNotBlank() }
            ?: android.os.Build.MODEL).trim().take(30)
    } catch (_: Exception) { android.os.Build.MODEL }

    fun toJson(app: Application, ui: UiState): JSONObject {
        val s = ui.sample
        return JSONObject().apply {
            put("ok", ui.conn.state == ConnState.CONNECTED)
            put("conexao", ui.conn.message)
            put("instancia", Store(app).instanceId)
            // Quem está conectado: o painel mostra "Adilson conectado ao Peugeot 2008 · celular".
            put("usuario", try { Conta.nome() ?: "" } catch (_: Exception) { "" })
            put("celular", nomeDoCelular(app))
            put("carro", br.com.monitor2008.domain.Vehicles.nameOf(Store(app).carKey))
            put("carroAviso", Store(app).vehicleNotice.isNotBlank()) // o app não tem certeza de qual é o carro
            put("bateriaSituacoes", JSONArray().apply {
                ui.batteryStats.forEach { st ->
                    put(JSONObject().put("situacao", st.label).put("n", st.count)
                        .put("media", r2(st.avgV)).put("min", r2(st.minV)).put("max", r2(st.maxV)))
                }
            })
            put("rpm", num(s?.rpm))
            put("speed", num(s?.speedKmh))
            put("coolant", num(s?.coolantC))
            put("battery", num(s?.batteryV))
            put("kmL", num(ui.kmPerL))
            put("lph", num(ui.litersPerHour))
            put("parado", !ui.moving)
            put("tripAvgKmL", num(ui.tripAvgKmPerL))
            put("tripAvgL100", num(ui.tripAvgL100))
            put("tripAvgMovKmL", num(ui.tripAvgKmPerLMoving))
            put("trajetos", trajetosJson(app))
            // Versão deste app: o painel avisa se o celular e o multimídia estão em versões diferentes.
            put("versao", Updater.get(app).installedCode)
            // Combustível estimado no tanque: só uma estimativa, a partir do último abastecimento cheio.
            put("tanque", JSONObject().apply {
                put("capacidade", ui.tankCapacityL)
                put("litros", num(ui.tankEstimateL))
                put("percentual", ui.tankEstimateL?.let { br.com.monitor2008.domain.FuelTank.percent(it, ui.tankCapacityL) } ?: JSONObject.NULL)
                put("autonomiaKm", num(ui.rangeKm))
                put("alerta", br.com.monitor2008.domain.FuelTank.reserveAlert(ui.tankEstimateL, ui.tankCapacityL, ui.rangeKm)?.text ?: JSONObject.NULL)
                put("historico", historicoTanque(app))
            })
            put("tripKm", num(ui.tripKm))
            put("tripMin", ui.tripMinutes)
            // Tempo real extra: carga, pressão no coletor, ar de admissão e borboleta (só o que o carro responde).
            put("carga", num(s?.loadPct))
            put("pressaoKpa", num(s?.mapKpa))
            put("arAdmissao", num(s?.intakeC))
            put("borboleta", num(s?.throttlePct))
            put("midia", midia(app))
            put("saude", saude(ui))
            put("postos", postos(ui))
            put("manutencao", manutencao(app, ui))
            put("consumo", consumo(ui))
            put("diagnostico", diagnostico(app, ui))
            put("falaId", falaId)
            put("pendente", if (pendente != null && System.currentTimeMillis() < pendenteAteMs) pendente!! else JSONObject.NULL)
            put("pendenteId", pendenteId)
            put("aviso", avisoAbastecimento)
            put("mapa", mapaJson())
            put("posto", postoAchado ?: JSONObject.NULL)
            put("fala", falaTexto)
            put("ajustes", JSONObject().apply {
                val st = Store(app)
                put("sol", st.highContrast)
                put("direcao", st.driveMode)
                put("combustivel", when {
                    st.ethanolFraction >= 0.9 -> "ETANOL"
                    st.ethanolFraction >= 0.31 -> "E32"
                    else -> "E30"
                })
                put("calibracao", Math.round(st.calibration * 100) / 100.0)
                put("preco", Math.round(st.fuelPrice * 100) / 100.0)
                put("eficiencia", Math.round(st.volumetricEfficiency * 100) / 100.0)
                put("carro", st.vehicleId)
                put("capacidadeTanque", ui.tankCapacityL)
                put("conta", JSONObject().apply {
                    put("email", Conta.email() ?: "")
                    put("carro", br.com.monitor2008.domain.Vehicles.nameOf(st.vehicleId))
                })
                put("carros", JSONArray().apply {
                    br.com.monitor2008.domain.Vehicles.all.forEach { v -> put(JSONObject().put("id", v.id).put("nome", v.name)) }
                })
            })
        }
    }

    /** Indicadores da Saúde (só leitura no multimídia). */
    private fun saude(ui: UiState): JSONArray = JSONArray().apply {
        ui.health.forEach { h ->
            put(JSONObject().apply {
                put("titulo", h.title)
                put("status", h.status.name)
                put("valor", h.value)
                put("conselho", h.advice)
                put("unidade", h.unit)
                // Gráfico: um ponto por viagem (null = sem dado naquela viagem).
                put("serie", JSONArray().apply { h.series.forEach { put(it?.let { v -> r2(v) } ?: JSONObject.NULL) } })
                put("linhas", JSONArray().apply {
                    h.lines.forEach { l -> put(JSONObject().apply { put("valor", r2(l.value)); put("alerta", l.alert) }) }
                })
                put("abastecimento", h.refuelIndex ?: JSONObject.NULL)
                put("antes", h.beforeRefuel?.let { r2(it) } ?: JSONObject.NULL)
                put("depois", h.afterRefuel?.let { r2(it) } ?: JSONObject.NULL)
                put("viagensDepois", h.tripsAfterRefuel)
            })
        }
    }

    private fun r1(d: Double): Double = Math.round(d * 10) / 10.0
    private fun r2(d: Double): Double = Math.round(d * 100) / 100.0

    /** Diagnóstico: conexão, falhas (só leitura), e o registro do adaptador para conferir. */
    private fun diagnostico(app: Application, ui: UiState): JSONObject = JSONObject().apply {
        put("estado", ui.conn.state.name)
        put("mensagem", ui.conn.message)
        put("protocolo", ui.conn.protocol)
        put("carro", br.com.monitor2008.domain.Vehicles.nameOf(Store(app).carKey))
        put("simulado", ui.simulated)
        put("falhasLidas", ui.dtcs != null)
        put("falhas", JSONArray().apply {
            (ui.dtcs ?: emptyList()).forEach { c ->
                put(JSONObject().apply {
                    put("codigo", c)
                    put("descricao", DtcInfo.describe(c))
                    put("dica", DtcInfo.hint(c) ?: "")
                })
            }
        })
        put("pendentes", JSONArray(ui.pendingDtcs ?: emptyList<String>()))
        put("registro", JSONArray(MonitorEngine.get(app).diagnosticLog().takeLast(60)))
    }

    @Volatile private var historicoCache: Pair<String, JSONArray>? = null

    /** Pontos [hora, litros, tipo] do nível estimado do tanque, no máximo 150 (refaz só quando o histórico muda). */
    private fun historicoTanque(app: Application): JSONArray {
        val st = Store(app)
        val raw = st.tankHistoryJson()
        historicoCache?.takeIf { it.first == raw }?.let { return it.second }
        val arr = JSONArray()
        br.com.monitor2008.domain.TankHistory.downsample(st.tankHistory(), 150).forEach {
            arr.put(JSONArray().put(it.timeMs).put(r1(it.liters)).put(it.kind))
        }
        historicoCache = raw to arr
        return arr
    }

    @Volatile private var trajetosCache: Pair<String, JSONObject>? = null

    /** Soma dos trajetos guardados e os 10 últimos, para a tela Consumo (refaz só quando o arquivo muda). */
    private fun trajetosJson(app: Application): JSONObject {
        val st = Store(app)
        val raw = st.tripArchiveJson()
        trajetosCache?.takeIf { it.first == raw }?.let { return it.second }
        val lista = st.tripArchive()
        val t = br.com.monitor2008.domain.TripArchive.totals(lista)
        val json = JSONObject().apply {
            put("total", JSONObject().apply {
                put("quantidade", t.count)
                put("km", r1(t.distanceKm))
                put("litros", r1(t.liters))
                put("custo", r2(t.cost))
                put("mediaKmL", num(t.avgKmPerL))
                put("mediaMovKmL", num(t.avgKmPerLMoving))
            })
            put("lista", JSONArray().apply {
                lista.takeLast(10).reversed().forEach { r ->
                    put(JSONObject().apply {
                        put("fim", r.endMs)
                        put("km", r1(r.distanceKm))
                        put("litros", r1(r.liters))
                        put("kmL", num(r.avgKmPerL))
                        put("custo", r2(r.cost))
                    })
                }
            })
        }
        trajetosCache = raw to json
        return json
    }

    /** Dados da tela Consumo: gráficos, viagem e últimos abastecimentos (só leitura no multimídia). */
    private fun consumo(ui: UiState): JSONObject = JSONObject().apply {
        put("historico", JSONArray().apply { ui.history.takeLast(120).forEach { put(r2(it)) } })
        put("velocidades", JSONArray().apply { ui.speedHistory.takeLast(240).forEach { put(r1(it)) } })
        put("custo", r2(ui.tripLiters * ui.fuelPrice))
        put("litrosViagem", r2(ui.tripLiters))
        put("velMedia", r1(ui.tripAvgSpeed))
        put("abastecimentos", JSONArray().apply {
            ui.refuels.take(30).forEach { r ->
                put(JSONObject().apply {
                    put("id", r.timeMs)
                    put("dia", r.epochDay)
                    put("litros", r2(r.liters))
                    put("preco", r2(r.pricePerLiter))
                    put("cheio", r.full)
                    put("etanol", r.ethanol)
                    put("kmL", num(r.realKmPerL))
                    val st = ui.stations.firstOrNull { it.id == r.stationId }
                    put("posto", st?.name ?: "")
                    put("endereco", st?.address ?: "")
                })
            }
        })
    }

    /** Itens de manutenção com o estado de cada um (só leitura no multimídia; marcar como feito é comando). */
    private fun manutencao(app: Application, ui: UiState): JSONArray = JSONArray().apply {
        // A troca de óleo é guardada à parte das outras (tem plano e botão próprios), então entra aqui na frente.
        val meses = Store(app).oilIntervalMonths
        put(JSONObject().apply {
            put("id", "oleo")
            put("nome", "Óleo do motor e filtro")
            put("porque", "Intervalo usado: ${ui.oilIntervalKm} km ou $meses meses, o que vier primeiro. Confirme no manual.")
            put("feito", ui.oilConfigured)
            put("estado", if (ui.oilConfigured) ui.oil?.state?.name ?: JSONObject.NULL else JSONObject.NULL)
            put("kmRestante", if (ui.oilConfigured) num(ui.oil?.kmLeft) else JSONObject.NULL)
            put("diasRestantes", if (ui.oilConfigured) ui.oil?.daysLeft ?: JSONObject.NULL else JSONObject.NULL)
            put("intervaloKm", ui.oilIntervalKm)
            put("intervaloMeses", meses)
        })
        ui.maint.forEach { row ->
            put(JSONObject().apply {
                put("id", row.item.id)
                put("nome", row.item.name)
                put("porque", row.item.why)
                put("feito", row.status != null)
                put("estado", row.status?.state?.name ?: JSONObject.NULL)
                put("kmRestante", num(row.status?.kmLeft))
                put("diasRestantes", row.status?.daysLeft ?: JSONObject.NULL)
                put("intervaloKm", row.item.intervalKm ?: JSONObject.NULL)
                put("intervaloMeses", row.item.intervalMonths ?: JSONObject.NULL)
            })
        }
    }

    /** Postos com nota de qualidade, os bons e mais perto primeiro (só leitura no multimídia). */
    private fun postos(ui: UiState): JSONArray = JSONArray().apply {
        ui.stationRatings.forEach { r ->
            put(JSONObject().apply {
                put("nome", r.station.name)
                put("endereco", r.station.address)
                put("nota", r.grade.name)
                put("tanques", r.tanks)
                put("visitas", r.visits)
                put("preco", num(r.lastPrice))
                put("distanciaKm", num(r.distanceKm))
                put("resumo", r.summary)
            })
        }
    }

    /** O que está tocando: música (se o app tem acesso às notificações) e rádio pela internet. */
    private fun midia(app: Application): JSONObject {
        val musica: Any = if (Features.mediaControl) {
            MediaWatcher.get(app).now.value?.let { n ->
                JSONObject().apply {
                    put("app", n.app)
                    put("titulo", n.title ?: "")
                    put("artista", n.artist ?: "")
                    put("tocando", n.playing)
                    put("posMs", n.positionNow())
                    put("durMs", n.durationMs)
                    put("chave", chaveDaMusica(n))
                    put("capa", n.art != null)
                }
            } ?: JSONObject.NULL
        } else JSONObject.NULL
        val rs = RadioPlayer.get(app).state.value
        val st = rs.station
        val radio: Any = if (st != null) {
            JSONObject().apply {
                put("nome", st.name)
                put("titulo", rs.streamTitle ?: "")
                put("tocando", rs.playing)
            }
        } else JSONObject.NULL
        return JSONObject().apply {
            put("musica", musica)
            put("radio", radio)
            // Sem acesso às notificações (APK do celular), o app não vê nem controla a música.
            put("musicaDisponivel", Features.mediaControl)
        }
    }

    private fun num(d: Double?): Any = if (d != null && d.isFinite()) d else JSONObject.NULL

    private const val PORT = 8080

    private fun post(app: Application, target: String, body: ByteArray) {
        try {
            val c = abrir("http://$target/estado", discoveredNet)
            c.requestMethod = "POST"
            c.connectTimeout = 1500
            c.readTimeout = 1500
            c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body) }
            failCount.set(0)
            diag = "${hora()} enviando para $target${if (discoveredNet != null) " pelo Wi-Fi" else ""} (ok)."
            if (c.responseCode == 200) {
                val txt = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val resposta = JSONObject(txt)
                // O multimídia diz qual é o carro dele (escolha fixa): o celular adota e aprende o chassi e o adaptador.
                resposta.optString("carro", "").takeIf { it.isNotBlank() }?.let { id -> main.post { MonitorEngine.get(app).carFromPainel(id) } }
                // O multimídia lê o adaptador (Ajustes do painel > Quem lê o adaptador): este celular solta o adaptador.
                if (resposta.optString("leitor") == "multimidia") {
                    main.post { MonitorEngine.get(app).painelReads() }
                    try { sincronizarComPainel(app, target, resposta) } catch (_: Exception) { }
                } else if (Store(app).multimidiaLe) {
                    main.post { MonitorEngine.get(app).painelSaysPhone() }
                }
                val arr = resposta.optJSONArray("comandos")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val cmd = arr.optJSONObject(i) ?: continue
                        main.post { execute(app, cmd) }
                    }
                }
            }
            c.disconnect()
        } catch (e: Exception) {
            diag = "${hora()} falhou o envio para $target: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            // Multimídia desligado ou fora da rede: depois de 3 falhas, procura de novo.
            if (failCount.incrementAndGet() >= 3) {
                failCount.set(0)
                discovered = null
                discoveredNet = null
                scheduleScan()
            }
        }
    }

    /**
     * Abastecimento pelo painel: mesmo caminho da tela do celular (registerRefuel), que já não
     * registra com o carro andando. Sem posto (o GPS fica no celular): o posto entra depois.
     */
    private fun abastecer(app: Application, o: JSONObject) {
        pendente = null
        val preco = o.optDouble("preco", Double.NaN)
        if (!preco.isFinite() || preco <= 0) return
        val litros: Double? = if (o.has("litros")) {
            o.optDouble("litros", Double.NaN).takeIf { it.isFinite() && it > 0 }
        } else {
            o.optDouble("valor", Double.NaN).takeIf { it.isFinite() && it > 0 }
                ?.let { RefuelMath.litersFromAmount(it, preco) }
        }
        if (litros == null) return
        val cheio = o.optBoolean("cheio", true)
        val etanol = o.optBoolean("etanol", false)
        // Posto pelo GPS do celular (como na tela de abastecimento). Sem GPS, registra sem posto.
        // Posto que o multimídia mostrou (coordenadas enviadas no comando): não procura de novo.
        val nomePosto = o.optString("posto", "").trim().take(80)
        if (o.has("lat") && o.has("lon")) {
            val place = StationDraft(o.getDouble("lat"), o.getDouble("lon"), nomePosto, o.optString("endereco", ""))
            MonitorEngine.get(app).registerRefuel(litros, preco, cheio, etanol, place)
            avisarAbastecimento(litros, preco, "posto: " + nomePosto.ifBlank { o.optString("endereco", "").ifBlank { "sem endereço" } })
            return
        }
        if (nomePosto.isNotEmpty()) {
            // Posto digitado à mão (o GPS não achou): registra com o nome, sem coordenadas.
            MonitorEngine.get(app).registerRefuel(
                litros, preco, cheio, etanol,
                manualStation = nomePosto to o.optString("endereco", "").trim().take(120),
            )
            avisarAbastecimento(litros, preco, "posto: $nomePosto")
            return
        }
        scope.launch {
            val fix = PlaceFinder.current(app, timeoutMs = 10_000)
            val endereco = fix?.let { PlaceFinder.address(app, it.latitude, it.longitude) ?: "" }
            val place = fix?.let { StationDraft(it.latitude, it.longitude, "", endereco ?: "") }
            MonitorEngine.get(app).registerRefuel(litros, preco, cheio, etanol, place)
            val quanto = String.format(java.util.Locale("pt", "BR"), "%.2f", litros)
            val valor = String.format(java.util.Locale("pt", "BR"), "%.2f", preco)
            val posto = when {
                fix == null -> "posto não identificado: o GPS do celular não respondeu (confira a localização do celular)"
                endereco.isNullOrBlank() -> "posto: localização achada, mas sem endereço"
                else -> "posto: $endereco"
            }
            avisoAbastecimento = "${horaAgora()} · Registrado: $quanto L a R$ $valor · $posto"
        }
    }

    private fun horaAgora(): String = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale("pt", "BR")).format(java.util.Date())

    /** Confirmação para o painel; a hora faz cada aviso ser diferente do anterior. */
    private fun avisarAbastecimento(litros: Double, preco: Double, posto: String) {
        val quanto = String.format(java.util.Locale("pt", "BR"), "%.2f", litros)
        val valor = String.format(java.util.Locale("pt", "BR"), "%.2f", preco)
        avisoAbastecimento = "${horaAgora()} · Registrado: $quanto L a R$ $valor · $posto"
    }

    /** Marca um item de manutenção como feito hoje (o celular recusa com o carro andando). */
    private fun feitoManutencao(app: Application, id: String) {
        if (id == "oleo") { MonitorEngine.get(app).registerOilChange(); return }
        if (MaintCatalog.items.none { it.id == id }) return
        MonitorEngine.get(app).registerMaintDone(id)
    }

    /** Busca de música ou cantor no app que está tocando (ou no app de música padrão). */
    /** Último resultado da busca de música (número, texto): o painel mostra o texto quando o número muda. */
    @Volatile var avisoMusica: Pair<Int, String> = 0 to ""
    private fun avisarMusica(texto: String) { avisoMusica = (avisoMusica.first + 1) to texto }

    /**
     * Busca e toca no app de música ESCOLHIDO em Ajustes (e só se não houver escolha, no que já toca).
     * Ordem: sessão de mídia do app; pedido de busca ao app; abrir o app para buscar à mão. O resultado
     * volta para o painel em [avisoMusica], porque antes o botão não mostrava nada.
     */
    private fun buscar(app: Application, texto: String) {
        val q = texto.trim().take(100)
        if (q.isEmpty()) return
        val media = MediaWatcher.get(app)
        media.start() // confere de novo o acesso às notificações (o dono pode ter acabado de ativar)
        val launcher = AppLauncher(app)
        val pkg = launcher.musicFor(null) ?: media.now.value?.pkg
        if (pkg == null) {
            avisarMusica("Nenhum app de música instalado neste multimídia.")
            return
        }
        val nome = launcher.label(pkg)
        // 1) Pedido de busca direto ao app (abre e toca): é o que o Spotify e outros aceitam de fato.
        //    O pedido pela sessão de mídia é aceito mas muitas vezes ignorado, então fica como segunda chance.
        val erro = launcher.playFromSearch(pkg, q, null)
        if (erro == null) {
            // O app abre na frente para aceitar a busca. Com a miniatura liberada, o Monitor fica por cima dele
            // com os números do carro e um toque volta ao painel; sem ela, o painel volta quando o app toca.
            val miniatura = FloatingPanel.available(app)
            if (miniatura) {
                FloatingPanel.show(app, PainelServerActivity::class.java)
                avisarMusica("Pedi ao $nome para tocar \"$q\". Toque na miniatura do Monitor para voltar ao painel.")
            } else {
                avisarMusica("Pedi ao $nome para tocar \"$q\"… Para ver o Monitor em miniatura sobre o app, libere \"sobrepor a outros apps\" em Ajustes > Mapa e música.")
                voltarAoPainel(app, media, pkg, nome)
            }
            return
        }
        if (media.playFromSearchQuietly(pkg, q)) {
            avisarMusica("Pedi ao $nome para tocar \"$q\"…")
            conferirTocando(media, pkg, nome)
            return
        }
        // 2) O app não aceitou a busca: abre o app para o dono procurar por lá.
        val aberto = launcher.openApp(pkg, null)
        if (aberto == null && FloatingPanel.available(app)) FloatingPanel.show(app, PainelServerActivity::class.java)
        avisarMusica(if (aberto == null) "$erro Abri o $nome para você buscar por lá. Toque na miniatura do Monitor para voltar." else "$erro $aberto")
    }

    /**
     * Depois de pedir a busca ao app de música (que abre na frente), espera ele tocar e traz o painel de
     * volta. Confere a cada 0,5 s por até 10 s: se não tocar, deixa o app na frente para o dono resolver
     * (login, permissão) em vez de esconder o problema.
     */
    private fun voltarAoPainel(app: Application, media: MediaWatcher, pkg: String, nome: String) {
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        var tentativas = 0
        val volta = object : Runnable {
            override fun run() {
                tentativas++
                val n = media.now.value
                if (!media.allowed.value) {
                    // Sem o acesso às notificações o painel não vê o que toca: volta depois de uns segundos
                    // e avisa o que fazer, em vez de ficar esperando para sempre.
                    if (tentativas >= 6) {
                        try {
                            app.startActivity(
                                android.content.Intent(app, PainelServerActivity::class.java)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                            )
                        } catch (_: Exception) { }
                        avisarMusica("Falta o acesso às notificações: sem ele o painel não vê nem controla a música. Toque em Ativar na aba Mídias.")
                    } else h.postDelayed(this, 500L)
                } else if (n != null && n.pkg == pkg && n.playing) {
                    try {
                        app.startActivity(
                            android.content.Intent(app, PainelServerActivity::class.java)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                        )
                    } catch (_: Exception) {
                        // O Android pode recusar trazer o painel de volta; a música segue tocando.
                    }
                    avisarMusica("Tocando no $nome: ${n.title ?: "música"}.")
                } else if (tentativas < 20) {
                    h.postDelayed(this, 500L)
                } else {
                    avisarMusica("O $nome recebeu a busca, mas ainda não começou a tocar. Toque em play no app.")
                }
            }
        }
        h.postDelayed(volta, 1_500L)
    }

    /** 6 s depois do pedido, diz na tela se o app começou a tocar (para o dono saber onde parou). */
    private fun conferirTocando(media: MediaWatcher, pkg: String, nome: String) {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val n = media.now.value
            avisarMusica(
                if (n != null && n.pkg == pkg && n.playing) "Tocando no $nome: ${n.title ?: "música"}."
                else "O $nome recebeu a busca, mas ainda não começou a tocar. Toque em play no app.",
            )
        }, 6_000L)
    }

    /** Comandos vindos dos botões do painel. Música só com o acesso às notificações (multimídia). */
    /** Rádios que o multimídia mostra na aba Mídias (favoritas e mais ouvidas), lidas da internet. */
    @Volatile var radiosMultimidia: List<br.com.monitor2008.domain.RadioStation> = emptyList()

    /** Música e rádio: executa no aparelho onde o botão foi tocado (multimídia ou celular). */
    fun executarMidia(app: Application, acao: String, texto: String = ""): Boolean {
        when (acao) {
            "musica.retomar" -> SessionResume.playLast(app)
            "radio.tocar" -> radiosMultimidia.firstOrNull { it.id == texto }?.let { RadioPlayer.get(app).play(it) }
            "musica.playpause" -> if (Features.mediaControl) MediaWatcher.get(app).playPause() else return false
            "musica.next" -> if (Features.mediaControl) MediaWatcher.get(app).next() else return false
            "musica.prev" -> if (Features.mediaControl) MediaWatcher.get(app).previous() else return false
            "musica.buscar" -> if (Features.mediaControl) buscar(app, texto) else return false
            "radio.playpause" -> RadioPlayer.get(app).let { r -> if (r.state.value.playing) r.pause() else r.resume() }
            "radio.next" -> RadioPlayer.get(app).step(true)
            "radio.prev" -> RadioPlayer.get(app).step(false)
            else -> return false
        }
        return true
    }

    private fun teclaDeMidia(app: Application, code: Int) {
        try {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        } catch (_: Exception) { }
    }

    @Volatile private var ultimaSyncPainelMs = 0L
    /** Resultado da última troca de dados com o multimídia (Diagnóstico). */
    @Volatile var syncPainel = ""

    /**
     * Multimídia lendo o carro: o celular é a ponte dos dados. Pelo Wi-Fi do carro (o multimídia pode estar sem
     * internet, como com o Android Auto sem fio), manda ao multimídia os abastecimentos, a manutenção, o tanque e o
     * trajeto que ele ainda não tem, e traz de volta o que o multimídia mudou (trajeto, tanque, abastecimento feito
     * no painel); daí a sincronização do celular leva para a nuvem. Vale o mais novo; os relógios dos dois aparelhos
     * são acertados pela hora que o multimídia manda ("agoraMs").
     */
    private fun sincronizarComPainel(app: Application, target: String, r: JSONObject) {
        val agora = System.currentTimeMillis()
        if (agora - ultimaSyncPainelMs < 10_000L) return
        ultimaSyncPainelMs = agora
        val st = Store(app)
        if (r.optString("carroDados") != st.carKey) {
            syncPainel = "${hora()} carro diferente (multimídia: ${r.optString("carroDados")}, celular: ${st.carKey}): nada trocado."
            return
        }
        val offset = r.optLong("agoraMs", agora) - agora // relógio do multimídia - relógio daqui
        val dadosLa = r.optLong("dadosMs", 0L)
        val vivoLa = r.optLong("vivoMs", 0L)
        val dadosLaAqui = if (dadosLa > 0) dadosLa - offset else 0L
        val vivoLaAqui = if (vivoLa > 0) vivoLa - offset else 0L
        val margem = 5_000L
        val temDados = st.carroTemDados()
        val enviar = JSONObject().put("carro", st.carKey)
        var envia = false
        if (temDados && (dadosLa == 0L || st.dadosMs > dadosLaAqui + margem)) {
            enviar.put("tudoMs", if (st.dadosMs > 0) st.dadosMs + offset else 1L)
            enviar.put("tudo", st.exportarCarro())
            enviar.put("saude", HealthStore(app, st.carKey).rawJson())
            envia = true
        }
        if (temDados && (vivoLa == 0L || st.vivoMs > vivoLaAqui + margem)) {
            enviar.put("vivo", JSONObject(st.vivoJson()).put("t", if (st.vivoMs > 0) st.vivoMs + offset else 1L))
            envia = true
        }
        val partes = mutableListOf<String>()
        if (envia) {
            val c = abrir("http://$target/sync", discoveredNet)
            val body = enviar.toString().toByteArray(Charsets.UTF_8)
            c.requestMethod = "POST"; c.connectTimeout = 3000; c.readTimeout = 5000; c.doOutput = true
            c.setFixedLengthStreamingMode(body.size)
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val ok = code == 200
            c.disconnect()
            partes += (if (enviar.has("tudo")) "dados" else "") + (if (enviar.has("vivo")) " trajeto/tanque" else "") +
                (if (ok) " enviados ao multimídia" else " NÃO enviados ($code)")
        }
        val puxarDados = dadosLa > 0 && dadosLaAqui > st.dadosMs + margem && !enviar.has("tudo")
        val puxarVivo = vivoLa > 0 && vivoLaAqui > st.vivoMs + margem && !enviar.has("vivo")
        if (puxarDados || puxarVivo) {
            val c = abrir("http://$target/sync?dados=${if (puxarDados) 1 else 0}", discoveredNet)
            c.connectTimeout = 3000; c.readTimeout = 5000
            val j = JSONObject(c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            c.disconnect()
            if (j.optString("carro") != st.carKey) return
            main.post {
                // Na linha principal: o motor também grava o trajeto; assim não há gravação no meio da troca.
                var dadosNovos = false
                if (puxarDados) j.optJSONObject("tudo")?.let { tudo ->
                    st.adotarTudo(tudo, j.optLong("tudoMs") - offset)
                    j.optString("saude", "").takeIf { it.isNotBlank() }?.let { HealthStore(app, st.carKey).substituirRaw(it) }
                    Nuvem.memorizarImpressao(app, st)
                    dadosNovos = true
                }
                if (puxarVivo) j.optJSONObject("vivo")?.let { v -> st.aplicarVivo(v.put("t", v.getLong("t") - offset)) }
                MonitorEngine.get(app).reloadLive()
                if (dadosNovos) Nuvem.mudou(app, st) // leva para a nuvem o que foi feito no painel
            }
            partes += (if (puxarDados) "dados" else "") + (if (puxarVivo) " trajeto/tanque" else "") + " trazidos do multimídia"
        }
        syncPainel = "${hora()} " + (partes.joinToString("; ").trim().ifBlank { "celular e multimídia em dia" })
    }

    /** Botão do painel executado no próprio multimídia, quando é ele que lê o carro (sem celular no meio). */
    fun executarComando(app: Application, cmd: JSONObject) = execute(app, cmd)

    private fun execute(app: Application, cmd: JSONObject) {
        if (executarMidia(app, cmd.optString("acao"), cmd.optString("texto"))) return
        when (cmd.optString("acao")) {
            "abastecer" -> abastecer(app, cmd)
            // Pedido do painel com o Android Auto: o celular aperta a tecla de mídia (vale para o Spotify, YouTube Music...
            // que estiver tocando aqui), sem precisar do acesso às notificações.
            "musica.playpause" -> if (Features.mediaControl) MediaWatcher.get(app).playPause() else teclaDeMidia(app, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "musica.next" -> if (Features.mediaControl) MediaWatcher.get(app).next() else teclaDeMidia(app, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
            "musica.prev" -> if (Features.mediaControl) MediaWatcher.get(app).previous() else teclaDeMidia(app, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "radio.playpause" -> RadioPlayer.get(app).let { r ->
                if (r.state.value.playing) r.pause() else r.resume()
            }
            "musica.buscar" -> if (Features.mediaControl) buscar(app, cmd.optString("texto"))
            "manutencao.feito" -> feitoManutencao(app, cmd.optString("id"))
            "diag.lerFalhas" -> MonitorEngine.get(app).readDtcs()
            "pendente.cancelar" -> cancelarPendente()
            "mapa.abrir" -> AppLauncher(app).openMap(null)?.let { enviarFala(it) }
            "mapa.rota" -> cmd.optString("texto").trim().takeIf { it.isNotEmpty() }?.let { q ->
                val endereco = VoiceCommands.placeFor(q, Store(app).places()) ?: q
                marcarDestino(app, endereco)
                AppLauncher(app).routeTo(endereco, null)?.let { enviarFala(it) }
            }
            "mapa.limpar" -> limparMapa()
            "posto.localizar" -> {
                postoAchado = null
                localizarPosto(app)
            }
            "voz.ouvir" -> {
                vozPainelAte = System.currentTimeMillis() + 60_000
                VoiceAssistant.get(app).listen(beepWhenReady = true)
            }
            "ajuste.sol" -> MonitorEngine.get(app).setHighContrast(cmd.optBoolean("valor", false))
            "ajuste.direcao" -> DriveModeSetting.values().firstOrNull { it.name == cmd.optString("valor") }
                ?.let { MonitorEngine.get(app).setDriveMode(it) }
            "ajuste.combustivel" -> {
                val st = Store(app)
                st.ethanolFraction = when (cmd.optString("valor")) { "ETANOL" -> 0.95; "E32" -> 0.32; else -> 0.30 }
            }
            "ajuste.calibracao" -> Store(app).let { st ->
                st.calibration = (st.calibration + (if (cmd.optInt("valor", 0) > 0) 0.05 else -0.05))
                    .coerceIn(br.com.monitor2008.domain.FuelCalc.MIN_FACTOR, br.com.monitor2008.domain.FuelCalc.MAX_FACTOR)
            }
            "ajuste.preco" -> Store(app).let { st ->
                st.fuelPrice = (st.fuelPrice + (if (cmd.optInt("valor", 0) > 0) 0.05 else -0.05)).coerceIn(1.0, 30.0)
            }
            "ajuste.eficiencia" -> Store(app).let { st ->
                st.volumetricEfficiency = (st.volumetricEfficiency + (if (cmd.optInt("valor", 0) > 0) 0.05 else -0.05)).coerceIn(0.4, 1.2)
            }
            "ajuste.carro" -> br.com.monitor2008.domain.Vehicles.byId(cmd.optString("valor"))?.let { MonitorEngine.get(app).setVehicle(it.id) }
            "radio.next" -> RadioPlayer.get(app).step(true)
            "radio.prev" -> RadioPlayer.get(app).step(false)
            "nuvem.sincronizar" -> Nuvem.sincronizar(app, Store(app)) { _, msg -> enviarFala(msg) }
            "ajuste.nivelTanque" -> MonitorEngine.get(app).setTankLevelPercent(cmd.optDouble("percentual", Double.NaN).takeIf { it.isFinite() } ?: return)
            "ajuste.tanque" -> MonitorEngine.get(app).let { m ->
                m.setTankCapacity(m.ui.value.tankCapacityL + (if (cmd.optInt("valor", 0) > 0) 1.0 else -1.0))
            }
            "trajeto.zerar" -> {
                val motor = MonitorEngine.get(app)
                if (motor.ui.value.moving) {
                    avisoAbastecimento = "${horaAgora()} · Zerar o trajeto só com o carro parado (o app leu ${motor.leituraDeVelocidade()})."
                } else {
                    motor.resetTrip()
                    avisoAbastecimento = "${horaAgora()} · Trajeto zerado (média, distância, custo e velocidade média)."
                }
            }
            "ajuste.calibrarPeloCarro" -> {
                avisoAbastecimento = "${horaAgora()} · " + MonitorEngine.get(app).calibrateByCar(cmd.optDouble("valor", Double.NaN))
            }
            "abastecimento.apagar" -> {
                MonitorEngine.get(app).deleteRefuel(cmd.optLong("id"))
                avisoAbastecimento = "${horaAgora()} · Abastecimento apagado."
            }
            "abastecimento.editar" -> {
                MonitorEngine.get(app).editRefuel(
                    cmd.optLong("id"),
                    cmd.optDouble("litros", Double.NaN).takeIf { it.isFinite() },
                    cmd.optDouble("preco", Double.NaN).takeIf { it.isFinite() },
                    if (cmd.has("cheio")) cmd.optBoolean("cheio") else null,
                    if (cmd.has("etanol")) cmd.optBoolean("etanol") else null,
                    cmd.optString("posto", "").ifBlank { null },
                )
                avisoAbastecimento = "${horaAgora()} · Abastecimento atualizado."
            }
        }
    }
}
