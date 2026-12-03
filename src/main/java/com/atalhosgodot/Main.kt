package com.atalhosgodot

import android.app.Activity
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import rikka.shizuku.Shizuku

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

@Suppress("DEPRECATION")
fun Context.overlayRodando(): Boolean {
    val servicos = getSystemService(ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
    return servicos.any { it.service.className == OverlayService::class.java.name }
}

// Lista de atalhos: guardada como texto, uma linha por botão ("Rótulo;TECLAS").
object Atalhos {
    const val PADRAO = "# Rótulo;Teclas\n" +
        "Ctrl+A;CTRL+A\n" +
        "F2;F2\n" +
        "Ctrl+↑;CTRL+UP\n" +
        "Ctrl+↓;CTRL+DOWN\n" +
        "Ctrl+Shift+C;CTRL+SHIFT+C\n"

    // Nome da tecla -> código de tecla do Android
    private val CODIGOS: Map<String, Int> = buildMap {
        put("CTRL", 113); put("CONTROL", 113)
        put("SHIFT", 59)
        put("ALT", 57)
        put("META", 117); put("WIN", 117)
        for (c in 'A'..'Z') put(c.toString(), 29 + (c - 'A'))
        for (d in 0..9) put(d.toString(), 7 + d)
        for (f in 1..12) put("F$f", 130 + f)
        put("UP", 19); put("CIMA", 19)
        put("DOWN", 20); put("BAIXO", 20)
        put("LEFT", 21); put("ESQUERDA", 21)
        put("RIGHT", 22); put("DIREITA", 22)
        put("ENTER", 66)
        put("ESC", 111); put("ESCAPE", 111)
        put("TAB", 61)
        put("SPACE", 62); put("ESPACO", 62)
        put("BACKSPACE", 67)
        put("DEL", 112); put("DELETE", 112)
        put("HOME", 122); put("END", 123)
        put("PAGEUP", 92); put("PAGEDOWN", 93)
        put("INSERT", 124)
        put("MINUS", 69); put("EQUALS", 70)
        put("LBRACKET", 71); put("RBRACKET", 72)
        put("BACKSLASH", 73); put("SEMICOLON", 74)
        put("APOSTROPHE", 75); put("SLASH", 76)
        put("COMMA", 55); put("PERIOD", 56)
        put("GRAVE", 68)
        put("PLUS", 81); put("MAIS", 81)
    }

    // "CTRL+SHIFT+C" -> "input keycombination 113 59 31" (ou null se houver tecla desconhecida)
    fun converter(teclas: String): String? {
        val nomes = teclas.split("+").map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        if (nomes.isEmpty()) return null
        val codigos = nomes.map { CODIGOS[it] ?: return null }
        return if (codigos.size == 1) {
            "input keyevent ${codigos[0]}"
        } else {
            "input keycombination ${codigos.joinToString(" ")}"
        }
    }

    // Lê o texto e devolve (lista de rótulo->comando, lista de erros)
    fun analisar(texto: String): Pair<List<Pair<String, String>>, List<String>> {
        val itens = mutableListOf<Pair<String, String>>()
        val erros = mutableListOf<String>()
        texto.replace("\uFEFF", "").lines().forEachIndexed { idx, bruto ->
            val linha = bruto.trim()
            if (linha.isEmpty() || linha.startsWith("#")) return@forEachIndexed
            val sep = if (linha.contains(';')) linha.lastIndexOf(';') else linha.lastIndexOf(',')
            if (sep <= 0) {
                erros.add("Linha ${idx + 1}: falta o ; entre o rótulo e as teclas")
                return@forEachIndexed
            }
            val rotulo = linha.substring(0, sep).trim().trim('"').trim()
            val teclas = linha.substring(sep + 1).trim().trim('"').trim()
            if (idx == 0 && teclas.equals("teclas", ignoreCase = true)) return@forEachIndexed
            if (rotulo.isEmpty()) {
                erros.add("Linha ${idx + 1}: rótulo vazio")
                return@forEachIndexed
            }
            val comando = converter(teclas)
            if (comando == null) {
                erros.add("Linha ${idx + 1}: tecla desconhecida em \"$teclas\"")
            } else {
                itens.add(rotulo to comando)
            }
        }
        return itens to erros
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("atalhos", Context.MODE_PRIVATE)

    fun texto(ctx: Context): String = prefs(ctx).getString("lista", PADRAO) ?: PADRAO

    fun salvar(ctx: Context, texto: String) {
        prefs(ctx).edit().putString("lista", texto).apply()
    }

    fun lista(ctx: Context): List<Pair<String, String>> {
        val itens = analisar(texto(ctx)).first
        return if (itens.isEmpty()) analisar(PADRAO).first else itens
    }
}

object Shell {
    private val main = Handler(Looper.getMainLooper())

    fun pronto(): Boolean = try {
        Shizuku.pingBinder() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) {
        false
    }

    fun rodar(ctx: Context, comando: String) {
        val app = ctx.applicationContext
        Thread {
            try {
                val m = Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
                m.isAccessible = true
                val p = m.invoke(null, arrayOf("sh", "-c", comando), null, null) as Process
                val erro = p.errorStream.bufferedReader().readText().trim()
                val codigo = p.waitFor()
                if (codigo != 0) {
                    aviso(app, "Falhou ($codigo): ${erro.take(120)}")
                }
            } catch (e: Throwable) {
                Log.e("AtalhosGodot", "erro", e)
                aviso(app, "Erro: ${e.message}")
            }
        }.start()
    }

    private fun aviso(ctx: Context, msg: String) {
        main.post { Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
    }
}

class MainActivity : Activity() {
    private lateinit var status: TextView
    private var editor: EditText? = null
    private var editando = false

    private val aoReceberPermissao =
        Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { atualizar() } }
    private val aoConectar = Shizuku.OnBinderReceivedListener { runOnUiThread { atualizar() } }
    private val aoDesconectar = Shizuku.OnBinderDeadListener { runOnUiThread { atualizar() } }

    companion object {
        const val PEDIR_IMPORTAR = 41
        const val PEDIR_EXPORTAR = 42
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mostrarPrincipal()

        Shizuku.addBinderReceivedListenerSticky(aoConectar)
        Shizuku.addBinderDeadListener(aoDesconectar)
        Shizuku.addRequestPermissionResultListener(aoReceberPermissao)
    }

    override fun onResume() {
        super.onResume()
        atualizar()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(aoConectar)
        Shizuku.removeBinderDeadListener(aoDesconectar)
        Shizuku.removeRequestPermissionResultListener(aoReceberPermissao)
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (editando) mostrarPrincipal() else super.onBackPressed()
    }

    private fun LinearLayout.botao(rotulo: String, acao: () -> Unit) {
        addView(Button(context).apply {
            text = rotulo
            isAllCaps = false
            setOnClickListener { acao() }
        })
    }

    private fun mostrarPrincipal() {
        editando = false
        editor = null

        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        coluna.addView(TextView(this).apply {
            text = "Atalhos Godot"
            textSize = 24f
        })

        status = TextView(this).apply {
            textSize = 15f
            setPadding(0, dp(12), 0, dp(12))
        }
        coluna.addView(status)

        coluna.botao("1) Permitir exibir sobre outros apps") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }

        coluna.botao("2) Abrir o Shizuku") {
            val i = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (i != null) startActivity(i)
            else Toast.makeText(this, "Shizuku não está instalado", Toast.LENGTH_LONG).show()
        }

        coluna.botao("3) Autorizar este app no Shizuku") {
            try {
                if (Shizuku.pingBinder()) Shizuku.requestPermission(1)
                else Toast.makeText(this, "Inicie o Shizuku primeiro", Toast.LENGTH_LONG).show()
            } catch (e: Throwable) {
                Toast.makeText(this, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        coluna.botao("4) Mostrar botões flutuantes") {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Falta o passo 1", Toast.LENGTH_LONG).show()
            } else {
                startForegroundService(Intent(this, OverlayService::class.java))
            }
        }

        coluna.botao("Esconder botões flutuantes") {
            stopService(Intent(this, OverlayService::class.java))
        }

        coluna.botao("Editar / importar atalhos") { mostrarEditor() }

        setContentView(ScrollView(this).apply { addView(coluna) })
        atualizar()
    }

    private fun mostrarEditor() {
        editando = true

        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        coluna.addView(TextView(this).apply {
            text = "Editar atalhos"
            textSize = 24f
        })

        coluna.addView(TextView(this).apply {
            text = "Uma linha por botão, no formato Rótulo;Teclas\n" +
                "Exemplos: Desfazer;CTRL+Z   ou   Copiar nó;CTRL+SHIFT+C\n" +
                "Separe as teclas com +. Aceitas: CTRL, SHIFT, ALT, A-Z, 0-9, F1-F12, " +
                "UP, DOWN, LEFT, RIGHT, ENTER, ESC, TAB, SPACE, BACKSPACE, DELETE, HOME, END, " +
                "PAGEUP, PAGEDOWN, PLUS.\n" +
                "Linhas que começam com # são ignoradas."
            textSize = 13f
            setPadding(0, dp(8), 0, dp(8))
        })

        val campo = EditText(this).apply {
            setText(Atalhos.texto(this@MainActivity))
            typeface = Typeface.MONOSPACE
            textSize = 14f
            gravity = Gravity.TOP or Gravity.START
            minLines = 8
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(false)
        }
        editor = campo
        coluna.addView(campo)

        coluna.botao("Salvar") { salvarEditor() }

        coluna.botao("Importar de arquivo (.csv / .txt)") {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                },
                PEDIR_IMPORTAR
            )
        }

        coluna.botao("Exportar para arquivo") {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TITLE, "atalhos.txt")
                },
                PEDIR_EXPORTAR
            )
        }

        coluna.botao("Restaurar padrão (depois toque em Salvar)") {
            campo.setText(Atalhos.PADRAO)
        }

        coluna.botao("Voltar") { mostrarPrincipal() }

        setContentView(ScrollView(this).apply { addView(coluna) })
    }

    private fun salvarEditor() {
        val t = editor?.text?.toString() ?: return
        val (itens, erros) = Atalhos.analisar(t)
        if (erros.isNotEmpty()) {
            Toast.makeText(this, erros.take(3).joinToString("\n"), Toast.LENGTH_LONG).show()
            return
        }
        if (itens.isEmpty()) {
            Toast.makeText(this, "Nenhum atalho válido na lista", Toast.LENGTH_LONG).show()
            return
        }
        Atalhos.salvar(this, t)
        if (overlayRodando()) {
            startForegroundService(
                Intent(this, OverlayService::class.java).setAction("RECARREGAR")
            )
        }
        Toast.makeText(this, "Salvo: ${itens.size} atalhos", Toast.LENGTH_SHORT).show()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        try {
            if (requestCode == PEDIR_IMPORTAR) {
                val t = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: return
                editor?.setText(t.replace("\uFEFF", ""))
                Toast.makeText(this, "Arquivo carregado. Confira e toque em Salvar.", Toast.LENGTH_LONG).show()
            } else if (requestCode == PEDIR_EXPORTAR) {
                val t = editor?.text?.toString() ?: Atalhos.texto(this)
                contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(t) }
                Toast.makeText(this, "Arquivo exportado", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Throwable) {
            Toast.makeText(this, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun atualizar() {
        val sobreposicao = Settings.canDrawOverlays(this)
        val rodando = try { Shizuku.pingBinder() } catch (e: Throwable) { false }
        val autorizado = Shell.pronto()
        status.text = "Exibir sobre outros apps: " + (if (sobreposicao) "OK" else "falta permitir") +
            "\nShizuku rodando: " + (if (rodando) "sim" else "não") +
            "\nShizuku autorizado: " + (if (autorizado) "sim" else "não")
    }
}

// Cores do Material You (Android 12+). Em versões antigas usa uma paleta roxa padrão.
class Paleta(ctx: Context) {
    private val escuro =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    private val dinamica = Build.VERSION.SDK_INT >= 31

    private fun c(ctx: Context, resClaro: Int, resEscuro: Int, padClaro: Int, padEscuro: Int): Int =
        if (dinamica) ctx.getColor(if (escuro) resEscuro else resClaro)
        else if (escuro) padEscuro else padClaro

    val superficie = c(
        ctx, android.R.color.system_neutral1_50, android.R.color.system_neutral1_900,
        0xFFFFFBFE.toInt(), 0xFF1C1B1F.toInt()
    )
    val sobreSuperficie = c(
        ctx, android.R.color.system_neutral1_900, android.R.color.system_neutral1_100,
        0xFF1C1B1F.toInt(), 0xFFE6E1E5.toInt()
    )
    val barra = c(
        ctx, android.R.color.system_neutral2_400, android.R.color.system_neutral2_400,
        0xFF79747E.toInt(), 0xFF938F99.toInt()
    )
    val botao = c(
        ctx, android.R.color.system_accent1_100, android.R.color.system_accent1_700,
        0xFFEADDFF.toInt(), 0xFF4F378B.toInt()
    )
    val sobreBotao = c(
        ctx, android.R.color.system_accent1_900, android.R.color.system_accent1_100,
        0xFF21005D.toInt(), 0xFFEADDFF.toInt()
    )
    val fechar = c(
        ctx, android.R.color.system_accent3_100, android.R.color.system_accent3_700,
        0xFFFFD8E4.toInt(), 0xFF633B48.toInt()
    )
    val sobreFechar = c(
        ctx, android.R.color.system_accent3_900, android.R.color.system_accent3_100,
        0xFF31111D.toInt(), 0xFFFFD8E4.toInt()
    )
}

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var raiz: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, criarNotificacao())
        if (intent?.action == "RECARREGAR") {
            raiz?.let { try { wm.removeView(it) } catch (e: Throwable) { } }
            raiz = null
        }
        if (raiz == null) mostrar()
        return START_STICKY
    }

    override fun onDestroy() {
        raiz?.let { try { wm.removeView(it) } catch (e: Throwable) { } }
        raiz = null
        super.onDestroy()
    }

    private fun criarNotificacao(): Notification {
        val canal = "atalhos"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(canal, "Botões flutuantes", NotificationManager.IMPORTANCE_LOW)
        )
        val abrir = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, canal)
            .setContentTitle("Atalhos Godot ativos")
            .setContentText("Toque para abrir o app")
            .setSmallIcon(R.drawable.ic_tile)
            .setContentIntent(abrir)
            .build()
    }

    private fun estilizar(b: Button, fundo: Int, texto: Int) {
        b.isAllCaps = false
        b.textSize = 13f
        b.setTextColor(texto)
        b.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        b.minWidth = 0
        b.minimumWidth = 0
        b.minHeight = 0
        b.minimumHeight = 0
        b.stateListAnimator = null
        b.setPadding(dp(8), 0, dp(8), 0)
        val forma = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(fundo)
        }
        val corOnda = (texto and 0x00FFFFFF) or 0x33000000
        b.background = RippleDrawable(ColorStateList.valueOf(corOnda), forma, null)
    }

    private fun mostrar() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val p = Paleta(this)
        val medio = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(120)
        }

        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor((p.superficie and 0x00FFFFFF) or (0xF2 shl 24))
            }
            setPadding(dp(8), dp(4), dp(8), dp(8))
            minimumWidth = dp(136)
        }

        val teclas = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun medidas() = LinearLayout.LayoutParams(dp(120), dp(44)).apply {
            setMargins(0, dp(3), 0, dp(3))
        }

        for ((rotulo, comando) in Atalhos.lista(this)) {
            val b = Button(this).apply {
                text = rotulo
                setOnClickListener {
                    if (Shell.pronto()) Shell.rodar(this@OverlayService, comando)
                    else Toast.makeText(
                        this@OverlayService, "Shizuku não está ativo", Toast.LENGTH_SHORT
                    ).show()
                }
            }
            estilizar(b, p.botao, p.sobreBotao)
            teclas.addView(b, medidas())
        }

        val fechar = Button(this).apply {
            text = "Fechar"
            setOnClickListener { stopSelf() }
        }
        estilizar(fechar, p.fechar, p.sobreFechar)
        teclas.addView(fechar, medidas())

        // Se houver muitos botões, a lista rola em vez de sair da tela
        val alturaMax = (resources.displayMetrics.heightPixels * 0.6).toInt()
        val rolagem = object : ScrollView(this) {
            override fun onMeasure(larg: Int, alt: Int) {
                super.onMeasure(
                    larg,
                    View.MeasureSpec.makeMeasureSpec(alturaMax, View.MeasureSpec.AT_MOST)
                )
            }
        }
        rolagem.addView(teclas)

        // Alça: arraste para mover, toque para recolher/abrir
        val alca = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        alca.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat()
                setColor(p.barra)
            }
        }, LinearLayout.LayoutParams(dp(32), dp(4)))
        alca.addView(TextView(this).apply {
            text = "Atalhos"
            setTextColor(p.sobreSuperficie)
            textSize = 12f
            maxLines = 1
            typeface = medio
            setPadding(0, dp(4), 0, 0)
        })

        var toqueX = 0f
        var toqueY = 0f
        var iniX = 0
        var iniY = 0
        var moveu = false

        alca.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    toqueX = e.rawX
                    toqueY = e.rawY
                    iniX = params.x
                    iniY = params.y
                    moveu = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - toqueX).toInt()
                    val dy = (e.rawY - toqueY).toInt()
                    if (abs(dx) > dp(6) || abs(dy) > dp(6)) moveu = true
                    if (moveu) {
                        params.x = iniX + dx
                        params.y = iniY + dy
                        wm.updateViewLayout(coluna, params)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moveu) {
                        rolagem.visibility =
                            if (rolagem.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        wm.updateViewLayout(coluna, params)
                    }
                }
            }
            true
        }

        coluna.addView(
            alca,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        coluna.addView(rolagem)

        wm.addView(coluna, params)
        raiz = coluna
    }
}
