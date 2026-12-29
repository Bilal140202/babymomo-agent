package com.babymomo.agent.ui

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.babymomo.agent.automation.AutomationRule
import com.babymomo.agent.automation.AutomationScheduler
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.databinding.ActivityAutomationsBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch

class AutomationsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAutomationsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        binding = ActivityAutomationsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyScreenInsets(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.fabAddAutomation.setOnClickListener {
            showCreateRuleDialog()
        }

        renderRules()
    }

    override fun onResume() {
        super.onResume()
        renderRules()
    }

    private fun renderRules() {
        com.babymomo.agent.BabymomoEngine.init(this)
        val macros = com.babymomo.agent.BabymomoEngine.skillMemory.listSkills()
        val rules = AutomationScheduler.loadRules()
        binding.llAutomations.removeAllViews()
        binding.tvEmptyAutomations.visibility = if (rules.isEmpty() && macros.isEmpty()) View.VISIBLE else View.GONE

        if (macros.isNotEmpty()) {
            val header = TextView(this).apply {
                text = "Recorded Macros (1-Tap Replay)"
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(4, 8, 4, 12)
            }
            binding.llAutomations.addView(header)

            for (macro in macros) {
                val card = MaterialCardView(this).apply {
                    radius = 32f
                    strokeWidth = 2
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = 16 }
                }
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(32, 24, 32, 24)
                }
                val tvName = TextView(this).apply {
                    text = macro.goalNormalized
                    textSize = 15f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                }
                val tvSteps = TextView(this).apply {
                    text = "${macro.steps.size} steps • Ran ${macro.successCount}x"
                    textSize = 12f
                }
                val btnRun = MaterialButton(this).apply {
                    text = "▶ Run Macro"
                    setOnClickListener {
                        val intent = android.content.Intent(this@AutomationsActivity, MainActivity::class.java).apply {
                            putExtra("run_goal", macro.goalNormalized)
                            addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        startActivity(intent)
                        finish()
                    }
                }
                box.addView(tvName)
                box.addView(tvSteps)
                box.addView(btnRun)
                card.addView(box)
                binding.llAutomations.addView(card)
            }
        }

        for (rule in rules) {
            val card = MaterialCardView(this).apply {
                radius = 32f
                strokeWidth = 2
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 20 }
            }
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(32, 24, 32, 24)
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val tvTitle = TextView(this).apply {
                text = rule.name
                textSize = 16f
                setTypeface(null, android.graphics.Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val toggle = MaterialSwitch(this).apply {
                isChecked = rule.enabled
                setOnCheckedChangeListener { _, checked ->
                    AutomationScheduler.toggleRule(this@AutomationsActivity, rule.id, checked)
                }
            }
            topRow.addView(tvTitle)
            topRow.addView(toggle)

            val triggerDesc = when (rule.triggerType) {
                AutomationRule.TriggerType.SCHEDULED_PERIODIC -> "Every ${rule.intervalMinutes} min"
                AutomationRule.TriggerType.SCHEDULED_ONCE -> "Once after ${rule.delayMinutes} min"
                AutomationRule.TriggerType.NOTIFICATION -> "On notification (pkg='${rule.packageFilter}', kw='${rule.keywordFilter}')"
            }
            val tvMeta = TextView(this).apply {
                text = "$triggerDesc\nGoal: ${rule.goal}"
                textSize = 13f
            }

            val btnDelete = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Delete"
                setOnClickListener {
                    AutomationScheduler.deleteRule(this@AutomationsActivity, rule.id)
                    renderRules()
                }
            }

            container.addView(topRow)
            container.addView(tvMeta)
            if (rule.lastResult.isNotBlank()) {
                val tvLast = TextView(this).apply {
                    text = "Last: ${rule.lastResult}"
                    textSize = 11f
                }
                container.addView(tvLast)
            }
            container.addView(btnDelete)
            card.addView(container)
            binding.llAutomations.addView(card)
        }
    }

    private fun showCreateRuleDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val etName = EditText(this).apply { hint = "Rule name (e.g. Morning Battery Check)" }
        val etGoal = EditText(this).apply { hint = "Goal (e.g. termux: termux-battery-status)" }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@AutomationsActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Periodic Schedule (min >= 15)", "One-time Delay (min)", "Notification Trigger")
            )
        }
        val etMinutes = EditText(this).apply {
            hint = "Minutes (interval or delay)"
            setText("60")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val etPkg = EditText(this).apply { hint = "Package filter (for notification, optional)" }
        val etKeyword = EditText(this).apply { hint = "Keyword filter (for notification, optional)" }

        layout.addView(etName)
        layout.addView(etGoal)
        layout.addView(spinner)
        layout.addView(etMinutes)
        layout.addView(etPkg)
        layout.addView(etKeyword)

        MaterialAlertDialogBuilder(this)
            .setTitle("New Automation Rule")
            .setView(layout)
            .setPositiveButton("Create") { _, _ ->
                val name = etName.text.toString().trim()
                val goal = etGoal.text.toString().trim()
                if (name.isEmpty() || goal.isEmpty()) {
                    Toast.makeText(this, "Name and goal are required", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val mins = etMinutes.text.toString().toLongOrNull() ?: 60L
                val type = when (spinner.selectedItemPosition) {
                    0 -> AutomationRule.TriggerType.SCHEDULED_PERIODIC
                    1 -> AutomationRule.TriggerType.SCHEDULED_ONCE
                    else -> AutomationRule.TriggerType.NOTIFICATION
                }
                val rule = AutomationRule(
                    name = name,
                    goal = goal,
                    triggerType = type,
                    intervalMinutes = mins.coerceAtLeast(15L),
                    delayMinutes = mins.coerceAtLeast(0L),
                    packageFilter = etPkg.text.toString().trim(),
                    keywordFilter = etKeyword.text.toString().trim(),
                    enabled = true
                )
                AutomationScheduler.addOrUpdateRule(this, rule)
                renderRules()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
