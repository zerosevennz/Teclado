package com.atalhosgodot

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import rikka.shizuku.Shizuku

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

// Códigos de tecla do Android:
// CTRL_ESQ=113  SHIFT_ESQ=59  A=29  C=31  CIMA=19  BAIXO=20  F2=132
object Atalhos {
    val lista = listOf(
        "Ctrl+A" to "input keycombination 113 29",
        "F2" to "input keyevent 132",
        "Ctrl+↑" to "input keycombination 113 19",
        "Ctrl+↓" to "input keycombination 113 20",
        "Ctrl+Shift+C" to "input keycombination 113 59 31",
        "F12" to "input keyevent 58"
    )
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

    private val aoReceberPermissao =
        Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { atualizar() } }
    private val aoConectar = Shizuku.OnBinderReceivedListener { runOnUiThread { atualizar() } }
    private val aoDesconectar = Shizuku.OnBinderDeadListener { runOnUiThread { atualizar() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

        fun botao(rotulo: String, acao: () -> Unit) {
            coluna.addView(Button(this).apply {
                text = rotulo
                isAllCaps = false
                setOnClickListener { acao() }
            })
        }

        botao("1) Permitir exibir sobre outros apps") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }

        botao("2) Abrir o Shizuku") {
            val i = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (i != null) startActivity(i)
            else Toast.makeText(this, "Shizuku não está instalado", Toast.LENGTH_LONG).show()
        }

        botao("3) Autorizar este app no Shizuku") {
            try {
                if (Shizuku.pingBinder()) Shizuku.requestPermission(1)
                else Toast.makeText(this, "Inicie o Shizuku primeiro", Toast.LENGTH_LONG).show()
            } catch (e: Throwable) {
                Toast.makeText(this, "Erro: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        botao("4) Mostrar botões flutuantes") {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Falta o passo 1", Toast.LENGTH_LONG).show()
            } else {
                startForegroundService(Intent(this, OverlayService::class.java))
            }
        }

        botao("Esconder botões flutuantes") {
            stopService(Intent(this, OverlayService::class.java))
        }

        setContentView(ScrollView(this).apply { addView(coluna) })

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

    private fun atualizar() {
        val sobreposicao = Settings.canDrawOverlays(this)
        val rodando = try { Shizuku.pingBinder() } catch (e: Throwable) { false }
        val autorizado = Shell.pronto()
        status.text = "Exibir sobre outros apps: " + (if (sobreposicao) "OK" else "falta permitir") +
            "\nShizuku rodando: " + (if (rodando) "sim" else "não") +
            "\nShizuku autorizado: " + (if (autorizado) "sim" else "não")
    }
}

class OverlayService : Service() {
    private lateinit var wm: WindowManager
    private var raiz: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, criarNotificacao())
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
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(abrir)
            .build()
    }

    private fun mostrar() {
        wm = getSystemService(WINDOW_SERVICE) as WindowManager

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
            setBackgroundColor(0xCC222222.toInt())
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }

        val teclas = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        for ((rotulo, comando) in Atalhos.lista) {
            teclas.addView(Button(this).apply {
                text = rotulo
                isAllCaps = false
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                setOnClickListener {
                    if (Shell.pronto()) Shell.rodar(this@OverlayService, comando)
                    else Toast.makeText(
                        this@OverlayService, "Shizuku não está ativo", Toast.LENGTH_SHORT
                    ).show()
                }
            }, LinearLayout.LayoutParams(dp(110), dp(44)))
        }

        teclas.addView(Button(this).apply {
            text = "Fechar"
            isAllCaps = false
            textSize = 12f
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setOnClickListener { stopSelf() }
        }, LinearLayout.LayoutParams(dp(110), dp(40)))

        val alca = TextView(this).apply {
            text = "☰ Atalhos"
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }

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
                        teclas.visibility =
                            if (teclas.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        wm.updateViewLayout(coluna, params)
                    }
                }
            }
            true
        }

        coluna.addView(alca)
        coluna.addView(teclas)

        wm.addView(coluna, params)
        raiz = coluna
    }
}
