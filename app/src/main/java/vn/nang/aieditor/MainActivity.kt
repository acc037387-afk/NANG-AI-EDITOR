package vn.nang.aieditor

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import vn.nang.aieditor.ui.AppViewModel
import vn.nang.aieditor.ui.NangRoot
import vn.nang.aieditor.ui.Tab
import vn.nang.aieditor.ui.theme.NangTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            NangTheme {
                val vm: AppViewModel = viewModel()
                NangRoot(vm)
            }
        }
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_SEND_MULTIPLE -> @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.firstOrNull()
            else -> null
        }
        if (uri != null) {
            val vm = androidx.lifecycle.ViewModelProvider(this)[AppViewModel::class.java]
            vm.addMedia(uri)
            vm.tab = Tab.STUDIO
            intent.action = null
        }
    }
}
