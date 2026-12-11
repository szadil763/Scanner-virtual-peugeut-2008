package br.com.monitor2008.data

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.speech.tts.TextToSpeech
import android.webkit.JavascriptInterface
import java.util.Locale
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import org.json.JSONArray
import org.json.JSONObject
import br.com.monitor2008.domain.ContentLength
import br.com.monitor2008.domain.PainelHttpRules
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Painel no multimídia (só o APK do multimídia). Abre uma porta na rede e atende:
 * - GET /          o painel (assets/painel), que se atualiza sozinho;
 * - POST /estado   recebe os números do carro enviados pelo celular (PainelLink);
 * - GET /estado    os últimos números e a idade deles (o painel lê daqui);
 * - GET /teste     página de teste de conexão.
 * A tela mostra o endereço a digitar no celular (Ajustes > Painel no multimídia).
 */
class PainelServerActivity : Activity() {

    private var server: ServerSocket? = null
    private var clientPool: ExecutorService? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var running = false
    @Volatile private var latestJson: String? = null
    @Volatile private var latestAtMs = 0L
    /** Última vez que o celular disse estar conectado no adaptador com este multimídia lendo (conflito). */
    @Volatile private var celularNoAdaptadorMs = 0L
    @Volatile private var capa: ByteArray? = null
    /** Posto achado pelo GPS deste multimídia (tem prioridade sobre o do celular). */
    @Volatile private var postoLocal: JSONObject? = null
    private var web: WebView? = null
    private var tts: TextToSpeech? = null
    /** Estado da voz deste aparelho, mostrado no painel (para saber por que a fala não sai). */
    @Volatile private var ttsStatus = "iniciando"

    /** Ponte para o painel falar a resposta de voz pelo texto-para-voz deste aparelho. */
    inner class VozBridge {
        @JavascriptInterface
        fun falar(texto: String) {
            val engine = tts
            if (engine == null) { ttsStatus = "voz não iniciou"; return }
            aplicarVoz()
            if (engine.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "painel-voz") == TextToSpeech.ERROR) {
                ttsStatus = "erro ao falar"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (CrashLog.showIfPending(this)) { super.onCreate(savedInstanceState); return }
        SessionResume.capture(application) // estado da sessão anterior, antes de esta tela mudar o que está na frente
        super.onCreate(savedInstanceState)
        val info = TextView(this).apply {
            textSize = 18f
            setPadding(24, 12, 24, 12)
        }
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val r = tts?.setLanguage(Locale("pt", "BR"))
                ttsStatus = if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    "sem voz em português instalada"
                } else {
                    "pronta"
                }
            } else {
                ttsStatus = "sem motor de voz neste aparelho"
            }
        }
        // Confere em silêncio se há versão nova (no máximo a cada 6 h); o painel mostra um ponto em Mais.
        Updater.get(application).checkQuietly()
        val view = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            addJavascriptInterface(VozBridge(), "monitorVoz")
        }
        web = view
        // O endereço para digitar no celular só serve para parear: depois de conectado, some e libera a altura do painel.
        val relogio = Handler(Looper.getMainLooper())
        uiHandler = relogio
        relogio.post(object : Runnable {
            override fun run() {
                val conectado = latestAtMs > 0 && System.currentTimeMillis() - latestAtMs < 8_000L
                info.visibility = if (conectado) View.GONE else View.VISIBLE
                relogio.postDelayed(this, 2_000L)
            }
        })
        // Este multimídia lê o adaptador (Ajustes > Quem lê o adaptador): os números vêm do motor daqui, sem
        // celular nem Wi-Fi, e os botões que iriam para o celular são executados aqui mesmo.
        relogio.post(object : Runnable {
            private var voltas = 0
            override fun run() {
                if (leituraLocal()) {
                    try {
                        val motor = br.com.monitor2008.ui.MonitorEngine.get(application)
                        if (voltas++ % 10 == 0) {
                            Store(application).fixedCarId?.let { motor.carFromPainel(it) }
                            // Abastecimento ou manutenção feitos aqui: carimba, para o celular buscar e levar à nuvem.
                            Nuvem.carimbar(application, Store(application))
                        }
                        latestJson = PainelLink.toJson(application, motor.ui.value).toString()
                        latestAtMs = System.currentTimeMillis()
                        val cmds = drainValidCommands()
                        for (i in 0 until cmds.length()) cmds.optJSONObject(i)?.let { PainelLink.executarComando(application, it) }
                    } catch (_: Exception) { }
                }
                relogio.postDelayed(this, 1_000L)
            }
        })
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(info, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        })
        try {
            val s = ServerSocket(PORT)
            val pool = Executors.newFixedThreadPool(MAX_CLIENT_THREADS) { r ->
                Thread(r, "painel-http").apply { isDaemon = true }
            }
            server = s
            clientPool = pool
            running = true
            thread(isDaemon = true, name = "painel-servidor") {
                while (running) {
                    val client = try { s.accept() } catch (_: Exception) { break }
                    try {
                        pool.execute { handle(client) }
                    } catch (_: Exception) {
                        try { client.close() } catch (_: Exception) { }
                    }
                }
            }
            val lines = addresses().map { "$it:$PORT" }
            info.text = if (lines.isEmpty()) {
                "Sem rede: ligue o hotspot do celular e conecte o multimídia nele."
            } else {
                "Endereço para o celular (Ajustes > Painel no multimídia): " + lines.joinToString(" ou ")
            }
            view.loadUrl("http://127.0.0.1:$PORT/")
        } catch (e: Exception) {
            info.text = "Não consegui abrir a porta $PORT: ${e.message}"
        }
    }

    /**
     * Liga o acompanhamento da música ao abrir/voltar para o painel. Antes só a tela principal do app fazia
     * isso, então pelo ícone "Painel" o tocador nunca via o que o Spotify estava tocando.
     */
    override fun onResume() {
        super.onResume()
        if (Features.mediaControl) MediaWatcher.get(application).start()
        FloatingPanel.hide(this) // de volta ao painel: a miniatura some
        // Ligar o carro: continua a música e volta ao mapa. O batimento também detecta o multimídia acordando.
        SessionResume.startHeartbeat(application)
        SessionResume.resumeOnce(application)
        SessionResume.markPanelFront(application)
    }

    private var uiHandler: Handler? = null

    /**
     * Dados do carro mandados pelo celular (que tem internet e o histórico). Aplica na linha principal, junto com o
     * motor, para o trajeto que ele grava não sobrescrever o que chegou.
     */
    private fun receberDoCelular(o: JSONObject) {
        runOnUiThread {
            try {
                val st = Store(application)
                if (o.optString("carro") != st.carKey) return@runOnUiThread
                var mudou = false
                val tudo = o.optJSONObject("tudo")
                val tudoMs = o.optLong("tudoMs", 0L)
                if (tudo != null && (!st.recebeuDoCelular("dados") || tudoMs > st.dadosMs)) {
                    st.adotarTudo(tudo, maxOf(tudoMs, 1L))
                    o.optString("saude", "").takeIf { it.isNotBlank() }?.let { HealthStore(application, st.carKey).substituirRaw(it) }
                    Nuvem.memorizarImpressao(application, st)
                    st.marcarDoCelular("dados")
                    mudou = true
                }
                val vivo = o.optJSONObject("vivo")
                if (vivo != null && (!st.recebeuDoCelular("vivo") || vivo.optLong("t") > st.vivoMs)) {
                    st.aplicarVivo(vivo)
                    st.marcarDoCelular("vivo")
                    mudou = true
                }
                if (mudou) br.com.monitor2008.ui.MonitorEngine.get(application).reloadLive()
            } catch (_: Exception) { }
        }
    }

    /** Este multimídia lê o adaptador do carro (em vez do celular). */
    private fun leituraLocal(): Boolean = Features.mediaControl && Store(application).backgroundReading

    override fun onDestroy() {
        uiHandler?.removeCallbacksAndMessages(null)
        running = false
        ioScope.cancel()
        try { clientPool?.shutdownNow() } catch (_: Exception) { }
        clientPool = null
        try { server?.close() } catch (_: Exception) { }
        server = null
        web?.destroy()
        tts?.shutdown()
        super.onDestroy()
    }

    /** O pedido veio deste mesmo aparelho (o app do multimídia também tem o motor de leitura e se acha na rede). */
    private fun esteAparelho(a: java.net.InetAddress?): Boolean {
        if (a == null) return false
        if (a.isLoopbackAddress || a.isAnyLocalAddress) return true
        return try {
            Collections.list(NetworkInterface.getNetworkInterfaces()).any { ni -> Collections.list(ni.inetAddresses).any { it == a } }
        } catch (_: Exception) { false }
    }

    // Só um celular alimenta o painel por vez. Outro aparelho com o app aberto (sem o adaptador, com trajeto antigo)
    // fazia os números alternarem. Vale quem está conectado ao carro; entre iguais, o que já estava mandando.
    /** Quem alimenta o painel: a identidade da instalação do app (ou o endereço, nas versões antigas do celular). */
    private var fonteIp: String? = null
    /** Outro aparelho (ou outro Monitor no mesmo celular) que tentou mandar dados e foi ignorado. */
    @Volatile private var outraFonte: String? = null
    @Volatile private var outraFonteMs = 0L
    private var fonteAtMs = 0L
    private var fonteConectada = false

    @Synchronized
    private fun fonteAceita(a: java.net.InetAddress?, body: ByteArray): Boolean {
        val ip = a?.hostAddress ?: return true
        val j = try { JSONObject(String(body, Charsets.UTF_8)) } catch (_: Exception) { null }
        val conectada = j?.optBoolean("ok", false) ?: false
        // Dois Monitor no mesmo celular chegam do mesmo endereço: a identidade da instalação separa os dois.
        val id = j?.optString("instancia", "")?.takeIf { it.isNotBlank() } ?: ip
        val agora = System.currentTimeMillis()
        val livre = fonteIp == null || fonteIp == id || agora - fonteAtMs > 6_000L || (conectada && !fonteConectada)
        if (!livre) {
            val nome = listOfNotNull(j?.optString("usuario")?.takeIf { it.isNotBlank() }, j?.optString("celular")?.takeIf { it.isNotBlank() }?.let { "($it)" })
                .joinToString(" ").ifBlank { "outro aparelho" }
            outraFonte = "$nome, $ip, app $id"
            outraFonteMs = agora
            return false
        }
        fonteIp = id; fonteAtMs = agora; fonteConectada = conectada
        return true
    }

    private fun handle(client: Socket) {
        client.use { sock ->
            try {
                sock.soTimeout = SOCKET_TIMEOUT_MS
                val input = BufferedInputStream(sock.getInputStream())
                val out = sock.getOutputStream()
                val rawHead = readHead(input)
                val req = PainelHttpRules.parseRequestHead(rawHead) ?: run {
                    send(out, 400, "text/plain; charset=utf-8", "Requisição inválida".toByteArray(Charsets.UTF_8))
                    return
                }
                val len = when (val cl = PainelHttpRules.parseContentLength(req.headers, if (req.path == "/sync") MAX_SYNC_BODY else MAX_BODY)) {
                    is ContentLength.Valid -> cl.size
                    ContentLength.TooLarge -> {
                        send(out, 413, "text/plain; charset=utf-8", "Corpo muito grande".toByteArray(Charsets.UTF_8))
                        return
                    }
                    ContentLength.Invalid -> {
                        send(out, 400, "text/plain; charset=utf-8", "Content-Length inválido".toByteArray(Charsets.UTF_8))
                        return
                    }
                }
                val body = if (len > 0) readBody(input, len) else ByteArray(0)
                val method = req.method
                val path = req.path
                if (method == "POST" && !PainelHttpRules.isAllowedLocalOrigin(req.headers["origin"], req.headers["referer"])) {
                    send(out, 403, "text/plain; charset=utf-8", "Origem não permitida".toByteArray(Charsets.UTF_8))
                    return
                }
                when {
                    // O próprio multimídia não é fonte de dados (só o celular): descarta o que vier daqui mesmo.
                    method == "POST" && path == "/estado" -> {
                        if (!PainelHttpRules.isJsonContentType(req.headers["content-type"])) {
                            send(out, 415, "text/plain; charset=utf-8", "Content-Type inválido".toByteArray(Charsets.UTF_8))
                            return
                        }
                        if (leituraLocal()) {
                            // Celular ainda conectado no adaptador (versão antiga ou pegou antes de achar o painel): o
                            // OBDBLE some enquanto ele segura o OBDII. O painel avisa; a resposta abaixo pede para soltar.
                            try { if (JSONObject(String(body, Charsets.UTF_8)).optBoolean("ok", false)) celularNoAdaptadorMs = System.currentTimeMillis() } catch (_: Exception) { }
                            // Quem lê é este multimídia: o celular recebe o aviso e solta o adaptador.
                            val st = Store(application)
                            // Carimbos dos dados daqui: o celular compara e manda o que falta (ou busca o que mudou aqui).
                            // Antes de receber do celular pela primeira vez, o daqui não vale (0): começou zerado.
                            val json = JSONObject().put("comandos", JSONArray()).put("leitor", "multimidia")
                                .put("carro", st.fixedCarId ?: JSONObject.NULL)
                                .put("carroDados", st.carKey)
                                .put("dadosMs", if (st.recebeuDoCelular("dados")) st.dadosMs else 0L)
                                .put("vivoMs", if (st.recebeuDoCelular("vivo")) st.vivoMs else 0L)
                                .put("agoraMs", System.currentTimeMillis())
                                .toString()
                            send(out, 200, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
                            return
                        }
                        if (esteAparelho(sock.inetAddress) || !fonteAceita(sock.inetAddress, body)) {
                            send(out, 200, "application/json; charset=utf-8", "{\"comandos\":[]}".toByteArray(Charsets.UTF_8))
                            return
                        }
                        latestJson = String(body, Charsets.UTF_8)
                        latestAtMs = System.currentTimeMillis()
                        // A miniatura sobre outros apps mostra estes números (o multimídia não lê o carro).
                        try {
                            val j = JSONObject(latestJson!!)
                            fun d(k: String): Double? = j.optDouble(k, Double.NaN).takeIf { it.isFinite() }
                            FloatingPanel.setExterno(
                                br.com.monitor2008.domain.FloatValues(
                                    speedKmh = d("speed"), kmPerL = d("kmL"), avgKmPerL = d("tripAvgKmL"),
                                    rpm = d("rpm"), coolantC = d("coolant"), batteryV = d("battery"),
                                ),
                            )
                        } catch (_: Exception) { }
                        // Resposta: os comandos que os botões pediram desde o último envio.
                        val cmds = drainValidCommands()
                        // O carro deste multimídia vai junto: o celular adota e aprende o chassi e o adaptador.
                        val json = JSONObject().put("comandos", cmds).put("carro", Store(application).fixedCarId ?: JSONObject.NULL).toString()
                        send(out, 200, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
                    }
                    // Troca de dados com o celular quando este multimídia lê o carro (ver PainelLink.sincronizarComPainel).
                    method == "POST" && path == "/sync" -> {
                        if (!PainelHttpRules.isJsonContentType(req.headers["content-type"])) {
                            send(out, 415, "text/plain; charset=utf-8", "Content-Type inválido".toByteArray(Charsets.UTF_8))
                            return
                        }
                        val o = try { JSONObject(String(body, Charsets.UTF_8)) } catch (_: Exception) { null }
                        if (o == null || !leituraLocal()) {
                            send(out, 400, "text/plain; charset=utf-8", ByteArray(0))
                            return
                        }
                        receberDoCelular(o)
                        send(out, 200, "application/json; charset=utf-8", "{}".toByteArray(Charsets.UTF_8))
                    }
                    method == "GET" && path == "/sync" -> {
                        val st = Store(application)
                        val j = JSONObject().put("carro", st.carKey)
                            .put("vivo", JSONObject(st.vivoJson()))
                        if (req.query.contains("dados=1")) {
                            j.put("tudoMs", st.dadosMs).put("tudo", st.exportarCarro())
                                .put("saude", HealthStore(application, st.carKey).rawJson())
                        }
                        send(out, 200, "application/json; charset=utf-8", j.toString().toByteArray(Charsets.UTF_8))
                    }
                    method == "POST" && path == "/capa" -> {
                        if (!PainelHttpRules.isImageContentType(req.headers["content-type"])) {
                            send(out, 415, "text/plain; charset=utf-8", "Content-Type de imagem inválido".toByteArray(Charsets.UTF_8))
                            return
                        }
                        if (body.isNotEmpty()) capa = body
                        send(out, 204, "text/plain; charset=utf-8", ByteArray(0))
                    }
                    method == "GET" && path == "/capa" -> {
                        val img = capa
                        if (img != null) send(out, 200, "image/jpeg", img)
                        else send(out, 404, "text/plain; charset=utf-8", ByteArray(0))
                    }
                    method == "POST" && path == "/comando" -> {
                        if (!PainelHttpRules.isJsonContentType(req.headers["content-type"])) {
                            send(out, 415, "text/plain; charset=utf-8", "Content-Type inválido".toByteArray(Charsets.UTF_8))
                            return
                        }
                        handlePostComando(out, body)
                    }
                    method == "GET" && path == "/estado" -> {
                        val age = if (latestAtMs == 0L) -1 else System.currentTimeMillis() - latestAtMs
                        val json = "{\"idadeMs\":$age,\"dados\":${latestJson ?: "null"},\"vozMultimidia\":${JSONObject.quote(ttsStatus)},\"postoLocal\":${postoLocal?.toString() ?: "null"},\"leitor\":\"${if (leituraLocal()) "multimidia" else "celular"}\",\"celularNoAdaptador\":${System.currentTimeMillis() - celularNoAdaptadorMs < 15_000L},\"carroFixo\":${JSONObject.quote(Store(application).fixedCarId ?: "")},\"outraFonte\":${JSONObject.quote(outraFonte?.takeIf { System.currentTimeMillis() - outraFonteMs < 15_000L } ?: "")},\"carrosLista\":${carrosLista()}}"
                        send(out, 200, "application/json; charset=utf-8", json.toByteArray(Charsets.UTF_8))
                    }
                    method == "GET" && path == "/midia" ->
                        send(out, 200, "application/json; charset=utf-8", midiaLocal().toByteArray(Charsets.UTF_8))
                    method == "GET" && path == "/ping" ->
                        send(out, 200, "text/plain; charset=utf-8", "monitor2008".toByteArray(Charsets.UTF_8))
                    method == "GET" && (path == "/" || path == "/painel") ->
                        send(out, 200, "text/html; charset=utf-8", asset("painel/index.html"))
                    method == "GET" && path == "/teste" ->
                        send(out, 200, "text/html; charset=utf-8", asset("teste-painel/index.html"))
                    else -> send(out, 404, "text/plain; charset=utf-8", "Não encontrado".toByteArray(Charsets.UTF_8))
                }
            } catch (_: Exception) {
                // Cliente cortou a conexão ou estourou timeout: nada a fazer.
            }
        }
    }

    /** Processa POST /comando já validado por origem e Content-Type application/json. */
    private fun handlePostComando(out: OutputStream, body: ByteArray) {
        val obj = try { JSONObject(String(body, Charsets.UTF_8)) } catch (_: Exception) { null }
        if (obj == null) {
            send(out, 400, "text/plain; charset=utf-8", "JSON inválido".toByteArray(Charsets.UTF_8))
            return
        }
        val acaoLocal = obj.optString("acao")
        var respondido = false
        if (acaoLocal == "mapa.limpar") Store(application).clearLastRoute() // destino limpo: não retoma
        if (acaoLocal == "posto.localizar") {
            postoLocal = null
            ioScope.launch { localizarNoMultimidia() }
        } else if (acaoLocal == "musica.buscar") {
            // Busca de música: espera o resultado (até 3 s) e devolve o texto, para o painel
            // mostrar na hora o que o app fez (ou o erro) em vez de ficar sem resposta.
            val resultado = arrayOfNulls<String>(1)
            val trava = java.util.concurrent.CountDownLatch(1)
            val textoBusca = obj.optString("texto")
            runOnUiThread {
                try {
                    val ok = PainelLink.executarMidia(application, acaoLocal, textoBusca)
                    resultado[0] = if (ok) PainelLink.avisoMusica.second.ifBlank { "Pedido enviado." }
                    else "Este aparelho não controla música (falta o acesso às notificações)."
                } catch (e: Throwable) {
                    resultado[0] = "Erro ao buscar: ${e.message ?: e.javaClass.simpleName}"
                } finally {
                    trava.countDown()
                }
            }
            trava.await(3, java.util.concurrent.TimeUnit.SECONDS)
            val corpo = JSONObject().put("mensagem", resultado[0] ?: "O app não respondeu em 3 segundos.").toString()
            send(out, 200, "application/json; charset=utf-8", corpo.toByteArray(Charsets.UTF_8))
            respondido = true
        } else if (acaoLocal in TECLAS_DE_MUSICA &&
            try { AppLauncher(application).mapIsProjection() } catch (_: Exception) { false }) {
            // Android Auto escolhido: a música que toca é a do celular (vem pelo Android Auto). Os botões
            // vão para o celular, que aperta a tecla de mídia lá; aqui só tocaria a mídia do multimídia.
            enqueueCommand(obj.toString())
        } else if (acaoLocal.startsWith("musica.") || acaoLocal.startsWith("radio.")) {
            // Música e rádio: tocam aqui, no multimídia (não passam pelo celular).
            val texto = obj.optString("texto")
            runOnUiThread { PainelLink.executarMidia(application, acaoLocal, texto) }
        } else if (acaoLocal == "mapa.abrir" || acaoLocal == "mapa.rota") {
            // Mapa: abre o do próprio multimídia; se não conseguir, pede ao celular.
            runOnUiThread {
                val erro = try {
                    if (acaoLocal == "mapa.abrir") AppLauncher(application).openMap(null)
                    else obj.optString("texto").trim().takeIf { it.isNotEmpty() }?.let { q ->
                        val endereco = br.com.monitor2008.domain.VoiceCommands.placeFor(q, Store(application).places()) ?: q
                        AppLauncher(application).routeTo(endereco, null)
                    } ?: "Digite o destino."
                } catch (_: Exception) { "Não consegui abrir o mapa." }
                // Android Auto: a tela dele abriu aqui, mas quem traça a rota é o Google Maps/Waze do celular.
                val noCelular = acaoLocal == "mapa.rota" && try { AppLauncher(application).mapIsProjection() } catch (_: Exception) { false }
                if ((erro != null || noCelular) && comandoValido(obj)) enqueueCommand(obj.toString())
                // Mapa aberto aqui: o Monitor fica por cima em miniatura (números do carro); o toque volta ao painel.
                if (erro == null && FloatingPanel.available(application)) {
                    FloatingPanel.show(application, PainelServerActivity::class.java)
                }
            }
        } else if (acaoLocal in AJUSTES_LOCAIS) {
            // Ajustes deste multimídia: mudam as preferências daqui, não passam pelo celular.
            runOnUiThread { executarAjuste(obj) }
        } else if (comandoValido(obj)) {
            enqueueCommand(obj.toString())
        }
        if (!respondido) send(out, 204, "text/plain; charset=utf-8", ByteArray(0))
    }

    /** Vozes em português deste aparelho, na ordem de qualidade (vazia enquanto o leitor não iniciou). */
    private fun vozesPt(): List<br.com.monitor2008.domain.TtsVoiceOption> {
        val engine = tts ?: return emptyList()
        val pt = try { engine.voices.orEmpty().filter { it.locale.language == "pt" } } catch (_: Exception) { emptyList() }
        return br.com.monitor2008.domain.TtsVoices.options(pt.map {
            br.com.monitor2008.domain.TtsVoiceInfo(it.name, it.quality, it.isNetworkConnectionRequired)
        })
    }

    /** Aplica a voz escolhida (ou a guardada), a velocidade e o tom ao leitor deste aparelho. */
    private fun aplicarVoz(nome: String? = null) {
        val engine = tts ?: return
        val s = Store(application)
        engine.setSpeechRate(s.ttsRate)
        engine.setPitch(s.ttsPitch)
        (nome ?: s.ttsVoice)?.let { n -> engine.voices?.firstOrNull { it.name == n }?.let { engine.voice = it } }
    }

    /** Ajustes deste multimídia: o que a tela mostra e o que cada botão muda. */
    /** Perfis de carro para a escolha fixa deste multimídia. */
    private fun carrosLista(): String = JSONArray().apply {
        br.com.monitor2008.domain.Vehicles.all.forEach { v -> put(JSONObject().put("id", v.id).put("nome", "${v.name} ${v.engine.substringBefore(" (")}")) }
    }.toString()

    private fun executarAjuste(o: JSONObject) {
        val acao = o.optString("acao")
        val valor = o.optString("valor")
        if (valor.length > 200) return
        val st = Store(application)
        val lanc = AppLauncher(application)
        when (acao) {
            "ajuste.carroFixo" -> if (br.com.monitor2008.domain.Vehicles.byId(valor) != null) st.fixedCarId = valor
            "ajuste.mapa" -> if (lanc.mapApps().any { it.pkg == valor }) lanc.mapPackage = valor
            "ajuste.mapaAA" -> if (lanc.launcherApps().any { it.pkg == valor }) {
                Store(application).projectionPackage = valor
                lanc.mapPackage = valor
            }
            "ajuste.musica" -> if (lanc.musicApps().any { it.pkg == valor }) lanc.musicPackage = valor
            "ajuste.voz" -> if (vozesPt().any { it.name == valor }) {
                st.ttsVoice = valor
                aplicarVoz()
            }
            "ajuste.vozOuvir" -> if (vozesPt().any { it.name == valor }) {
                aplicarVoz(valor)
                tts?.speak("Consumo de doze vírgula três quilômetros por litro.", TextToSpeech.QUEUE_FLUSH, null, "amostra")
            }
            "ajuste.velocidade" -> {
                st.ttsRate = br.com.monitor2008.domain.TtsVoices.step(st.ttsRate, o.optInt("valor", 0) > 0)
                aplicarVoz()
            }
            "ajuste.tom" -> {
                st.ttsPitch = br.com.monitor2008.domain.TtsVoices.step(st.ttsPitch, o.optInt("valor", 0) > 0)
                aplicarVoz()
            }
            "ajuste.continuar" -> st.resumeMedia = o.optBoolean("valor", true)
            "ajuste.continuarMapa" -> st.resumeMap = o.optBoolean("valor", true)
            "ajuste.abrirSozinho" -> st.autoOpen = o.optBoolean("valor", true)
            "ajuste.leitor" -> if (valor == "multimidia" || valor == "celular") {
                val local = valor == "multimidia"
                if (st.backgroundReading != local) {
                    st.backgroundReading = local
                    val motor = br.com.monitor2008.ui.MonitorEngine.get(application)
                    st.fixedCarId?.let { motor.carFromPainel(it) }
                    ReadingService.update(application, enabled = local) // segue lendo com o mapa ou o Android Auto na frente
                    motor.start() // liga (ou solta) o adaptador já
                    if (!local) { latestJson = null; latestAtMs = 0L }
                }
            }
            "ajuste.lugarRemover" -> st.savePlaces(st.places().filter { it.first != valor })
            "sistema.notificacoes" -> SystemSettings.notificationAccess(this)
            "sistema.sobrepor" -> SystemSettings.overlay(this)
            // Teste da miniatura: sem a permissão, abre a tela para liberar; com ela, mostra a miniatura por 8 s.
            "ajuste.flutuanteTestar" -> if (!android.provider.Settings.canDrawOverlays(this)) {
                SystemSettings.overlay(this)
            } else {
                st.floatMode = "MONITOR"
                FloatingPanel.show(this, PainelServerActivity::class.java)
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ FloatingPanel.hide(this) }, 8_000L)
            }
            "ajuste.flutuante" -> if (valor == "MONITOR" || valor == "ANDROID") {
                st.floatMode = valor
                if (valor == "ANDROID") FloatingPanel.hide(this)
            }
            "ajuste.flutuanteItem" -> br.com.monitor2008.domain.FloatItem.values().firstOrNull { it.name == valor }?.let { item ->
                st.floatItems = br.com.monitor2008.domain.FloatRules.serialize(
                    br.com.monitor2008.domain.FloatRules.toggle(br.com.monitor2008.domain.FloatRules.parse(st.floatItems), item),
                )
                FloatingPanel.refresh(this)
            }
            "ajuste.flutuanteTamanho" -> valor.toIntOrNull()?.let { st.floatSize = it.coerceIn(0, 2); FloatingPanel.refresh(this) }
            "atualizacao.verificar" -> Updater.get(application).check()
            "atualizacao.instalar" -> {
                val up = Updater.get(application)
                when (val s = up.state.value) {
                    is UpdateState.Available -> {
                        if (up.canInstall()) up.download(s.version) else startActivity(up.permissionIntent())
                    }
                    is UpdateState.Ready -> {
                        if (up.canInstall()) up.install(this, s.file) else startActivity(up.permissionIntent())
                    }
                    else -> {}
                }
            }
        }
    }

    /** Estado da atualização do software, para a tela Ajustes do painel. */
    private fun atualizacaoLocal(): JSONObject {
        val up = Updater.get(application)
        val (texto, podeInstalar, pronta) = when (val s = up.state.value) {
            is UpdateState.Idle -> Triple("Versão instalada: ${up.installedCode}. Toque em Verificar.", false, false)
            is UpdateState.Checking -> Triple("Verificando…", false, false)
            is UpdateState.UpToDate -> Triple("Já está na versão mais recente (${up.installedCode}).", false, false)
            is UpdateState.Available -> Triple("Versão nova: ${s.version.versionName}. Toque em Baixar e instalar.", true, false)
            is UpdateState.NeedsReinstall -> Triple(
                "Versão ${s.version.versionName}: troca da chave de segurança, não instala por cima. Com o carro parado: " +
                    "1) toque em Sincronizar este carro (Ajustes > Conta e atualização); 2) baixe o APK pelo navegador em ${s.page}; " +
                    "3) desinstale o Monitor; 4) instale o APK baixado; 5) entre na conta e sincronize de novo.",
                false, false,
            )
            is UpdateState.Downloading -> Triple("Baixando ${s.version.versionName}: ${(s.progress * 100).toInt()}%", false, false)
            is UpdateState.Ready -> Triple("Versão ${s.version.versionName} baixada. Toque em Instalar agora.", true, true)
            is UpdateState.Failed -> Triple(s.message, false, false)
        }
        return JSONObject().apply {
            put("texto", texto)
            put("podeInstalar", podeInstalar)
            put("pronta", pronta)
        }
    }

    /** Lista de ajustes locais para o painel (mapa, música, voz, lugares e rádio ao ligar). */
    private fun ajustesLocais(): JSONObject {
        val st = Store(application)
        val lanc = AppLauncher(application)
        return JSONObject().apply {
            val projecao = lanc.projectionApps().toSet()
            put("mapas", JSONArray().apply { lanc.mapApps().forEach {
                put(JSONObject().put("pkg", it.pkg).put("nome", if (it.pkg in projecao) "${it.label} (mapa do celular)" else it.label))
            } })
            // Sem escolha, vale o primeiro da lista (o Android Auto, se houver): marca ele como escolhido.
            put("mapaApp", lanc.mapPackage ?: lanc.mapApps().firstOrNull()?.pkg ?: "")
            put("mapaProjecao", lanc.mapIsProjection())
            // Todos os apps do multimídia: o dono aponta qual é o Android Auto quando o nome não é reconhecido.
            put("apps", JSONArray().apply { lanc.launcherApps().forEach { put(JSONObject().put("pkg", it.pkg).put("nome", it.label)) } })
            put("aaApp", st.projectionPackage ?: "")
            put("musicas", JSONArray().apply { lanc.musicApps().forEach { put(JSONObject().put("pkg", it.pkg).put("nome", it.label)) } })
            put("musicaApp", lanc.musicPackage ?: "")
            put("vozes", JSONArray().apply {
                vozesPt().forEach { put(JSONObject().put("nome", it.name).put("rotulo", it.label).put("detalhe", it.detail)) }
            })
            put("vozAtual", st.ttsVoice ?: "")
            put("velocidade", Math.round(st.ttsRate * 10) / 10.0)
            put("tom", Math.round(st.ttsPitch * 10) / 10.0)
            put("continuar", st.resumeMedia)
            put("continuarMapa", st.resumeMap)
            // Abrir o painel sozinho quando o multimídia liga (BootReceiver); precisa de "sobrepor a outros apps".
            put("abrirSozinho", st.autoOpen)
            put("leitor", if (st.backgroundReading) "multimidia" else "celular")
            put("podeSobrepor", android.provider.Settings.canDrawOverlays(application))
            put("flutuante", JSONObject().apply {
                put("modo", st.floatMode)
                put("permissao", android.provider.Settings.canDrawOverlays(this@PainelServerActivity))
                put("tamanho", st.floatSize)
                put("itens", JSONArray().apply {
                    br.com.monitor2008.domain.FloatRules.parse(st.floatItems).forEach { put(it.name) }
                })
                put("todos", JSONArray().apply {
                    br.com.monitor2008.domain.FloatItem.values().forEach { put(JSONObject().put("id", it.name).put("nome", it.label)) }
                })
            })
            put("lugares", JSONArray().apply {
                st.places().forEach { put(JSONObject().put("nome", it.first).put("endereco", it.second)) }
            })
        }
    }

    @Volatile private var capaLocalKey: String? = null

    /**
     * Posto pelo GPS deste multimídia. Se ele não achar, pede ao celular (que aparece no
     * próximo envio do painel).
     */
    private suspend fun localizarNoMultimidia() {
        val fix = try { PlaceFinder.current(application, timeoutMs = 8_000) } catch (_: Exception) { null }
        if (fix == null) {
            enqueueCommand(JSONObject().put("acao", "posto.localizar").toString())
            return
        }
        val achado = try { PlaceFinder.address(application, fix.latitude, fix.longitude) } catch (_: Exception) { null }
        val endereco = if (achado.isNullOrBlank()) "Endereço não encontrado" else achado
        postoLocal = JSONObject().apply {
            put("ok", true)
            put("lat", fix.latitude)
            put("lon", fix.longitude)
            put("endereco", endereco)
            put("origem", "multimídia")
        }
    }

    @Synchronized
    private fun atualizarCapaLocal(chave: String, art: android.graphics.Bitmap) {
        if (chave == capaLocalKey) return
        capaLocalKey = chave
        val pequena = android.graphics.Bitmap.createScaledBitmap(art, 300, 300, true)
        val img = ByteArrayOutputStream()
        pequena.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, img)
        capa = img.toByteArray()
    }

    /** Música e rádio deste aparelho (o multimídia tem o próprio acesso às notificações). */
    private fun midiaLocal(): String {
        val np = if (Features.mediaControl) MediaWatcher.get(application).now.value else null
        val art = np?.art
        val chave = if (np != null) "${np.pkg}|${np.title}|${np.artist}" else null
        if (np != null && art != null && chave != null && chave != capaLocalKey) {
            atualizarCapaLocal(chave, art)
        }
        val musica: Any = np?.let { n ->
            JSONObject().apply {
                put("app", n.app)
                put("titulo", n.title ?: "")
                put("artista", n.artist ?: "")
                put("tocando", n.playing)
                put("posMs", n.positionNow())
                put("durMs", n.durationMs)
                put("chave", "${n.pkg}|${n.title}|${n.artist}")
                put("capa", n.art != null)
            }
        } ?: JSONObject.NULL
        val rs = RadioPlayer.get(application).state.value
        val st = rs.station
        val radio: Any = if (st != null) {
            JSONObject().apply {
                put("nome", st.name)
                put("titulo", rs.streamTitle ?: "")
                put("tocando", rs.playing)
            }
        } else JSONObject.NULL
        // Lista de rádios: favoritas primeiro, depois as mais ouvidas do catálogo (busca em segundo plano).
        if (!radiosBuscando.get() && System.currentTimeMillis() - radiosTentativaMs > 30_000) buscarRadios()
        val lista = JSONArray()
        PainelLink.radiosMultimidia.forEach { r ->
            lista.put(JSONObject().put("id", r.id).put("nome", r.name).put("assunto", r.subtitle)
                .put("tocando", st?.id == r.id))
        }
        return JSONObject().apply {
            put("musica", musica)
            put("radio", radio)
            put("radios", lista)
            put("ajustes", ajustesLocais())
            put("atualizacao", atualizacaoLocal())
            put("versaoMultimidia", Updater.get(application).installedCode)
            // Última mídia tocada: o painel oferece "Tocar de novo" quando nada está tocando.
            val st0 = Store(application)
            st0.lastPlayingPkg?.let { pkg ->
                put("ultima", JSONObject().apply {
                    put("app", if (pkg == application.packageName) "Rádio" else AppLauncher(application).label(pkg))
                    put("titulo", st0.lastPlayingTitle ?: "")
                })
            }
            put("musicaAviso", JSONObject().put("id", PainelLink.avisoMusica.first).put("texto", PainelLink.avisoMusica.second))
            // Sem o acesso às notificações o painel não vê o que toca (o painel mostra como ativar).
            put("acessoNotificacoes", if (Features.mediaControl) MediaWatcher.get(application).allowed.value else true)
            put("musicaDisponivel", Features.mediaControl)
        }.toString()
    }

    private val radiosBuscando = AtomicBoolean(false)
    @Volatile private var radiosTentativaMs = 0L

    /** Favoritas e as mais ouvidas do catálogo (precisa de internet do hotspot). Tenta a cada 30 s no máximo. */
    private fun buscarRadios() {
        if (!radiosBuscando.compareAndSet(false, true)) return
        radiosTentativaMs = System.currentTimeMillis()
        ioScope.launch {
            try {
                val favoritas = Store(application).radioFavorites()
                val catalogo = try { br.com.monitor2008.data.RadioBrowser.search(limit = 30) } catch (_: Exception) { emptyList() }
                PainelLink.radiosMultimidia = (favoritas + catalogo).distinctBy { it.id }
            } finally {
                radiosBuscando.set(false)
            }
        }
    }

    private fun asset(name: String): ByteArray = try {
        assets.open(name).use { it.readBytes() }
    } catch (_: Exception) {
        "<h1>Arquivo $name não encontrado</h1>".toByteArray(Charsets.UTF_8)
    }

    /** Lê a linha de pedido e os cabeçalhos (até a linha vazia). */
    private fun readHead(input: InputStream): String {
        val buf = ByteArrayOutputStream()
        var a = 0
        var b = 0
        var c = 0
        var d = 0
        while (buf.size() < MAX_HEAD) {
            val x = input.read()
            if (x < 0) break
            buf.write(x)
            a = b; b = c; c = d; d = x
            if (a == 13 && b == 10 && c == 13 && d == 10) break
        }
        return String(buf.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun readBody(input: InputStream, len: Int): ByteArray {
        val body = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(body, off, len - off)
            if (n < 0) break
            off += n
        }
        return body.copyOf(off)
    }

    private fun send(out: OutputStream, status: Int, type: String, body: ByteArray) {
        val reason = PainelHttpRules.reasonPhrase(status)
        val head = "HTTP/1.1 $status $reason\r\n" +
            "Content-Type: $type\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }

    companion object {
        const val PORT = 8080
        private const val SOCKET_TIMEOUT_MS = 5_000
        private const val MAX_CLIENT_THREADS = 12
        private const val MAX_HEAD = 16_384
        private const val MAX_BODY = 300_000
        /** Dados do carro vindos do celular (abastecimentos, histórico do tanque, viagens da Saúde). */
        private const val MAX_SYNC_BODY = 3_000_000
        private const val MAX_PENDING = 5

        /** Botões do painel que o celular executa (ver PainelLink.execute). */
        private val COMANDOS = setOf(
            "musica.playpause", "musica.next", "musica.prev",
            "radio.playpause", "radio.next", "radio.prev",
            "abastecer", "musica.buscar", "manutencao.feito", "diag.lerFalhas", "ajuste.sol", "ajuste.direcao", "ajuste.combustivel", "ajuste.calibracao", "ajuste.preco", "ajuste.eficiencia", "ajuste.carro", "voz.ouvir", "pendente.cancelar", "mapa.abrir", "mapa.rota", "mapa.limpar", "posto.localizar", "nuvem.sincronizar", "abastecimento.apagar", "abastecimento.editar", "ajuste.calibrarPeloCarro", "trajeto.zerar", "ajuste.tanque", "ajuste.nivelTanque",
        )
        /** Ajustes que mudam as preferências deste multimídia (mapa, música, voz, lugares, rádio ao ligar). */
        private val TECLAS_DE_MUSICA = setOf("musica.playpause", "musica.next", "musica.prev")
        private val AJUSTES_LOCAIS = setOf(
            "ajuste.mapa", "ajuste.mapaAA", "ajuste.musica", "ajuste.voz", "ajuste.vozOuvir", "ajuste.velocidade", "ajuste.tom",
            "ajuste.continuar", "ajuste.lugarRemover", "atualizacao.verificar", "atualizacao.instalar",
            "sistema.notificacoes", "sistema.sobrepor", "ajuste.flutuante", "ajuste.flutuanteItem", "ajuste.flutuanteTamanho", "ajuste.flutuanteTestar", "ajuste.continuarMapa", "ajuste.abrirSozinho", "ajuste.carroFixo", "ajuste.leitor",
        )
        private const val VALIDADE_MS = 20_000L
        /** Fila de comandos (instante, JSON) esperando o próximo envio do celular. */
        private val pending = ConcurrentLinkedQueue<Pair<Long, String>>()

        /** Adiciona comando à fila mantendo o limite de [MAX_PENDING] de forma atômica. */
        private fun enqueueCommand(cmdJson: String) {
            synchronized(pending) {
                pending.add(System.currentTimeMillis() to cmdJson)
                while (pending.size > MAX_PENDING) pending.poll()
            }
        }

        /** Drena os comandos válidos dentro da janela de expiração [VALIDADE_MS]. */
        private fun drainValidCommands(): JSONArray {
            val cmds = JSONArray()
            val agora = System.currentTimeMillis()
            synchronized(pending) {
                while (true) {
                    val item = pending.poll() ?: break
                    // Comando velho (celular estava desligado) não vale: abastecimento não entra depois.
                    if (agora - item.first <= VALIDADE_MS) cmds.put(JSONObject(item.second))
                }
            }
            return cmds
        }

        /** Confere o pedido antes de guardar: ação conhecida e, no abastecimento, valores plausíveis. */
        private fun comandoValido(o: JSONObject): Boolean {
            val acao = o.optString("acao")
            if (acao !in COMANDOS) return false
            if (acao == "diag.lerFalhas" || acao == "pendente.cancelar" || acao == "mapa.abrir" || acao == "mapa.limpar" || acao == "nuvem.sincronizar") return true
            if (acao == "mapa.rota") return o.optString("texto").isNotBlank() && o.optString("texto").length <= 150
            if (acao == "ajuste.sol" || acao == "voz.ouvir" || acao == "posto.localizar") return true
            if (acao == "ajuste.combustivel") return o.optString("valor") in setOf("E30", "E32", "ETANOL")
            if (acao == "ajuste.calibracao" || acao == "ajuste.preco" || acao == "ajuste.eficiencia") return o.has("valor")
            if (acao == "ajuste.carro") return o.optString("valor").isNotBlank()
            if (acao == "ajuste.direcao") return o.optString("valor") in setOf("AUTO", "ALWAYS_FULL", "ALWAYS_SIMPLE")
            if (acao == "manutencao.feito") return o.optString("id").isNotBlank() && o.optString("id").length <= 40
            if (acao == "musica.buscar") return o.optString("texto").isNotBlank() && o.optString("texto").length <= 100
            if (acao == "ajuste.calibrarPeloCarro") return o.optDouble("valor", Double.NaN).let { it.isFinite() && it in 2.0..40.0 }
            if (acao == "ajuste.nivelTanque") return o.optDouble("percentual", Double.NaN).let { it.isFinite() && it in 0.0..100.0 }
            if (acao == "abastecimento.apagar") return o.optLong("id") > 0
            if (acao == "abastecimento.editar") {
                val litros = o.optDouble("litros", Double.NaN)
                val preco = o.optDouble("preco", Double.NaN)
                return o.optLong("id") > 0 &&
                    (o.isNull("litros") || !o.has("litros") || (litros.isFinite() && litros in 0.5..200.0)) &&
                    (o.isNull("preco") || !o.has("preco") || (preco.isFinite() && preco in 1.0..30.0)) &&
                    o.optString("posto").length <= 100
            }
            if (acao != "abastecer") return true
            if (o.optString("posto").length > 100 || o.optString("endereco").length > 200) return false
            val preco = o.optDouble("preco", Double.NaN)
            val litros = o.optDouble("litros", Double.NaN)
            val valor = o.optDouble("valor", Double.NaN)
            val precoOk = preco.isFinite() && preco in 1.0..30.0
            val quantidadeOk = (litros.isFinite() && litros in 0.5..200.0) || (valor.isFinite() && valor in 1.0..2000.0)
            return precoOk && quantidadeOk
        }

        /** Endereços IPv4 deste aparelho, sem o loopback (ex.: 10.12.38.252). */
        fun addresses(): List<String> = try {
            Collections.list(NetworkInterface.getNetworkInterfaces())
                .flatMap { Collections.list(it.inetAddresses) }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress }
                .mapNotNull { it.hostAddress }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
