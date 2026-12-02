package com.mindguard.ai.ui

import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.data.model.UserRole
import com.mindguard.ai.ui.consultation.IncomingCallDialog
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var navController: NavController
    private var currentRoleMenuId: Int = R.menu.bottom_nav_menu

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val navHostFragment = supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        navController = navHostFragment.navController

        val bottomNav = findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNav.setupWithNavController(navController)

        fun updateBottomMenuForRole(isProfessional: Boolean) {
            val targetMenu = if (isProfessional) R.menu.bottom_nav_professional_menu else R.menu.bottom_nav_menu
            if (currentRoleMenuId != targetMenu) {
                currentRoleMenuId = targetMenu
                bottomNav.menu.clear()
                bottomNav.inflateMenu(targetMenu)
                bottomNav.setupWithNavController(navController)
            }
        }

        // Reactively observe user role to switch bottom navigation menu & observe incoming teleconsultation calls
        lifecycleScope.launch {
            val appContainer = (application as MindGuardApp).container
            val authRepo = appContainer.authRepository
            val consultationRepo = appContainer.consultationRepository

            authRepo.getAuthStateFlow().collectLatest { user ->
                val isProfessional = user?.getUserRole() == UserRole.PROFESSIONAL
                updateBottomMenuForRole(isProfessional)

                val uid = user?.uid
                if (!uid.isNullOrEmpty()) {
                    consultationRepo.observeIncomingCalls(uid)
                        .catch { /* Listener errors handled silently until auth refreshes */ }
                        .collectLatest { session ->
                            if (session != null && session.callStatus == "CALLING") {
                                showIncomingCall(session)
                            } else {
                                dismissIncomingCall()
                            }
                        }
                }
            }
        }

        navController.addOnDestinationChangedListener { _, destination, _ ->
            when (destination.id) {
                R.id.splashFragment,
                R.id.onboardingFragment,
                R.id.loginFragment,
                R.id.registerFragment,
                R.id.forgotPasswordFragment,
                R.id.consentFragment,
                R.id.questionnaireFragment,
                R.id.assessmentResultFragment,
                R.id.chatFragment,
                R.id.callFragment -> {
                    bottomNav.visibility = View.GONE
                }
                R.id.professionalHomeFragment -> {
                    bottomNav.visibility = View.VISIBLE
                    updateBottomMenuForRole(true)
                }
                R.id.homeFragment -> {
                    bottomNav.visibility = View.VISIBLE
                    updateBottomMenuForRole(false)
                }
                else -> {
                    bottomNav.visibility = View.VISIBLE
                }
            }
        }
    }

    private var activeIncomingDialog: IncomingCallDialog? = null

    private fun showIncomingCall(session: com.mindguard.ai.data.model.ConsultationSession) {
        if (isFinishing || isDestroyed) return
        if (supportFragmentManager.isStateSaved) return
        val currentDestId = navController.currentDestination?.id
        if (currentDestId == R.id.callFragment || currentDestId == R.id.consultationRoomFragment) return
        if (activeIncomingDialog != null) return

        val dialog = IncomingCallDialog(
            session = session,
            onAccept = { acceptedSession ->
                activeIncomingDialog = null
                lifecycleScope.launch {
                    val appContainer = (application as MindGuardApp).container
                    appContainer.consultationRepository.acceptCall(acceptedSession.sessionId)

                    val canonicalRoom = acceptedSession.zegoRoomId?.ifBlank { null }
                        ?: "zego_room_${acceptedSession.appointmentId.removePrefix("session_")}"

                    val bundle = androidx.core.os.bundleOf(
                        "sessionId" to acceptedSession.sessionId,
                        "appointmentId" to acceptedSession.appointmentId,
                        "doctorName" to (acceptedSession.callerName ?: acceptedSession.professionalName),
                        "consultationMode" to acceptedSession.mode.name,
                        "zegoRoomId" to canonicalRoom
                    )
                    navController.navigate(R.id.action_global_call, bundle)
                }
            },
            onDecline = { declinedSession ->
                activeIncomingDialog = null
                lifecycleScope.launch {
                    val appContainer = (application as MindGuardApp).container
                    appContainer.consultationRepository.declineCall(declinedSession.sessionId, "Call declined by user")
                }
            }
        )
        activeIncomingDialog = dialog
        dialog.show(supportFragmentManager, IncomingCallDialog.TAG)
    }

    private fun dismissIncomingCall() {
        activeIncomingDialog?.dismissAllowingStateLoss()
        activeIncomingDialog = null
    }
}
