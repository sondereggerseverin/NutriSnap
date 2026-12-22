package ch.nutrisnap.app.ui.screens.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.supabase.AuthRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class AuthViewModel : ViewModel() {
    // ─── DEV FLAG ───────────────────────────────────────────────────────────────
    // AUTH_ENABLED = true  → Supabase Login aktiv
    // AUTH_ENABLED = false → Login übersprungen (dev/debug)
    private val AUTH_ENABLED = true

    /** null = noch unbekannt, nur für die Millisekunden bis zum Lesen der gespeicherten Session. */
    val isLoggedIn: StateFlow<Boolean?> =
        // Falls der Supabase-Client nicht erzeugt werden kann (z.B. fehlende SUPABASE_URL im Build),
        // darf das die App nicht crashen: dann eben der Login-Screen.
        (if (AUTH_ENABLED) AuthRepository.loggedIn.catch { emit(false) } else flowOf(true))
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun onLoggedOut() {
        viewModelScope.launch { AuthRepository.signOut() }
    }
}
