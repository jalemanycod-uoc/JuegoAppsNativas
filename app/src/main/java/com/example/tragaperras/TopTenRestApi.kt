package com.example.tragaperras

import retrofit2.Call
import retrofit2.http.GET
import retrofit2.http.Query

/** Lectura REST obligatoria para P3; NO usa FirebaseDatabase para obtener el ranking. */
interface TopTenRestApi {
    @GET("victorias.json")
    fun getTopTen(
        @Query("orderBy") orderBy: String,
        @Query("limitToLast") limit: Int,
        @Query("auth") firebaseIdToken: String
    ): Call<Map<String, TopTenVictoryDto>?>
}
