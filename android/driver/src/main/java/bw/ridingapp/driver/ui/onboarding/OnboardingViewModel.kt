package bw.ridingapp.driver.ui.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import bw.ridingapp.core.data.ApiError
import bw.ridingapp.core.data.DriverApplication
import bw.ridingapp.core.data.DriverProfile
import bw.ridingapp.core.data.VehicleClass
import bw.ridingapp.core.data.apiCall
import bw.ridingapp.driver.DriverContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ApplicationForm(
    val licenseNumber: String = "",
    val make: String = "",
    val model: String = "",
    val color: String = "",
    val plate: String = "",
    val year: String = "",
    val vehicleClass: String = "economy",
) {
    val complete get() = licenseNumber.trim().length >= 3 && make.isNotBlank() && model.isNotBlank() &&
        color.isNotBlank() && plate.trim().length >= 2 && (year.isBlank() || year.toIntOrNull() != null)
}

data class OnboardingState(
    val loading: Boolean = true,
    /** null until loaded; NOT_REGISTERED users see the form */
    val profile: DriverProfile? = null,
    val registered: Boolean = false,
    val editing: Boolean = false,
    val classes: List<VehicleClass> = emptyList(),
    val form: ApplicationForm = ApplicationForm(),
    val submitting: Boolean = false,
    val error: String? = null,
) {
    val showForm get() = !loading && (!registered || editing)
}

class OnboardingViewModel(private val c: DriverContainer) : ViewModel() {
    private val _state = MutableStateFlow(OnboardingState())
    val state: StateFlow<OnboardingState> = _state

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = it.profile == null, error = null) }
            try {
                val profile = apiCall { c.api.me() }
                _state.update { it.copy(profile = profile, registered = true, loading = false) }
            } catch (e: ApiError) {
                if (e.code == "NOT_FOUND") _state.update { it.copy(registered = false, loading = false) }
                else _state.update { it.copy(error = e.message, loading = false) }
            }
            if (_state.value.classes.isEmpty()) {
                runCatching { apiCall { c.api.vehicleClasses() } }.getOrNull()?.let { classes ->
                    _state.update { it.copy(classes = classes) }
                }
            }
        }
    }

    fun edit() {
        val p = _state.value.profile ?: return
        _state.update {
            it.copy(
                editing = true,
                form = ApplicationForm(
                    licenseNumber = p.licenseNumber,
                    make = p.vehicle.make.orEmpty(),
                    model = p.vehicle.model.orEmpty(),
                    color = p.vehicle.color.orEmpty(),
                    plate = p.vehicle.plate.orEmpty(),
                    year = p.vehicle.year?.toString().orEmpty(),
                    vehicleClass = p.vehicle.`class` ?: "economy",
                ),
            )
        }
    }

    fun cancelEdit() = _state.update { it.copy(editing = false, error = null) }
    fun updateForm(f: (ApplicationForm) -> ApplicationForm) = _state.update { it.copy(form = f(it.form), error = null) }

    fun submit() {
        val f = _state.value.form
        if (!f.complete || _state.value.submitting) return
        viewModelScope.launch {
            _state.update { it.copy(submitting = true, error = null) }
            try {
                val profile = apiCall {
                    c.api.apply(
                        DriverApplication(
                            licenseNumber = f.licenseNumber.trim(),
                            vehicleMake = f.make.trim(),
                            vehicleModel = f.model.trim(),
                            vehicleColor = f.color.trim(),
                            vehiclePlate = f.plate.trim(),
                            vehicleYear = f.year.toIntOrNull(),
                            vehicleClass = f.vehicleClass,
                        ),
                    )
                }
                _state.update { it.copy(profile = profile, registered = true, editing = false) }
            } catch (e: ApiError) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(submitting = false) }
            }
        }
    }
}
