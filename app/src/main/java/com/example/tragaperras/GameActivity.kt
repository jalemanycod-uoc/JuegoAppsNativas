package com.example.tragaperras

import android.Manifest
import android.content.AsyncQueryHandler
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.icu.text.SimpleDateFormat
import android.icu.util.TimeZone
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.cardview.widget.CardView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.firebase.database.ValueEventListener
import io.reactivex.rxjava3.disposables.CompositeDisposable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.util.Date
import kotlin.concurrent.thread

import java.util.Locale

class GameActivity : AppCompatActivity() {

    private var balance = GameRules.INITIAL_BALANCE
    private var selectedBet = 10
    private var playerName = "Jugador"

    private val slotMachine = SlotMachineEngine()
    private val reelAnimator = ReelAnimator()

    private lateinit var repository: GameRepository
    private val disposables = CompositeDisposable()

    // Helpers para ubicación y notificaciones
    private lateinit var locationHelper: LocationHelper
    private lateinit var notificationHelper: NotificationHelper

    // Helper y estado para Firebase Realtime Database (Parte 2 y Parte 3)
    private lateinit var firebaseHelper: FirebaseHelper
    private var commonPotListener: ValueEventListener? = null
    private var currentSpinSaved = false
    private var pendingCommonPotToSave = 0
    private var lastCommonPotWon = 0
    private var activeDialogBalanceView: TextView? = null
    private var activeDialogPotView: TextView? = null

    // Tiempo de inicio de la tirada
    private var spinStartTime: Long = 0L

    private lateinit var tvBalance: TextView
    private lateinit var tvCommonPot: TextView
    private lateinit var reelArea: View
    private lateinit var ivReel1: ReelView
    private lateinit var ivReel2: ReelView
    private lateinit var ivReel3: ReelView
    private lateinit var btnMachine: ImageView

    private var resultScrim: View? = null

    // Blanco en reposo; rojo al gastar/perder; verde al ganar saldo neto.
    private val balanceNeutralColor = Color.parseColor("#FFFFFF")
    private val balanceNegativeColor = Color.parseColor("#E55252")
    private val balancePositiveColor = Color.parseColor("#76D65B")

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            val locationGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (locationGranted) {
                locationHelper.getCurrentLocation { _, _ -> }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_game)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(
                systemBars.left,
                systemBars.top,
                systemBars.right,
                systemBars.bottom
            )
            insets
        }

        val yermoToolbar = findViewById<androidx.appcompat.widget.Toolbar>(R.id.toolbar)
        setSupportActionBar(yermoToolbar)
        YermoOverflowMenu.install(this, yermoToolbar, R.id.menu_play)

        val nameFromWelcome = intent.getStringExtra("playerName")
        if (!nameFromWelcome.isNullOrBlank()) {
            playerName = nameFromWelcome
        }
        supportActionBar?.title = resources.getString(R.string.game_name, playerName)

        locationHelper = LocationHelper(this)
        notificationHelper = NotificationHelper(this)
        firebaseHelper = FirebaseHelper()

        // Calentar el proveedor de ubicación y guardar en caché
        locationHelper.getCurrentLocation { _, _ -> }

        requestRequiredPermissions()

        tvBalance = findViewById(R.id.tvBalance)
        tvCommonPot = findViewById(R.id.tvCommonPot)
        reelArea = findViewById(R.id.reelArea)
        ivReel1 = findViewById(R.id.ivReel1)
        ivReel2 = findViewById(R.id.ivReel2)
        ivReel3 = findViewById(R.id.ivReel3)
        btnMachine = findViewById(R.id.btnMachine)
        // No dejar apostar antes de recuperar el saldo real de SQLite.
        btnMachine.isEnabled = false
        val rgBets = findViewById<RadioGroup>(R.id.rgBets)

        updateBalanceNeutral()
        repository = GameRepository(this)

        disposables.add(
            repository.getBalance().subscribe(
                { savedBalance ->
                    balance = savedBalance
                    updateBalanceNeutral()
                    if (balance < GameRules.VALID_BETS.min()) {
                        showGameOverDialog()
                    } else {
                        btnMachine.isEnabled = true
                    }
                },
                {
                    Toast.makeText(this, resources.getString(R.string.error_balance), Toast.LENGTH_SHORT).show()
                }
            )
        )

        rgBets.setOnCheckedChangeListener { _, checkedId ->
            SoundManager.playEffect(this, R.raw.clic)
            when (checkedId) {
                R.id.rbBet10 -> onBetSelected(10)
                R.id.rbBet25 -> onBetSelected(25)
                R.id.rbBet50 -> onBetSelected(50)
            }
        }

        btnMachine.setOnClickListener {
            if (!btnMachine.isEnabled) return@setOnClickListener
            UiAnimations.pressMachineButton(btnMachine) {
                onMachineButtonPressed()
            }
        }

        checkNotificationIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        checkNotificationIntent(intent)
    }

    private fun checkNotificationIntent(intent: Intent?) {
        if (intent?.hasExtra(NotificationHelper.EXTRA_RESOLUTION_TIME) == true) {
            val durationSeconds = intent.getDoubleExtra(NotificationHelper.EXTRA_RESOLUTION_TIME, 0.0)
            intent.removeExtra(NotificationHelper.EXTRA_RESOLUTION_TIME)
            val formattedTime = String.format(Locale.getDefault(), "%.2f", durationSeconds)
            AlertDialog.Builder(this)
                .setTitle(R.string.resolution_time_title)
                .setMessage(getString(R.string.resolution_time_message, formattedTime))
                .setPositiveButton(R.string.dialog_ok, null)
                .show()
        }
    }

    private fun requestRequiredPermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
            permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }

        if (permissions.isNotEmpty()) {
            requestPermissionLauncher.launch(permissions.toTypedArray())
        }
    }

    override fun onResume() {
        super.onResume()
        // Música de la partida ( es otra diferente a la del menú)
        SoundManager.playMusic(this, R.raw.musica_partida)
    }

    // Se avisa a SoundManager que esta pantalla empieza a verse y se escucha el bote común
    override fun onStart() {
        super.onStart()
        SoundManager.screenStarted()
        if (commonPotListener == null) {
            commonPotListener = firebaseHelper.observeCommonPot { pot ->
                tvCommonPot.text = getString(R.string.common_pot_label, pot)
            }
        }
    }

    // Se avisa a SoundManager que esta pantalla deja de verse y se detiene la escucha del bote común
    override fun onStop() {
        super.onStop()
        SoundManager.screenStopped()
        // Si se sale mientras giran los rodillos, que no se quede sonando
        SoundManager.stopSpin()
        commonPotListener?.let {
            firebaseHelper.removeCommonPotObserver(it)
            commonPotListener = null
        }
    }

    fun onBetSelected(bet: Int) {
        selectedBet = bet
    }

    fun onMachineButtonPressed() {
        if (selectedBet > balance) {
            Toast.makeText(this, resources.getString(R.string.insufficient_funds_bet), Toast.LENGTH_SHORT).show()
            UiAnimations.shake(btnMachine)
            return
        }

        btnMachine.isEnabled = false
        // Empieza el sonido de los rodillos girando
        SoundManager.playSpin(this)

        spinStartTime = System.currentTimeMillis()

        var currentLat: Double? = null
        var currentLng: Double? = null

        // Capturar la ubicación en paralelo sin bloquear la animación
        locationHelper.getCurrentLocation { lat, lng ->
            currentLat = lat
            currentLng = lng
        }

        // Previsualización: se descuenta visualmente la apuesta, sin cambiar
        // el saldo real hasta que se obtiene el resultado de SlotMachineEngine.
        updateBalanceDisplay(balance - selectedBet, balanceNegativeColor)

        val result = slotMachine.spin(selectedBet, balance)
            .copy(playerName = playerName)

        reelAnimator.animateReel(ivReel1, result.reel1, 1400L) { }
        reelAnimator.animateReel(ivReel2, result.reel2, 1900L) { }
        reelAnimator.animateReel(ivReel3, result.reel3, 2500L) {
            // El último rodillo se ha parado: se para el sonido de giro
            SoundManager.stopSpin()
            val durationSeconds = (System.currentTimeMillis() - spinStartTime) / 1000.0

            var locationProcessed = false
            val handler = Handler(Looper.getMainLooper())
            val timeoutRunnable = Runnable {
                if (!locationProcessed) {
                    locationProcessed = true
                    val resolvedLat = currentLat ?: locationHelper.lastKnownLatitude
                    val resolvedLng = currentLng ?: locationHelper.lastKnownLongitude
                    val finalResult = result.copy(latitude = resolvedLat, longitude = resolvedLng)
                    reelArea.postDelayed({
                        currentSpinSaved = false
                        pendingCommonPotToSave = 0
                        lastCommonPotWon = 0
                        renderResult(finalResult, durationSeconds)
                        saveResult(finalResult)
                    }, 750L)
                }
            }
            handler.postDelayed(timeoutRunnable, 2000L)

            locationHelper.getCurrentLocation { lat, lng ->
                if (!locationProcessed) {
                    locationProcessed = true
                    handler.removeCallbacks(timeoutRunnable)
                    val resolvedLat = lat ?: currentLat ?: locationHelper.lastKnownLatitude
                    val resolvedLng = lng ?: currentLng ?: locationHelper.lastKnownLongitude
                    val finalResult = result.copy(latitude = resolvedLat, longitude = resolvedLng)
                    reelArea.postDelayed({
                        currentSpinSaved = false
                        pendingCommonPotToSave = 0
                        lastCommonPotWon = 0
                        renderResult(finalResult, durationSeconds)
                        saveResult(finalResult)
                    }, 750L)
                }
            }
        }
    }

    private fun saveResult(result: GameResult) {
        disposables.add(
            repository.saveSpin(result).subscribe(
                {
                    currentSpinSaved = true
                    if (pendingCommonPotToSave > 0) {
                        pendingCommonPotToSave = 0
                        persistCurrentBalance()
                    }
                },
                {
                    Toast.makeText(
                        this, resources.getString(R.string.error_saving_history), Toast.LENGTH_LONG
                    ).show()
                }
            )
        )
    }

    private fun persistCurrentBalance() {
        if (isDestroyed) {
            val updatedBalance = balance
            thread { DatabaseHelper(applicationContext).updateBalance(updatedBalance) }
            return
        }
        disposables.add(
            repository.saveBalance(balance).subscribe(
                { },
                {
                    Toast.makeText(
                        this, resources.getString(R.string.error_saving_history), Toast.LENGTH_LONG
                    ).show()
                }
            )
        )
    }

    private fun handleVictoryFirebase() {
        // Parte 2: Registrar victoria en segundo plano bajo victorias/{playerId}
        firebaseHelper.recordVictory()

        // Parte 3: Reclamar de forma atómica el bote común acumulado y resetearlo a 0
        firebaseHelper.claimCommonPot { potWon ->
            if (potWon > 0) {
                balance += potWon
                lastCommonPotWon = potWon

                if (!isFinishing && !isDestroyed) {
                    updateBalanceDisplay(balance, balancePositiveColor)
                    activeDialogBalanceView?.text =
                        resources.getString(R.string.history_balance_p2, balance)
                    activeDialogPotView?.apply {
                        text = getString(R.string.common_pot_won_message, potWon)
                        visibility = View.VISIBLE
                    }
                    Toast.makeText(
                        this,
                        getString(R.string.common_pot_won_message, potWon),
                        Toast.LENGTH_LONG
                    ).show()
                }

                if (currentSpinSaved) {
                    persistCurrentBalance()
                } else {
                    pendingCommonPotToSave = potWon
                }
            }
        }
    }

    fun renderResult(result: GameResult, durationSeconds: Double = 0.0) {
        val previousBalance = balance
        balance = result.balanceAfter

        // Verde solo si el saldo final supera al anterior a la tirada.
        val color = when {
            balance > previousBalance -> balancePositiveColor
            balance < previousBalance -> balanceNegativeColor
            else -> balanceNeutralColor
        }
        updateBalanceDisplay(balance, color)

        when (result.outcome) {
            Outcome.JACKPOT -> {
                notificationHelper.sendVictoryNotification(durationSeconds)
                handleVictoryFirebase()
                SoundManager.playEffect(this, R.raw.jackpot)
                UiAnimations.jackpotPulse(ivReel1)
                UiAnimations.jackpotPulse(ivReel2)
                UiAnimations.jackpotPulse(ivReel3)
                reelArea.postDelayed({ showResultDialog(result) }, 500L)
            }

            Outcome.WIN -> {
                notificationHelper.sendVictoryNotification(durationSeconds)
                handleVictoryFirebase()
                // Salen tres iguales? Al quitar los repetidos, queda un solo símbolo
                val symbols = listOf(result.reel1, result.reel2, result.reel3)
                val threeOfAKind = symbols.distinct().size == 1
                if (threeOfAKind) {
                    SoundManager.playEffect(this, R.raw.tres_iguales)
                } else {
                    SoundManager.playEffect(this, R.raw.monedas)
                }
                animateWinningReels(result)
                reelArea.postDelayed({ showResultDialog(result) }, 400L)
            }

            Outcome.LOSS -> {
                // Parte 3: Sumar la apuesta perdida al bote común en Firebase
                firebaseHelper.addBetToCommonPot(result.bet)
                UiAnimations.shake(tvBalance)
                if (balance < GameRules.VALID_BETS.min()) {
                    // Se ha quedado sin fichas (sonido de perder la partida)
                    SoundManager.playEffect(this, R.raw.perder_partida)
                    reelArea.postDelayed({ showGameOverDialog(result) }, 350L)
                } else {
                    // Sin premio (sonido de perder)
                    SoundManager.playEffect(this, R.raw.perder)
                    reelArea.postDelayed({ showResultDialog(result) }, 350L)
                }
            }
        }
    }

    private fun animateWinningReels(result: GameResult) {
        if (result.reel1 == result.reel2) {
            UiAnimations.pulseWin(ivReel1)
            UiAnimations.pulseWin(ivReel2)
        }
        if (result.reel1 == result.reel3) {
            UiAnimations.pulseWin(ivReel1)
            UiAnimations.pulseWin(ivReel3)
        }
        if (result.reel2 == result.reel3) {
            UiAnimations.pulseWin(ivReel2)
            UiAnimations.pulseWin(ivReel3)
        }
    }

    private fun showResultDialog(result: GameResult) {
        val view = LayoutInflater.from(this)
            .inflate(R.layout.dialog_result_p2, null)

        val tvTitle = view.findViewById<TextView>(R.id.tvResultTitle)
        val tvMessage = view.findViewById<TextView>(R.id.tvResultMessage)
        val tvCommonPotWon = view.findViewById<TextView>(R.id.tvCommonPotWon)
        val tvDialogBalance = view.findViewById<TextView>(R.id.tvResultBalance)
        val ivResult1 = view.findViewById<ImageView>(R.id.ivResult1)
        val ivResult2 = view.findViewById<ImageView>(R.id.ivResult2)
        val ivResult3 = view.findViewById<ImageView>(R.id.ivResult3)
        val btnPrimary = view.findViewById<Button>(R.id.btnResultPrimary)
        val btnSecondary = view.findViewById<Button>(R.id.btnResultSecondary)
        val btnScreenshot = view.findViewById<Button>(R.id.button_screenshot)
        val btnCalendar = view.findViewById<Button>(R.id.button_calendar)



        btnSecondary.visibility = View.GONE
        ivResult1.setImageResource(drawableFor(result.reel1))
        ivResult2.setImageResource(drawableFor(result.reel2))
        ivResult3.setImageResource(drawableFor(result.reel3))
        tvDialogBalance.text = resources.getString(R.string.history_balance_p2, balance)

        if ((result.outcome == Outcome.WIN || result.outcome == Outcome.JACKPOT) && lastCommonPotWon > 0) {
            tvCommonPotWon.text = getString(R.string.common_pot_won_message, lastCommonPotWon)
            tvCommonPotWon.visibility = View.VISIBLE
        } else {
            tvCommonPotWon.visibility = View.GONE
        }

        activeDialogBalanceView = tvDialogBalance
        activeDialogPotView = tvCommonPotWon




        when (result.outcome) {
            Outcome.JACKPOT -> {
                tvTitle.text = resources.getString(R.string.history_jackpot_p2)
                tvMessage.text = resources.getString(R.string.win_count, result.prize)
            }
            Outcome.WIN -> {
                val threeOfAKind = listOf(
                    result.reel1,
                    result.reel2,
                    result.reel3
                ).distinct().size == 1
                tvTitle.text = if (threeOfAKind) resources.getString(R.string.prize_three) else resources.getString(R.string.prize_two)
                tvMessage.text = resources.getString(R.string.win_count, result.prize)
            }
            Outcome.LOSS -> {
                tvTitle.text = resources.getString(R.string.no_prize)
                tvMessage.text = resources.getString(R.string.defeat_message, selectedBet)
            }
        }

        btnPrimary.text = resources.getString(R.string.try_again)

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()

        dialog.setCancelable(false)

        configureResultDialog(dialog)

        btnPrimary.setOnClickListener {
            SoundManager.playEffect(this, R.raw.clic)
            dialog.dismiss()
            updateBalanceNeutral()
            btnMachine.isEnabled = true
        }
        btnScreenshot.setOnClickListener {
            SoundManager.playEffect(this, R.raw.clic)
            val targetView = dialog.window?.decorView?.rootView ?: window.decorView.rootView
            val bitmap = getScreenShotFromView(targetView)
            lifecycleScope.launch(Dispatchers.IO) {
                if (bitmap != null) {
                    saveMediaToStorage(bitmap)
                }
            }
        }
        btnCalendar.setOnClickListener{
            thread { addWinToCalendar(tvTitle.text.toString()) }
        }
        dialog.show()
    }
    private fun getScreenShotFromView(v: View): Bitmap? {
        // create a bitmap object
        var screenshot: Bitmap? = null
        try {

            screenshot = Bitmap.createBitmap(v.measuredWidth, v.measuredHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(screenshot)
            v.draw(canvas)
        } catch (e: Exception) {

        }
        return screenshot
    }


    private suspend fun saveMediaToStorage(bitmap: Bitmap) {

        val filename = "${System.currentTimeMillis()}.jpg"


        var fos: OutputStream? = null

               if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                this.contentResolver?.also { resolver ->
                val contentValues = ContentValues().apply {

                    put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpg")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES)
                }

                val imageUri: Uri? = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)

                fos = imageUri?.let { resolver.openOutputStream(it) }
            }
        } else {
            val imagesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val image = File(imagesDir, filename)
            fos = FileOutputStream(image)
        }

        fos?.use {
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, it)
            withContext(Dispatchers.Main) {
                Toast.makeText(this@GameActivity, R.string.saved_gallery, Toast.LENGTH_SHORT).show()
            }
        }
    }
    private fun addWinToCalendar(win: String){
        try {
            val mIntent = Intent(Intent.ACTION_EDIT).apply {
                type = "vnd.android.cursor.item/event"
                putExtra("beginTime", System.currentTimeMillis())
                putExtra("time", true)
                putExtra("rule", "FREQ=YEARLY")
                putExtra("endTime", System.currentTimeMillis())
                putExtra("title", win)
            }
            if (mIntent.resolveActivity(packageManager) != null) {
                startActivity(mIntent)
            }
        } catch (_: Exception) {
        }
    }

    private fun showGameOverDialog(lastResult: GameResult? = null) {
        btnMachine.isEnabled = false
        updateBalanceDisplay(balance, balanceNegativeColor)

        val view = LayoutInflater.from(this)
            .inflate(R.layout.dialog_result_p2, null)

        val tvTitle = view.findViewById<TextView>(R.id.tvResultTitle)
        val tvMessage = view.findViewById<TextView>(R.id.tvResultMessage)
        val tvDialogBalance = view.findViewById<TextView>(R.id.tvResultBalance)
        val ivResult1 = view.findViewById<ImageView>(R.id.ivResult1)
        val ivResult2 = view.findViewById<ImageView>(R.id.ivResult2)
        val ivResult3 = view.findViewById<ImageView>(R.id.ivResult3)
        val btnPrimary = view.findViewById<Button>(R.id.btnResultPrimary)
        val btnSecondary = view.findViewById<Button>(R.id.btnResultSecondary)

        tvTitle.text = resources.getString(R.string.game_ended)
        tvMessage.text = resources.getString(R.string.insufficient_funds)
        tvDialogBalance.text = resources.getString(R.string.history_balance_p2, balance)

        if (lastResult != null) {
            ivResult1.setImageResource(drawableFor(lastResult.reel1))
            ivResult2.setImageResource(drawableFor(lastResult.reel2))
            ivResult3.setImageResource(drawableFor(lastResult.reel3))
        } else {
            ivResult1.visibility = View.GONE
            ivResult2.visibility = View.GONE
            ivResult3.visibility = View.GONE
        }

        btnPrimary.text = resources.getString(R.string.restart)
        btnSecondary.text = resources.getString(R.string.exit)
        btnSecondary.visibility = View.VISIBLE

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()

        dialog.setCancelable(false)

        configureResultDialog(dialog)

        btnPrimary.setOnClickListener {
            SoundManager.playEffect(this, R.raw.clic)
            btnPrimary.isEnabled = false
            // startNewGame actualiza tanto saldo como número de partida en SQLite.
            disposables.add(
                repository.startNewGame().subscribe(
                    {
                        balance = GameRules.INITIAL_BALANCE
                        updateBalanceNeutral()
                        dialog.dismiss()
                        btnMachine.isEnabled = true
                    },
                    {
                        btnPrimary.isEnabled = true
                        Toast.makeText(this, resources.getString(R.string.error_restart), Toast.LENGTH_LONG).show()
                    }
                )
            )
        }

        btnSecondary.setOnClickListener {
            SoundManager.playEffect(this, R.raw.clic)
            dialog.dismiss()
            val intent = Intent(this, MainActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            startActivity(intent)
            finish()
        }

        dialog.show()
    }


    /**
     * Un fondo negro real, añadido al contenido del juego, garantiza que
     * se vea oscurecido incluso cuando un tema del sistema ignora el dim del diálogo.
     * El diálogo vive en otra Window, por lo que siempre se dibuja por encima.
     */
    private fun showResultScrim() {
        if (resultScrim != null) return
        val content = findViewById<ViewGroup>(android.R.id.content)
        val scrim = View(this).apply {
            setBackgroundColor(Color.parseColor("#D9000000"))
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.addView(
            scrim,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        resultScrim = scrim
    }

    private fun clearResultScrim() {
        val scrim = resultScrim ?: return
        (scrim.parent as? ViewGroup)?.removeView(scrim)
        resultScrim = null
    }

    private fun configureResultDialog(dialog: AlertDialog) {
        dialog.setOnShowListener {
            showResultScrim()
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                val params = attributes
                params.dimAmount = 0.40f
                attributes = params
            }
        }
        dialog.setOnDismissListener {
            activeDialogBalanceView = null
            activeDialogPotView = null
            clearResultScrim()
        }
    }

    private fun updateBalanceNeutral() {
        updateBalanceDisplay(balance, balanceNeutralColor)
    }

    private fun updateBalanceDisplay(amount: Int, color: Int) {
        tvBalance.text = resources.getString(R.string.history_balance_p2, amount)
        tvBalance.setTextColor(color)
    }

    private fun drawableFor(symbol: Symbol): Int = when (symbol) {
        Symbol.GAS_MASK -> R.drawable.gas_mask
        Symbol.RADIOACTIVE -> R.drawable.radioactive
        Symbol.BURNING_EARTH -> R.drawable.burning_earth
        Symbol.NUCLEAR_EXPLOSION -> R.drawable.nuclear_explosion
        Symbol.APK_CRATE -> R.drawable.apk_crate
        Symbol.SKULL -> R.drawable.skull
    }

    override fun onDestroy() {
        clearResultScrim()
        super.onDestroy()
        reelAnimator.reset()
        disposables.clear()
    }

    // El menú blanco de AppCompat queda desactivado: lo sustituye YermoOverflowMenu.
    override fun onCreateOptionsMenu(menu: Menu): Boolean = false

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_home -> startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
            R.id.menu_history -> startActivity(Intent(this, HistoryActivity::class.java).apply {
                putExtra("fromGame", true)
                putExtra("playerName", playerName)
            })
            R.id.menu_settings -> startActivity(Intent(this, SettingsActivity::class.java).apply {
                putExtra("fromGame", true)
                putExtra("playerName", playerName)
            })
            R.id.menu_help -> startActivity(Intent(this, HelpActivity::class.java))
            R.id.menu_exit -> finishAffinity()
        }
        return true
    }

}
