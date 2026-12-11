package com.example.tragaperras

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.lifecycleScope
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.launch

// Primera pantalla de la aplicación: el jugador iniciará sesión con su cuenta de Google
class LoginActivity : AppCompatActivity() {

    private lateinit var auth: FirebaseAuth

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_login)

        // Igual que en la pantalla de inicio, el contenido no queda debajo de la barra de estado
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        auth = FirebaseAuth.getInstance()

        // Si el jugador ya había iniciado sesión otro día, se va directamente al inicio
        if (auth.currentUser != null) {
            openMainScreen()
            return
        }

        val btnGoogle = findViewById<View>(R.id.btnGoogle)
        btnGoogle.setOnClickListener {
            SoundManager.playEffect(this, R.raw.clic)
            signInWithGoogle()
        }
    }

    // Muestra la ventana de Android para elegir una cuenta de Google
    private fun signInWithGoogle() {
        // default_web_client_id lo crea Firebase a partir de google-services.json
        val googleOption = GetSignInWithGoogleOption.Builder(getString(R.string.default_web_client_id)).build()

        val request = GetCredentialRequest.Builder()
            .addCredentialOption(googleOption)
            .build()

        val credentialManager = CredentialManager.create(this)

        // Pedir la cuenta va por internet, así que se hace en segundo plano para no bloquear la pantalla
        lifecycleScope.launch {
            try {
                val result = credentialManager.getCredential(this@LoginActivity, request)
                val googleCredential = GoogleIdTokenCredential.createFrom(result.credential.data)
                signInWithFirebase(googleCredential.idToken)
            } catch (e: Exception) {
                // El jugador ha cancelado o ha habido un error
                Toast.makeText(this@LoginActivity, R.string.login_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Con la cuenta de Google elegida, se inicia sesión en Firebase
    private fun signInWithFirebase(idToken: String) {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential)
            .addOnSuccessListener {
                openMainScreen()
            }
            .addOnFailureListener {
                Toast.makeText(this, R.string.login_error, Toast.LENGTH_SHORT).show()
            }
    }

    // Se abre la pantalla de inicio y se cierra la de login, así al pulsar atrás no se vuelve aquí
    private fun openMainScreen() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    // Música del menú, igual que en las otras pantallas
    override fun onResume() {
        super.onResume()
        SoundManager.playMusic(this, R.raw.musica_menu)
    }

    override fun onStart() {
        super.onStart()
        SoundManager.screenStarted()
    }

    override fun onStop() {
        super.onStop()
        SoundManager.screenStopped()
    }
}