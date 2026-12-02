package com.mindguard.ai.ui.wellbeing

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import com.google.android.material.button.MaterialButton
import com.mindguard.ai.MindGuardApp
import com.mindguard.ai.R
import java.util.Calendar

class DigitalWellbeingFragment : Fragment() {

    private val viewModel: WellbeingViewModel by viewModels {
        val appContainer = (requireActivity().application as MindGuardApp).container
        WellbeingViewModelFactory(appContainer.wellbeingRepository, appContainer.authRepository)
    }

    private lateinit var btnGrantUsageAccess: MaterialButton

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_digital_wellbeing, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val btnBack: ImageButton = view.findViewById(R.id.btnBack)
        val tvTotalScreenTime: TextView = view.findViewById(R.id.tvTotalScreenTime)
        val tvLongestSession: TextView = view.findViewById(R.id.tvLongestSession)
        val tvLateNightTime: TextView = view.findViewById(R.id.tvLateNightTime)
        val tvUnlocksCount: TextView = view.findViewById(R.id.tvUnlocksCount)
        val tvGuidanceBody: TextView = view.findViewById(R.id.tvGuidanceBody)
        val tvCategorySummary: TextView = view.findViewById(R.id.tvCategorySummary)
        val btnTakeDetox: MaterialButton = view.findViewById(R.id.btnTakeDetox)
        btnGrantUsageAccess = view.findViewById(R.id.btnGrantUsageAccess)

        btnBack.setOnClickListener {
            findNavController().navigateUp()
        }

        btnTakeDetox.setOnClickListener {
            findNavController().navigate(R.id.action_digitalWellbeing_to_breathing)
        }

        btnGrantUsageAccess.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {}
        }

        viewModel.digitalWellbeing.observe(viewLifecycleOwner) { metric ->
            if (metric != null && !metric.isEstimatedSample) {
                val hours = metric.totalScreenMinutes / 60
                val mins = metric.totalScreenMinutes % 60
                tvTotalScreenTime.text = "${hours}h ${mins}m"

                val longestH = metric.longestSessionMinutes / 60
                val longestM = metric.longestSessionMinutes % 60
                tvLongestSession.text = if (longestH > 0) "${longestH}h ${longestM}m" else "${longestM}m"

                val lateNightH = metric.lateNightMinutes / 60
                val lateNightM = metric.lateNightMinutes % 60
                tvLateNightTime.text = if (lateNightH > 0) "${lateNightH}h ${lateNightM}m" else "${lateNightM}m"

                tvUnlocksCount.text = "${metric.unlocksCount}"

                if (metric.appCategoryBreakdown.isNotEmpty()) {
                    tvCategorySummary.text = metric.appCategoryBreakdown.entries
                        .sortedByDescending { it.value }
                        .joinToString("\n") { (cat, m) ->
                            val h = m / 60
                            val rem = m % 60
                            val formatted = if (h > 0) "${h}h ${rem}m" else "${rem}m"
                            "• $cat: $formatted"
                        }
                } else {
                    tvCategorySummary.text = "No per-category breakdown available yet."
                }

                if (metric.longestSessionMinutes >= 120) {
                    tvGuidanceBody.text = "You have had a long single-app screen session (over 2 hours). Consider stepping away for 10 minutes to rest your eyes and practice mindful breathing."
                } else if (metric.totalScreenMinutes >= 360) {
                    tvGuidanceBody.text = "Total screen time exceeded 6 hours today. Periodic offline breaks help reduce cognitive fatigue."
                } else {
                    tvGuidanceBody.text = "Your recorded digital usage today looks balanced. Maintain periodic micro-breaks during active sessions."
                }
            } else {
                tvTotalScreenTime.text = "Permission Required"
                tvLongestSession.text = "--"
                tvLateNightTime.text = "--"
                tvUnlocksCount.text = "--"
                tvCategorySummary.text = "Enable Usage Access to measure real foreground app usage on this device."
                tvGuidanceBody.text = "No real usage data has been collected yet. Tap 'Enable Android Usage Access' above to sync device screen-time metrics."
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val hasPerm = hasUsageStatsPermission(requireContext())
        btnGrantUsageAccess.visibility = if (hasPerm) View.GONE else View.VISIBLE
        if (hasPerm) {
            collectAndSyncDeviceUsage()
        }
    }

    private fun hasUsageStatsPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    private fun collectAndSyncDeviceUsage() {
        val usageManager = requireContext().getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return
        val end = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis

        val stats = usageManager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end)
            ?.filter { it.totalTimeInForeground > 60_000L }
            .orEmpty()

        if (stats.isEmpty()) return

        var totalMillis = 0L
        var maxAppMillis = 0L
        val categoryMap = mutableMapOf<String, Long>()
        val pm = requireContext().packageManager

        for (item in stats) {
            val fg = item.totalTimeInForeground
            totalMillis += fg
            if (fg > maxAppMillis) maxAppMillis = fg

            val catLabel = try {
                val appInfo = pm.getApplicationInfo(item.packageName, 0)
                when (appInfo.category) {
                    ApplicationInfo.CATEGORY_SOCIAL -> "Social & Communication"
                    ApplicationInfo.CATEGORY_VIDEO,
                    ApplicationInfo.CATEGORY_AUDIO,
                    ApplicationInfo.CATEGORY_GAME -> "Entertainment & Media"
                    ApplicationInfo.CATEGORY_PRODUCTIVITY -> "Productivity"
                    else -> "General Apps"
                }
            } catch (_: Exception) {
                "General Apps"
            }
            categoryMap[catLabel] = (categoryMap[catLabel] ?: 0L) + (fg / 60_000L)
        }

        val totalMins = totalMillis / 60_000L
        val longestMins = maxAppMillis / 60_000L

        viewModel.syncDeviceDigitalWellbeing(
            totalScreenMinutes = totalMins,
            longestSessionMinutes = longestMins,
            lateNightMinutes = 0L,
            unlocksCount = stats.size,
            categoryBreakdown = categoryMap
        )
    }
}
