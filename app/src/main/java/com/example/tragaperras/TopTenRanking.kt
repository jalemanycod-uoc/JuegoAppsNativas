package com.example.tragaperras

/** Datos existentes en la rama Emar-Producto3: victorias/{uid}/{nombre,victorias}. */
data class TopTenVictoryDto(
    val nombre: String? = null,
    val victorias: Long? = null
)

data class RankedPlayer(
    val uid: String,
    val nombre: String,
    val victorias: Long
)

/** Firebase REST devuelve objetos JSON no ordenados: la clasificación se ordena aquí. */
object TopTenRanking {
    fun fromFirebase(raw: Map<String, TopTenVictoryDto>?): List<RankedPlayer> =
        raw.orEmpty().mapNotNull { (uid, data) ->
            val wins = data.victorias ?: return@mapNotNull null
            if (uid.isBlank() || wins <= 0L) return@mapNotNull null
            RankedPlayer(
                uid = uid,
                nombre = data.nombre.orEmpty().trim().take(40),
                victorias = wins
            )
        }.sortedWith(
            compareByDescending<RankedPlayer> { it.victorias }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.nombre }
                .thenBy { it.uid }
        ).take(10)
}
