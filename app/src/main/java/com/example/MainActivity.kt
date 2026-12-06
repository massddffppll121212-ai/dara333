package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.ui.AssistantViewModel
import com.example.ui.SmartAssistantApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        val app = application as SmartAssistantApplication
        setContent {
            val viewModel: AssistantViewModel = viewModel(
                factory = AssistantViewModel.Factory(app, app.container)
            )
            SmartAssistantApp(viewModel = viewModel)
        }
    }
}
