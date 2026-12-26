package com.example

import android.os.Bundle
import android.view.DragEvent
import androidx.activity.viewModels
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.PoserScreen
import com.example.ui.theme.MagicPoserTheme
import com.example.viewmodel.PoserViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val poserViewModel by viewModels<PoserViewModel>()
        // Accept multi-item file drags over both the GL viewport and the Compose pose library.
        window.decorView.setOnDragListener { _, event ->
            when (event.action) {
                DragEvent.ACTION_DRAG_STARTED -> event.clipDescription != null
                DragEvent.ACTION_DROP -> {
                    val clip = event.clipData ?: return@setOnDragListener false
                    val files = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                    if (files.isEmpty()) return@setOnDragListener false
                    val permissions = requestDragAndDropPermissions(event)
                    poserViewModel.importFiles(applicationContext, files) { permissions?.release() }
                    true
                }
                else -> true
            }
        }
        setContent {
            MagicPoserTheme {
                val uiState by poserViewModel.uiState.collectAsStateWithLifecycle()
                PoserScreen(
                    uiState = uiState,
                    viewModel = poserViewModel
                )
            }
        }
    }
}
