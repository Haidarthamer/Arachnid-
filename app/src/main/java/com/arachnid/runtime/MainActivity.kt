package com.arachnid.runtime

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import com.arachnid.runtime.data.ArachnidController
import com.arachnid.runtime.ui.ArachnidApp
import com.arachnid.runtime.ui.theme.ArachnidTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val controller = ArachnidController(application)
        controller.ensureDirectories()
        setContent {
            ArachnidTheme {
                val remembered = remember { controller }
                ArachnidApp(remembered)
            }
        }
    }
}
