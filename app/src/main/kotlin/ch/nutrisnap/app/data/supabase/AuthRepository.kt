package ch.nutrisnap.app.data.supabase

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

object AuthRepository {
    private val auth get() = SupabaseClient.client.auth

    /**
     * Angemeldet heisst: Auf dem Gerät liegt eine Session. Ob ihr Token gerade gültig ist, spielt für
     * den Zugang zur App keine Rolle. Vorher wartete jeder Start auf die Erneuerung des Tokens, und
     * ohne Netz landete man eine Stunde nach der letzten Nutzung auf dem Anmeldebildschirm.
     * Zieht der Server die Session zurück, löscht die Bibliothek sie, und hier kommt false.
     */
    val loggedIn: Flow<Boolean> = flow {
        emitAll(auth.sessionStatus.map { it is SessionStatus.Authenticated || hasStoredSession() })
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    suspend fun hasStoredSession(): Boolean = auth.sessionManager.loadSessionOrNull() != null

    suspend fun signUp(email: String, password: String) {
        auth.signUpWith(Email) {
            this.email = email
            this.password = password
        }
    }

    suspend fun signIn(email: String, password: String) {
        auth.signInWith(Email) {
            this.email = email
            this.password = password
        }
    }

    suspend fun signOut() {
        // Offline schlägt der Server-Aufruf fehl – lokal trotzdem abmelden.
        runCatching { auth.signOut() }.onFailure { auth.clearSession() }
    }
}
