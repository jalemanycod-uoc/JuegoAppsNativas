package com.example.tragaperras

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import java.util.concurrent.atomic.AtomicLong

// Helper para sincronizar victorias individuales y el bote común en Firebase Realtime Database
class FirebaseHelper {

    companion object {
        private const val DATABASE_URL =
            "https://tragaperras-escurabutxaques-default-rtdb.europe-west1.firebasedatabase.app/"
        private const val NODE_VICTORIAS = "victorias"
        private const val NODE_PREMIO_COMUN = "premio_comun"
        private const val FIELD_CANTIDAD = "cantidad"
        private const val FIELD_NOMBRE = "nombre"
        private const val FIELD_VICTORIAS = "victorias"
    }

    private val database: FirebaseDatabase = FirebaseDatabase.getInstance(DATABASE_URL)
    private val victoriasRef: DatabaseReference = database.getReference(NODE_VICTORIAS)
    private val premioComunCantidadRef: DatabaseReference =
        database.getReference(NODE_PREMIO_COMUN).child(FIELD_CANTIDAD)

    // Parte 2: Actualiza en segundo plano las victorias del jugador autenticado (victorias/{playerId})
    fun recordVictory() {
        val playerId = FirebaseAuth.getInstance().currentUser?.uid ?: ""
        val playerName = FirebaseAuth.getInstance().currentUser?.displayName ?: ""
        if (playerId.isBlank()) return

        victoriasRef.child(playerId).runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                val currentWins =
                    (currentData.child(FIELD_VICTORIAS).value as? Number)?.toLong() ?: 0L
                currentData.child(FIELD_NOMBRE).value = playerName
                currentData.child(FIELD_VICTORIAS).value = currentWins + 1L
                return Transaction.success(currentData)
            }

            override fun onComplete(
                error: DatabaseError?,
                committed: Boolean,
                currentData: DataSnapshot?
            ) {
                // Operación en segundo plano; no interrumpe la partida si no hay conexión
            }
        })
    }

    // Parte 3: Escucha en tiempo real el bote común (premio_comun/cantidad)
    fun observeCommonPot(onPotChanged: (Int) -> Unit): ValueEventListener {
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val pot = (snapshot.value as? Number)?.toLong()?.coerceAtLeast(0L)?.toInt() ?: 0
                onPotChanged(pot)
            }

            override fun onCancelled(error: DatabaseError) {
                // No bloqueamos la interfaz si Firebase cancela la escucha
            }
        }
        premioComunCantidadRef.addValueEventListener(listener)
        return listener
    }

    fun removeCommonPotObserver(listener: ValueEventListener) {
        premioComunCantidadRef.removeEventListener(listener)
    }

    // Parte 3: Al perder, incrementa premio_comun/cantidad sumando la apuesta perdida
    fun addBetToCommonPot(bet: Int) {
        if (bet <= 0) return

        premioComunCantidadRef.runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                val currentPot = (currentData.value as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                currentData.value = currentPot + bet.toLong()
                return Transaction.success(currentData)
            }

            override fun onComplete(
                error: DatabaseError?,
                committed: Boolean,
                currentData: DataSnapshot?
            ) {
            }
        })
    }

    // Parte 3: Al ganar, lee el bote común actual y lo resetea a 0 de forma atómica
    fun claimCommonPot(onPotClaimed: (Int) -> Unit) {
        val claimedAmount = AtomicLong(0L)
        premioComunCantidadRef.runTransaction(object : Transaction.Handler {
            override fun doTransaction(currentData: MutableData): Transaction.Result {
                val currentPot = (currentData.value as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
                claimedAmount.set(currentPot)
                currentData.value = 0L
                return Transaction.success(currentData)
            }

            override fun onComplete(
                error: DatabaseError?,
                committed: Boolean,
                currentData: DataSnapshot?
            ) {
                if (error == null && committed) {
                    val won = claimedAmount.get().coerceAtLeast(0L).toInt()
                    onPotClaimed(won)
                } else {
                    onPotClaimed(0)
                }
            }
        })
    }
}
