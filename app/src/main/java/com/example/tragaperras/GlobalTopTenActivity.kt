package com.example.tragaperras

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Ranking global de 10 jugadores: pantalla nueva, sin modificar la lógica de GameActivity. */
class GlobalTopTenActivity : AppCompatActivity() {

    private val repository = TopTenRestRepository()
    private lateinit var rows: LinearLayout
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_global_top_ten_p3)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.topTenRoot)) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        rows = findViewById(R.id.topTenRows)
        status = findViewById(R.id.topTenStatus)

        findViewById<View>(R.id.topTenRefresh).setOnClickListener {
            SoundManager.playEffect(this, R.raw.clic)
            reload()
        }
        findViewById<View>(R.id.topTenBack).setOnClickListener {
            SoundManager.playEffect(this, R.raw.clic)
            finish()
        }
        reload()
    }

    override fun onStart() {
        super.onStart()
        SoundManager.screenStarted()
    }

    override fun onResume() {
        super.onResume()
        SoundManager.playMusic(this, R.raw.musica_menu)
    }

    override fun onStop() {
        repository.cancel()
        SoundManager.screenStopped()
        super.onStop()
    }

    private fun reload() {
        rows.removeAllViews()
        status.visibility = View.VISIBLE
        status.setText(R.string.p3_topten_loading)
        repository.load { players, error ->
            if (isFinishing || isDestroyed) return@load
            if (error != null) {
                status.setText(
                    when (error) {
                        TopTenLoadError.NO_SESSION -> R.string.p3_topten_no_session
                        TopTenLoadError.TOKEN -> R.string.p3_topten_token_error
                        TopTenLoadError.PERMISSION -> R.string.p3_topten_permission_error
                        TopTenLoadError.NETWORK -> R.string.p3_topten_network_error
                        TopTenLoadError.SERVER -> R.string.p3_topten_server_error
                    }
                )
                return@load
            }
            if (players.isNullOrEmpty()) {
                status.setText(R.string.p3_topten_empty)
                return@load
            }
            status.visibility = View.GONE
            players.forEachIndexed { index, player ->
                rows.addView(createRow(index + 1, player))
            }
        }
    }

    private fun createRow(rank: Int, player: RankedPlayer): View {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundResource(R.drawable.home_score_row_bg_p2)
        }
        val number = TextView(this).apply {
            text = "$rank."
            textSize = 21f
            setTextColor(if (rank <= 3) Color.rgb(244, 191, 55) else Color.rgb(194, 237, 130))
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        container.addView(number, LinearLayout.LayoutParams(dp(42), LinearLayout.LayoutParams.WRAP_CONTENT))

        val playerName = TextView(this).apply {
            text = player.nombre.ifEmpty { getString(R.string.p3_topten_unknown_player) }
            textSize = 17f
            setTextColor(Color.rgb(240, 236, 214))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        container.addView(playerName, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val wins = TextView(this).apply {
            text = getString(R.string.p3_topten_wins, player.victorias)
            textSize = 15f
            setTextColor(Color.rgb(177, 235, 108))
            setPadding(dp(8), 0, 0, 0)
        }
        container.addView(wins)
        val spacing = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) }
        container.layoutParams = spacing
        return container
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
}
