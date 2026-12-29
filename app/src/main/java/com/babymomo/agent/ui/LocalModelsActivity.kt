package com.babymomo.agent.ui

import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.babymomo.agent.BabymomoEngine
import com.babymomo.agent.data.Prefs
import com.babymomo.agent.databinding.ActivityLocalModelsBinding
import com.babymomo.agent.llm.ModelCatalog
import com.babymomo.agent.llm.RecommendedModel
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class LocalModelsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLocalModelsBinding
    private var isDownloading = false

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importLocalModel(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this)
        BabymomoEngine.init(this)
        binding = ActivityLocalModelsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyScreenInsets(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        binding.switchPreferOffline.isChecked = Prefs.preferOfflineLocal
        binding.switchPreferOffline.setOnCheckedChangeListener { _, isChecked ->
            Prefs.preferOfflineLocal = isChecked
        }

        binding.btnPickLocalFile.setOnClickListener {
            filePickerLauncher.launch(arrayOf("*/*"))
        }

        binding.btnClearLocalModel.setOnClickListener {
            Prefs.localModelPath = ""
            refreshUi()
        }

        refreshUi()
    }

    private fun refreshUi() {
        val current = Prefs.localModelPath
        binding.tvActiveModelPath.text = if (current.isBlank()) {
            "None selected"
        } else {
            current.substringAfterLast('/')
        }

        renderRecommendedModels()
        renderDownloadedModels()
    }

    private fun renderRecommendedModels() {
        binding.llRecommendedModels.removeAllViews()
        for (model in ModelCatalog.recommendedModels) {
            val card = MaterialCardView(this).apply {
                radius = 32f
                strokeWidth = 2
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 20 }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(32, 28, 32, 28)
            }
            val title = TextView(this).apply {
                text = "${model.name} (${model.format})"
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val sub = TextView(this).apply {
                text = model.sizeLabel
                textSize = 12f
            }
            val btn = MaterialButton(this).apply {
                val existing = File(BabymomoEngine.modelDownloader.modelsDir(), model.filename)
                text = if (existing.exists()) "Use Downloaded" else "Download GGUF"
                setOnClickListener {
                    if (existing.exists()) {
                        Prefs.localModelPath = existing.absolutePath
                        refreshUi()
                        Toast.makeText(this@LocalModelsActivity, "Selected ${model.filename}", Toast.LENGTH_SHORT).show()
                    } else {
                        startDownload(model)
                    }
                }
            }
            row.addView(title)
            row.addView(sub)
            row.addView(btn)
            card.addView(row)
            binding.llRecommendedModels.addView(card)
        }
    }

    private fun renderDownloadedModels() {
        binding.llDownloadedModels.removeAllViews()
        val files = BabymomoEngine.modelDownloader.listDownloadedModels()
        if (files.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No downloaded or imported models yet."
                textSize = 13f
            }
            binding.llDownloadedModels.addView(empty)
            return
        }

        for (file in files) {
            val card = MaterialCardView(this).apply {
                radius = 32f
                strokeWidth = 2
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = 16 }
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(32, 24, 32, 24)
            }
            val mb = file.length() / (1024 * 1024)
            val title = TextView(this).apply {
                text = "${file.name} (${mb} MB)"
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val btnUse = MaterialButton(this).apply {
                text = if (Prefs.localModelPath == file.absolutePath) "Active" else "Select"
                isEnabled = Prefs.localModelPath != file.absolutePath
                setOnClickListener {
                    Prefs.localModelPath = file.absolutePath
                    refreshUi()
                }
            }
            val btnDelete = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Delete"
                setOnClickListener {
                    if (Prefs.localModelPath == file.absolutePath) {
                        Prefs.localModelPath = ""
                    }
                    file.delete()
                    refreshUi()
                }
            }
            actions.addView(btnUse)
            actions.addView(btnDelete)
            row.addView(title)
            row.addView(actions)
            card.addView(row)
            binding.llDownloadedModels.addView(card)
        }
    }

    private fun startDownload(model: RecommendedModel) {
        if (isDownloading) {
            Toast.makeText(this, "A download is already in progress.", Toast.LENGTH_SHORT).show()
            return
        }
        isDownloading = true
        binding.cardDownloadProgress.visibility = View.VISIBLE
        binding.tvDownloadStatus.text = "Starting background download: ${model.filename}..."
        binding.progressDownload.isIndeterminate = true
        com.babymomo.agent.service.ModelDownloadService.startDownload(this, model.url, model.filename)

        lifecycleScope.launch {
            BabymomoEngine.modelDownloader.state.collect { st ->
                if (st == null) return@collect
                if (st.active) {
                    isDownloading = true
                    binding.cardDownloadProgress.visibility = View.VISIBLE
                    if (st.percent >= 0) {
                        binding.progressDownload.isIndeterminate = false
                        binding.progressDownload.progress = st.percent
                        binding.tvDownloadStatus.text = "Downloading ${st.filename}: ${st.percent}% (${st.downloadedMb} / ${st.totalMb} MB)"
                    } else {
                        binding.progressDownload.isIndeterminate = true
                        binding.tvDownloadStatus.text = "Downloading ${st.filename}: ${st.downloadedMb} MB"
                    }
                } else {
                    isDownloading = false
                    binding.cardDownloadProgress.visibility = View.GONE
                    if (st.done) {
                        Toast.makeText(this@LocalModelsActivity, "Downloaded & activated ${st.filename}", Toast.LENGTH_LONG).show()
                        refreshUi()
                    } else if (st.error != null) {
                        Toast.makeText(this@LocalModelsActivity, "Download paused/failed: ${st.error}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun importLocalModel(uri: Uri) {
        val name = queryFileName(uri) ?: "imported_model.gguf"
        val lower = name.lowercase()
        if (!lower.endsWith(".gguf") && !lower.endsWith(".task") && !lower.endsWith(".litertlm")) {
            Toast.makeText(this, "Please select a .gguf, .task, or .litertlm model file.", Toast.LENGTH_LONG).show()
            return
        }
        binding.cardDownloadProgress.visibility = View.VISIBLE
        binding.progressDownload.isIndeterminate = true
        binding.tvDownloadStatus.text = "Importing $name..."

        lifecycleScope.launch {
            val target = withContext(Dispatchers.IO) {
                val dest = File(BabymomoEngine.modelDownloader.modelsDir(), name)
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
                dest
            }
            binding.cardDownloadProgress.visibility = View.GONE
            if (target.exists() && target.length() > 1024) {
                Prefs.localModelPath = target.absolutePath
                Toast.makeText(this@LocalModelsActivity, "Imported $name", Toast.LENGTH_SHORT).show()
                refreshUi()
            } else {
                Toast.makeText(this@LocalModelsActivity, "Failed to import model.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun queryFileName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
