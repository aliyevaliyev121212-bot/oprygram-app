package app.oprygram

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import app.oprygram.session.SessionViewModel
import app.oprygram.ui.RootScreen
import app.oprygram.ui.theme.OpryGramTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: SessionViewModel = viewModel()
            OpryGramTheme(useDynamicColor = vm.dynamicColorEnabled) {
                RootScreen(vm)
            }
        }
    }
}
