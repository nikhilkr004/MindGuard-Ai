package com.mindguard.ai.ui.profile

import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.data.model.User
import com.mindguard.ai.data.model.UserRole
import com.mindguard.ai.databinding.FragmentProfileBinding
import com.mindguard.ai.ui.auth.AuthViewModel
import com.mindguard.ai.ui.auth.AuthViewModelFactory
import com.mindguard.ai.utils.Resource
import kotlinx.coroutines.launch

class ProfileFragment : Fragment() {

    private var _binding: FragmentProfileBinding? = null
    private val binding get() = _binding!!

    private val authViewModel: AuthViewModel by viewModels {
        AuthViewModelFactory((requireActivity().application as MindGuardApp).container.authRepository)
    }

    private var currentUser: User? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentProfileBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        loadUserData()
        setupListeners()
    }

    private fun loadUserData() {
        authViewModel.checkCurrentUser { user ->
            if (!isAdded || _binding == null) return@checkCurrentUser
            if (user != null) {
                currentUser = user
                binding.tvProfileName.text = user.displayName.ifBlank { "MindGuard User" }
                binding.tvProfileEmail.text = user.email.ifBlank { "User Account" }

                val isDoctor = user.getUserRole() == UserRole.PROFESSIONAL
                if (isDoctor) {
                    binding.tvRoleBadge.text = "CLINICIAN"
                    binding.cardClinicalStatus.visibility = View.GONE
                    binding.btnFindDoctors.visibility = View.GONE
                    binding.btnViewAppointments.text = "Clinician Call Queue"
                } else {
                    binding.tvRoleBadge.text = "PATIENT"
                    binding.cardClinicalStatus.visibility = View.VISIBLE
                    binding.btnFindDoctors.visibility = View.VISIBLE
                    binding.btnViewAppointments.text = "My Appointments"
                }
            }
        }
    }

    private fun setupListeners() {
        binding.btnEditProfile.setOnClickListener {
            openEditProfileDialog()
        }

        binding.btnTakeAssessment.setOnClickListener {
            findNavController().navigate(R.id.action_profile_to_questionnaire)
        }

        binding.btnCalmingZone.setOnClickListener {
            findNavController().navigate(R.id.action_profile_to_calmingZone)
        }

        binding.btnViewAppointments.setOnClickListener {
            findNavController().navigate(R.id.action_profile_to_appointments)
        }

        binding.btnFindDoctors.setOnClickListener {
            findNavController().navigate(R.id.action_profile_to_professionals)
        }

        binding.btnLogout.setOnClickListener {
            AlertDialog.Builder(requireContext())
                .setTitle("Sign Out")
                .setMessage("Are you sure you want to sign out of MindGuard AI?")
                .setPositiveButton("Sign Out") { _, _ ->
                    val authRepo = (requireActivity().application as MindGuardApp).container.authRepository
                    authRepo.logout()
                    findNavController().navigate(R.id.action_profile_to_login)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun openEditProfileDialog() {
        val user = currentUser ?: return
        val appContainer = (requireActivity().application as MindGuardApp).container
        val isDoctor = user.getUserRole() == UserRole.PROFESSIONAL

        if (!isDoctor) {
            val input = EditText(requireContext()).apply {
                setText(user.displayName)
                hint = "Full Name"
            }
            AlertDialog.Builder(requireContext())
                .setTitle("Edit Display Name")
                .setView(input)
                .setPositiveButton("Save") { _, _ ->
                    val newName = input.text?.toString()?.trim().orEmpty()
                    if (newName.isNotBlank()) {
                        viewLifecycleOwner.lifecycleScope.launch {
                            when (val res = appContainer.authRepository.updateDisplayName(newName)) {
                                is Resource.Success -> {
                                    Toast.makeText(requireContext(), "Profile updated", Toast.LENGTH_SHORT).show()
                                    loadUserData()
                                }
                                is Resource.Error -> {
                                    Toast.makeText(requireContext(), res.message, Toast.LENGTH_LONG).show()
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        // Doctor profile editor (loads current professional record)
        viewLifecycleOwner.lifecycleScope.launch {
            val prof = (appContainer.professionalRepository.getProfessionalById(user.uid) as? Resource.Success)?.data
            if (!isAdded) return@launch

            val layout = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 24, 48, 12)
            }
            val etName = EditText(requireContext()).apply {
                hint = "Display Name"
                setText(prof?.name ?: user.displayName)
            }
            val etTitle = EditText(requireContext()).apply {
                hint = "Title (e.g. Clinical Psychologist)"
                setText(prof?.title ?: "Mental Health Practitioner")
            }
            val etSpecialty = EditText(requireContext()).apply {
                hint = "Specialty"
                setText(prof?.specialty ?: "")
            }
            val etQualifications = EditText(requireContext()).apply {
                hint = "Qualifications"
                setText(prof?.qualifications ?: "")
            }
            val etFee = EditText(requireContext()).apply {
                hint = "Consultation Fee (₹)"
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                setText((prof?.consultationFee ?: 0.0).toInt().toString())
            }
            val etBio = EditText(requireContext()).apply {
                hint = "Clinical Bio"
                setText(prof?.bio ?: "")
            }
            listOf(etName, etTitle, etSpecialty, etQualifications, etFee, etBio).forEach {
                layout.addView(it)
            }

            AlertDialog.Builder(requireContext())
                .setTitle("Edit Clinician Profile")
                .setView(layout)
                .setPositiveButton("Save") { _, _ ->
                    val nameVal = etName.text?.toString()?.trim().orEmpty()
                    val titleVal = etTitle.text?.toString()?.trim().orEmpty()
                    val specVal = etSpecialty.text?.toString()?.trim().orEmpty()
                    val qualVal = etQualifications.text?.toString()?.trim().orEmpty()
                    val feeVal = etFee.text?.toString()?.toDoubleOrNull() ?: 0.0
                    val bioVal = etBio.text?.toString()?.trim().orEmpty()
                    if (nameVal.isBlank() || specVal.isBlank()) {
                        Toast.makeText(requireContext(), "Name and specialty are required", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    viewLifecycleOwner.lifecycleScope.launch {
                        appContainer.authRepository.updateDisplayName(nameVal)
                        val res = appContainer.professionalRepository.updateProfessionalProfile(
                            professionalId = user.uid,
                            name = nameVal,
                            title = titleVal.ifBlank { "Mental Health Practitioner" },
                            qualifications = qualVal.ifBlank { "Pending Verification" },
                            specialty = specVal,
                            bio = bioVal.ifBlank { "Mental health teleconsultation practitioner." },
                            fee = feeVal,
                            experienceYears = prof?.experienceYears ?: 0,
                            languages = prof?.languages ?: listOf("English")
                        )
                        when (res) {
                            is Resource.Success -> {
                                Toast.makeText(requireContext(), "Clinician profile updated", Toast.LENGTH_SHORT).show()
                                loadUserData()
                            }
                            is Resource.Error -> {
                                Toast.makeText(requireContext(), res.message, Toast.LENGTH_LONG).show()
                            }
                            else -> Unit
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
