package com.mindguard.ai.ui.professionals

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mindguard.ai.data.model.Professional
import com.mindguard.ai.data.model.Slot
import com.mindguard.ai.data.repository.ProfessionalRepository
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.launch

class ProfessionalsViewModel(
    private val professionalRepository: ProfessionalRepository
) : ViewModel() {

    private val _professionals = MutableLiveData<Resource<List<Professional>>>()
    val professionals: LiveData<Resource<List<Professional>>> = _professionals

    private val _filteredProfessionals = MutableLiveData<List<Professional>>()
    val filteredProfessionals: LiveData<List<Professional>> = _filteredProfessionals

    private val _selectedProfessional = MutableLiveData<Resource<Professional>>()
    val selectedProfessional: LiveData<Resource<Professional>> = _selectedProfessional

    private val _availableSlots = MutableLiveData<Resource<List<Slot>>>()
    val availableSlots: LiveData<Resource<List<Slot>>> = _availableSlots

    private var allProfessionalsList: List<Professional> = emptyList()
    private var currentSearchQuery: String = ""
    private var currentSpecialtyFilter: String = "All"

    init {
        loadProfessionals()
    }

    fun loadProfessionals(specialty: String? = null, language: String? = null) {
        viewModelScope.launch {
            _professionals.value = Resource.Loading
            when (val result = professionalRepository.getProfessionals(specialty, language)) {
                is Resource.Success -> {
                    allProfessionalsList = result.data
                    applyFilters()
                    _professionals.value = Resource.Success(result.data)
                }
                is Resource.Error -> {
                    allProfessionalsList = emptyList()
                    applyFilters()
                    _professionals.value = Resource.Error(result.message)
                }
                is Resource.Loading -> {
                    _professionals.value = Resource.Loading
                }
            }
        }
    }

    fun search(query: String) {
        currentSearchQuery = query.trim()
        applyFilters()
    }

    fun filterBySpecialty(specialty: String) {
        currentSpecialtyFilter = specialty
        applyFilters()
    }

    private fun applyFilters() {
        var filtered = allProfessionalsList

        if (currentSpecialtyFilter.isNotBlank() && currentSpecialtyFilter != "All" && currentSpecialtyFilter != "All Specialties") {
            filtered = filtered.filter { prof ->
                prof.specialty.contains(currentSpecialtyFilter, ignoreCase = true) ||
                prof.title.contains(currentSpecialtyFilter, ignoreCase = true)
            }
        }

        if (currentSearchQuery.isNotBlank()) {
            filtered = filtered.filter { prof ->
                prof.name.contains(currentSearchQuery, ignoreCase = true) ||
                prof.specialty.contains(currentSearchQuery, ignoreCase = true) ||
                prof.bio.contains(currentSearchQuery, ignoreCase = true) ||
                prof.title.contains(currentSearchQuery, ignoreCase = true)
            }
        }

        _filteredProfessionals.value = filtered
    }

    fun loadProfessionalDetail(professionalId: String) {
        viewModelScope.launch {
            _selectedProfessional.value = Resource.Loading
            _availableSlots.value = Resource.Loading

            val existing = allProfessionalsList.find { it.professionalId == professionalId }
            if (existing != null) {
                _selectedProfessional.value = Resource.Success(existing)
            } else {
                _selectedProfessional.value = professionalRepository.getProfessionalById(professionalId)
            }

            // Load real slots from Firestore availability collection
            when (val slotRes = professionalRepository.getAvailableSlots(professionalId)) {
                is Resource.Success -> {
                    _availableSlots.value = Resource.Success(slotRes.data)
                }
                is Resource.Error -> {
                    _availableSlots.value = Resource.Error(slotRes.message)
                }
                is Resource.Loading -> {
                    _availableSlots.value = Resource.Loading
                }
            }
        }
    }
}
