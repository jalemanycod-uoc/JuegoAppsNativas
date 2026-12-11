package com.example.tragaperras

import com.google.firebase.auth.FirebaseAuth
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import retrofit2.Call
import retrofit2.Callback
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

/** Errores tratables por la interfaz, sin imprimir el token de Firebase. */
enum class TopTenLoadError { NO_SESSION, TOKEN, PERMISSION, NETWORK, SERVER }

/**
 * Consulta asíncrona REST autenticada al nodo `victorias`, compartido con FirebaseHelper
 * de la rama Emar-Producto3. No modifica victorias ni el bote común.
 */
class TopTenRestRepository {

    companion object {
        // Debe coincidir con la URL utilizada en FirebaseHelper y google-services.json.
        private const val BASE_URL =
            "https://tragaperras-escurabutxaques-default-rtdb.europe-west1.firebasedatabase.app/"
        private const val ORDER_BY_WINS = "\"victorias\""
    }

    private val api: TopTenRestApi by lazy {
        val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(TopTenRestApi::class.java)
    }

    private var generation: Int = 0
    private var pendingCall: Call<Map<String, TopTenVictoryDto>?>? = null

    /** Callback entregado por Android/Retrofit en el hilo principal. */
    fun load(onResult: (List<RankedPlayer>?, TopTenLoadError?) -> Unit) {
        cancel()
        val currentGeneration = generation
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            onResult(null, TopTenLoadError.NO_SESSION)
            return
        }

        user.getIdToken(false).addOnCompleteListener { task ->
            if (currentGeneration != generation) return@addOnCompleteListener
            val token = if (task.isSuccessful) task.result?.token else null
            if (token.isNullOrBlank()) {
                onResult(null, TopTenLoadError.TOKEN)
                return@addOnCompleteListener
            }

            val call = api.getTopTen(ORDER_BY_WINS, 10, token)
            pendingCall = call
            call.enqueue(object : Callback<Map<String, TopTenVictoryDto>?> {
                override fun onResponse(
                    call: Call<Map<String, TopTenVictoryDto>?>,
                    response: Response<Map<String, TopTenVictoryDto>?>
                ) {
                    if (currentGeneration != generation) return
                    if (response.isSuccessful) {
                        onResult(TopTenRanking.fromFirebase(response.body()), null)
                    } else {
                        val error = if (response.code() == 401 || response.code() == 403) {
                            TopTenLoadError.PERMISSION
                        } else {
                            TopTenLoadError.SERVER
                        }
                        onResult(null, error)
                    }
                }

                override fun onFailure(
                    call: Call<Map<String, TopTenVictoryDto>?>,
                    throwable: Throwable
                ) {
                    if (currentGeneration != generation || call.isCanceled) return
                    onResult(null, TopTenLoadError.NETWORK)
                }
            })
        }
    }

    fun cancel() {
        generation++
        pendingCall?.cancel()
        pendingCall = null
    }
}
