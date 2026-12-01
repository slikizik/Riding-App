package bw.ridingapp.rider.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import bw.ridingapp.rider.RiderApp
import bw.ridingapp.rider.ui.auth.AuthScreen
import bw.ridingapp.rider.ui.auth.AuthViewModel
import bw.ridingapp.rider.ui.history.HistoryScreen
import bw.ridingapp.rider.ui.home.HomeScreen
import bw.ridingapp.rider.ui.home.HomeViewModel
import bw.ridingapp.rider.ui.theme.RiderTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as RiderApp).container

        setContent {
            RiderTheme {
                var signedIn by rememberSaveable { mutableStateOf(container.session.isSignedIn) }
                var screen by rememberSaveable { mutableStateOf("home") }
                var signIns by rememberSaveable { mutableStateOf(0) }

                // Session expired or signed out from the menu
                val signedOut by container.client.signedOut.collectAsStateWithLifecycle()
                LaunchedEffect(signedOut) {
                    if (signedOut && signedIn) {
                        container.realtime.disconnect()
                        container.session.clear()
                        signedIn = false
                        signIns++
                        screen = "home"
                    }
                }

                if (!signedIn) {
                    // New ViewModel for each sign-in
                    val vm: AuthViewModel = viewModel(key = "auth-$signIns", factory = viewModelFactory { initializer { AuthViewModel(container) } })
                    AuthScreen(vm) { signedIn = true }
                } else {
                    val home: HomeViewModel = viewModel(
                        key = "home-${container.session.refreshToken?.take(8)}",
                        factory = viewModelFactory { initializer { HomeViewModel(container, bw.ridingapp.rider.ui.home.MapConfig.enabled) } },
                    )
                    when (screen) {
                        "history" -> HistoryScreen(api = { container.client.api }, onBack = { screen = "home" })
                        else -> HomeScreen(home, onOpenHistory = { screen = "history" })
                    }
                }
            }
        }
    }
}
