package com.mindguard.ai.ui.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import com.mindguard.ai.data.model.AssessmentResult
import com.mindguard.ai.data.model.RiskLevel
import com.mindguard.ai.databinding.FragmentHomeBinding
import com.mindguard.ai.ui.auth.AuthViewModel
import com.mindguard.ai.ui.auth.AuthViewModelFactory
import com.mindguard.ai.ui.wellbeing.RecommendationAdapter
import com.mindguard.ai.ui.wellbeing.WellbeingViewModel
import com.mindguard.ai.ui.wellbeing.WellbeingViewModelFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private val authViewModel: AuthViewModel by viewModels {
        AuthViewModelFactory((requireActivity().application as MindGuardApp).container.authRepository)
    }

    private val wellbeingViewModel: WellbeingViewModel by viewModels {
        val appContainer = (requireActivity().application as MindGuardApp).container
        WellbeingViewModelFactory(
            appContainer.wellbeingRepository,
            appContainer.authRepository,
            appContainer.assessmentRepository
        )
    }

    private lateinit var recommendationAdapter: RecommendationAdapter

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupRecommendations()
        setupListeners()
        observeViewModel()
    }

    private fun setupRecommendations() {
        recommendationAdapter = RecommendationAdapter { recommendation ->
            when (recommendation.actionType) {
                "BREATHING" -> findNavController().navigate(R.id.action_home_to_breathing)
                "GROUNDING" -> findNavController().navigate(R.id.action_home_to_grounding)
                "DIGITAL_BREAK" -> findNavController().navigate(R.id.action_home_to_digitalWellbeing)
                "BOOKING" -> findNavController().navigate(R.id.action_home_to_professionals)
                "APPOINTMENTS", "CONSULTATION" -> findNavController().navigate(R.id.action_home_to_appointments)
                else -> findNavController().navigate(R.id.action_home_to_calmingZone)
            }
        }

        binding.rvRecommendations.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = recommendationAdapter
        }
    }

    private fun setupListeners() {
        authViewModel.checkCurrentUser { user ->
            if (!isAdded || _binding == null) return@checkCurrentUser
            if (user?.getUserRole() == com.mindguard.ai.data.model.UserRole.PROFESSIONAL) {
                findNavController().navigate(R.id.professionalHomeFragment)
                return@checkCurrentUser
            }
            if (user != null && user.displayName.isNotBlank()) {
                binding.tvUserName.text = user.displayName
            }
        }

        binding.btnTakeAssessment.setOnClickListener {
            findNavController().navigate(R.id.action_home_to_questionnaire)
        }

        binding.cardDailyCheckIn.setOnClickListener {
            findNavController().navigate(R.id.action_home_to_dailyCheckIn)
        }

        binding.cardDigitalWellbeingSummary.setOnClickListener {
            findNavController().navigate(R.id.action_home_to_digitalWellbeing)
        }

        binding.btnNavCalming.setOnClickListener {
            findNavController().navigate(R.id.action_home_to_calmingZone)
        }

        binding.btnNavDigitalWellbeing.setOnClickListener {
            findNavController().navigate(R.id.action_home_to_digitalWellbeing)
        }

        binding.btnNavProfessionals.setOnClickListener {
            findNavController().navigate(R.id.action_home_to_professionals)
        }

        binding.ivProfile.setOnClickListener {
            findNavController().navigate(R.id.action_home_to_profile)
        }
    }

    private fun observeViewModel() {
        // 1. Observe Assessment Screening Status & Scores
        wellbeingViewModel.latestAssessment.observe(viewLifecycleOwner) { assessment ->
            if (assessment != null) {
                binding.layoutAssessmentPrompt.visibility = View.GONE
                binding.layoutAssessmentResultsOverview.visibility = View.VISIBLE

                val riskLevel = try {
                    RiskLevel.valueOf(assessment.riskLevel.uppercase())
                } catch (e: Exception) {
                    RiskLevel.LOW
                }

                when (riskLevel) {
                    RiskLevel.LOW -> {
                        binding.tvHomeRiskBadge.text = "LOW RISK"
                        binding.tvHomeRiskBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.risk_low))
                        binding.tvHomeRiskBadge.setBackgroundResource(R.drawable.bg_badge_low)
                        binding.tvHomeScoreText.text = "Overall Score: ${(assessment.overallScore * 100).toInt()}% • Low Risk"
                        binding.tvHomeRiskExplanation.text = "Your responses indicate minimal distress levels across emotional, cognitive, and somatic wellness dimensions."
                    }
                    RiskLevel.MODERATE -> {
                        binding.tvHomeRiskBadge.text = "MODERATE RISK"
                        binding.tvHomeRiskBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.risk_moderate))
                        binding.tvHomeRiskBadge.setBackgroundResource(R.drawable.bg_badge_moderate)
                        binding.tvHomeScoreText.text = "Overall Score: ${(assessment.overallScore * 100).toInt()}% • Moderate Risk"
                        binding.tvHomeRiskExplanation.text = "Your responses indicate moderate emotional fatigue or anxiety indicators. Proactive wellness exercises are recommended."
                    }
                    RiskLevel.HIGH -> {
                        binding.tvHomeRiskBadge.text = "ELEVATED RISK"
                        binding.tvHomeRiskBadge.setTextColor(ContextCompat.getColor(requireContext(), R.color.risk_high))
                        binding.tvHomeRiskBadge.setBackgroundResource(R.drawable.bg_badge_high)
                        binding.tvHomeScoreText.text = "Overall Score: ${(assessment.overallScore * 100).toInt()}% • Elevated Risk"
                        binding.tvHomeRiskExplanation.text = "Your responses reflect significant distress across multiple categories. We encourage scheduling a consultation with a care provider."
                    }
                }

                val dateFormat = SimpleDateFormat("MMM dd, yyyy", Locale.getDefault())
                val dateStr = if (assessment.timestamp > 0) dateFormat.format(Date(assessment.timestamp)) else "Recently"
                binding.tvHomeAssessmentDate.text = "Screened on $dateStr • On-Device AI"

                // 6 Category Sub-Scale Indicators
                val moodScore = assessment.categoryScores["mood"] ?: 0.15f
                val anxietyScore = assessment.categoryScores["anxiety"] ?: 0.20f
                val stressScore = assessment.categoryScores["stress"] ?: 0.25f
                val sleepScore = assessment.categoryScores["sleep"] ?: 0.10f
                val cogScore = assessment.categoryScores["cognitive"] ?: 0.18f
                val socialScore = assessment.categoryScores["social"] ?: 0.12f

                val moodPct = (moodScore * 100).toInt().coerceIn(0, 100)
                val anxietyPct = (anxietyScore * 100).toInt().coerceIn(0, 100)
                val stressPct = (stressScore * 100).toInt().coerceIn(0, 100)
                val sleepPct = (sleepScore * 100).toInt().coerceIn(0, 100)
                val cogPct = (cogScore * 100).toInt().coerceIn(0, 100)
                val socialPct = (socialScore * 100).toInt().coerceIn(0, 100)

                binding.tvHomeScoreMood.text = "$moodPct%"
                binding.pbHomeMood.progress = moodPct

                binding.tvHomeScoreAnxiety.text = "$anxietyPct%"
                binding.pbHomeAnxiety.progress = anxietyPct

                binding.tvHomeScoreStress.text = "$stressPct%"
                binding.pbHomeStress.progress = stressPct

                binding.tvHomeScoreSleep.text = "$sleepPct%"
                binding.pbHomeSleep.progress = sleepPct

                binding.tvHomeScoreCognitive.text = "$cogPct%"
                binding.pbHomeCognitive.progress = cogPct

                binding.tvHomeScoreSocial.text = "$socialPct%"
                binding.pbHomeSocial.progress = socialPct

                binding.btnRetakeAssessment.setOnClickListener {
                    findNavController().navigate(R.id.action_home_to_questionnaire)
                }

                binding.btnViewFullAssessment.setOnClickListener {
                    navigateToAssessmentResult(assessment)
                }

                binding.cardStartAssessment.setOnClickListener {
                    navigateToAssessmentResult(assessment)
                }
            } else {
                binding.layoutAssessmentPrompt.visibility = View.VISIBLE
                binding.layoutAssessmentResultsOverview.visibility = View.GONE
                binding.cardStartAssessment.setOnClickListener {
                    findNavController().navigate(R.id.action_home_to_questionnaire)
                }
            }
        }

        // 2. Observe Daily Check-In
        wellbeingViewModel.latestCheckIn.observe(viewLifecycleOwner) { checkIn ->
            if (checkIn != null) {
                binding.layoutCheckInMetrics.visibility = View.VISIBLE
                binding.tvCheckInPromptTitle.text = "Today's Wellbeing Check-In"
                binding.tvCheckInPromptSubtitle.text = "Logged today"
                binding.tvCheckInActionText.text = "Update →"

                val moodDesc = when (checkIn.moodRating) {
                    1 -> "1/5 • Very Low"
                    2 -> "2/5 • Down"
                    3 -> "3/5 • Neutral"
                    4 -> "4/5 • Good"
                    5 -> "5/5 • Great"
                    else -> "${checkIn.moodRating}/5"
                }
                binding.tvCheckInMoodChip.text = "😊 Mood: $moodDesc"

                val energyDesc = when (checkIn.energyRating) {
                    1 -> "1/5 • Low"
                    2 -> "2/5 • Tired"
                    3 -> "3/5 • Fair"
                    4 -> "4/5 • Active"
                    5 -> "5/5 • Peak"
                    else -> "${checkIn.energyRating}/5"
                }
                binding.tvCheckInEnergyChip.text = "⚡ Energy: $energyDesc"

                val stressDesc = when (checkIn.stressRating) {
                    1 -> "1/5 • Calm"
                    2 -> "2/5 • Low"
                    3 -> "3/5 • Medium"
                    4 -> "4/5 • High"
                    5 -> "5/5 • Severe"
                    else -> "${checkIn.stressRating}/5"
                }
                binding.tvCheckInStressChip.text = "🧘 Stress: $stressDesc"

                val sleepDesc = when (checkIn.sleepRating) {
                    1 -> "1/5 • Poor"
                    2 -> "2/5 • Restless"
                    3 -> "3/5 • Fair"
                    4 -> "4/5 • Good"
                    5 -> "5/5 • Restful"
                    else -> "${checkIn.sleepRating}/5"
                }
                binding.tvCheckInSleepChip.text = "🌙 Sleep: $sleepDesc"

                if (!checkIn.notes.isNullOrBlank()) {
                    binding.tvCheckInNotes.visibility = View.VISIBLE
                    binding.tvCheckInNotes.text = "“${checkIn.notes}”"
                } else {
                    binding.tvCheckInNotes.visibility = View.GONE
                }
            } else {
                binding.layoutCheckInMetrics.visibility = View.GONE
                binding.tvCheckInNotes.visibility = View.GONE
                binding.tvCheckInPromptTitle.text = "Today's Wellbeing Check-In"
                binding.tvCheckInPromptSubtitle.text = "Track your mood, stress & sleep today"
                binding.tvCheckInActionText.text = "Check In →"
            }
        }

        // 3. Observe Digital Wellbeing
        wellbeingViewModel.digitalWellbeing.observe(viewLifecycleOwner) { metric ->
            if (metric != null && !metric.isEstimatedSample) {
                val totalHours = metric.totalScreenMinutes / 60
                val totalMins = metric.totalScreenMinutes % 60
                binding.tvHomeTotalScreenTime.text = "${totalHours}h ${totalMins}m"

                val lateHours = metric.lateNightMinutes / 60
                val lateMins = metric.lateNightMinutes % 60
                binding.tvHomeLateNightTime.text = if (lateHours > 0) "${lateHours}h ${lateMins}m" else "${lateMins}m"

                binding.tvHomeUnlocksCount.text = "${metric.unlocksCount}"

                val topCategory = metric.appCategoryBreakdown.maxByOrNull { it.value }
                if (topCategory != null) {
                    val catHours = topCategory.value / 60
                    val catMins = topCategory.value % 60
                    val timeStr = if (catHours > 0) "${catHours}h ${catMins}m" else "${catMins}m"
                    binding.tvHomeTopAppCategory.text = "Top: ${topCategory.key} ($timeStr)"
                } else {
                    binding.tvHomeTopAppCategory.text = "Daily screen time & digital balance"
                }
            } else {
                binding.tvHomeTotalScreenTime.text = "--"
                binding.tvHomeLateNightTime.text = "--"
                binding.tvHomeUnlocksCount.text = "--"
                binding.tvHomeTopAppCategory.text = "Tap to sync device usage access"
            }
        }

        // 4. Observe Personalized Recommendations
        wellbeingViewModel.recommendations.observe(viewLifecycleOwner) { recommendations ->
            recommendationAdapter.submitList(recommendations)
        }
    }

    private fun navigateToAssessmentResult(assessment: AssessmentResult) {
        val bundle = Bundle().apply {
            putString("KEY_RISK_LEVEL", assessment.riskLevel)
            putFloat("KEY_OVERALL_SCORE", assessment.overallScore)
            putFloat("KEY_SCORE_MOOD", assessment.categoryScores["mood"] ?: 0.15f)
            putFloat("KEY_SCORE_ANXIETY", assessment.categoryScores["anxiety"] ?: 0.20f)
            putFloat("KEY_SCORE_STRESS", assessment.categoryScores["stress"] ?: 0.25f)
            putFloat("KEY_SCORE_SLEEP", assessment.categoryScores["sleep"] ?: 0.10f)
        }
        findNavController().navigate(R.id.action_home_to_assessmentResult, bundle)
    }

    override fun onResume() {
        super.onResume()
        wellbeingViewModel.loadLatestData()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
