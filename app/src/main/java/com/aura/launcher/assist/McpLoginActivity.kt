package com.aura.launcher.assist

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.aura.launcher.AuraApp
import com.aura.launcher.MainActivity
import kotlinx.coroutines.launch

/**
 * Where the MCP login page sends the person back
 * (com.villamediana.launcher:/mcp-oauth?code=…). Nothing to see: it hands the
 * code over, and the assistant's settings show how it went.
 */
class McpLoginActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val back = intent?.data
        val app = application as AuraApp
        // On the app's scope: finishing this screen must not cut the exchange short.
        if (back != null) app.scope.launch { app.mcp.finishLogin(back) }
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_SETTINGS, "ia")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }
}
