package io.github.ghazalyabiodun.ultimatefreeze.ui

import android.content.ComponentCallbacks2
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import io.github.ghazalyabiodun.ultimatefreeze.UltimateFreezeApp
import io.github.ghazalyabiodun.ultimatefreeze.ui.theme.UfTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory(application as UltimateFreezeApp)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            UfTheme {
                MainScreen(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSystemState()
        viewModel.reloadApps()
    }

    override fun onStop() {
        super.onStop()
        viewModel.releaseUiState()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            viewModel.releaseUiState()
        } else {
            viewModel.releaseIconCache()
        }
    }
}
