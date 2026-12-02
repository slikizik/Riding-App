package bw.ridingapp.driver.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import bw.ridingapp.core.ui.auth.AuthScreen
import bw.ridingapp.core.ui.auth.AuthViewModel
import bw.ridingapp.core.ui.theme.RiderTheme
import bw.ridingapp.driver.DriverApp
import bw.ridingapp.driver.ui.earnings.EarningsScreen
import bw.ridingapp.driver.ui.home.DriverHomeScreen
import bw.ridingapp.driver.ui.home.DriverHomeViewModel
import bw.ridingapp.driver.ui.onboarding.OnboardingScreen
import bw.ridingapp.driver.ui.onboarding.OnboardingViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as DriverApp).container

        setContent {
            RiderTheme {
                var signedIn by rememberSaveable { mutableStateOf(container.session.isSignedIn) }
                var signIns by rememberSaveable { mutableIntStateOf(0) }
                var screen by rememberSaveable { mutableStateOf("home") }

                val signedOut by container.client.signedOut.collectAsStateWithLifecycle()
                LaunchedEffect(signedOut) {
                    if (signedOut && signedIn) {
                        container.tracker.stop()
                        container.realtime.disconnect()
                        container.session.clear()
                        signedIn = false
                        signIns++
                        screen = "home"
                    }
                }

                if (!signedIn) {
                    val vm: AuthViewModel = viewModel(key = "auth-$signIns", factory = viewModelFactory { initializer { AuthViewModel(container) } })
                    AuthScreen(
                        vm,
                        title = "Drive and earn",
                        subtitle = "Sign in with your mobile number. We'll send you a code by SMS.",
                        nameHint = "Riders will see this name when you pick them up.",
                    ) { signedIn = true }
                    return@RiderTheme
                }

                // Approved drivers go to work; everyone else sees their application
                val onboarding: OnboardingViewModel = viewModel(
                    key = "onboarding-$signIns",
                    factory = viewModelFactory { initializer { OnboardingViewModel(container) } },
                )
                val ob by onboarding.state.collectAsStateWithLifecycle()
                val approved = ob.profile?.status == "approved" && !ob.editing
                if (!approved) {
                    OnboardingScreen(onboarding, onSignOut = {
                        container.session.clear()
                        container.client.markSignedOut()
                    })
                    return@RiderTheme
                }

                val home: DriverHomeViewModel = viewModel(
                    key = "home-$signIns",
                    factory = viewModelFactory { initializer { DriverHomeViewModel(container) } },
                )
                when (screen) {
                    "earnings" -> EarningsScreen(api = { container.api }, onBack = { screen = "home" })
                    else -> DriverHomeScreen(home, onOpenEarnings = { screen = "earnings" })
                }
            }
        }
    }
}
