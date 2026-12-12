package com.vscodroid

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.vscodroid.chroot.ChrootServerService
import com.vscodroid.chroot.ChrootSettings
import com.vscodroid.chroot.PortProbe
import com.vscodroid.chroot.ServerLog
import com.vscodroid.chroot.ServerState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The control screen: start or stop the editor server in the chroot, change how it is
 * launched, read its log, and open the editor.
 *
 * Built in code rather than XML because it is a handful of controls and the layout
 * has no variants.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var settings: ChrootSettings
    private lateinit var statusView: TextView
    private lateinit var primaryButton: MaterialButton
    private lateinit var stopButton: MaterialButton

    private var state: ServerState = ServerState.Stopped

    /** A server answers on the port although this app did not start it (it outlived the app). */
    private var detectedElsewhere = false

    /** Set when the person asked to start and open: the editor opens as soon as the server is up. */
    private var openWhenReady = false

    private val requestNotifications =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* optional */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        settings = ChrootSettings(this)
        setContentView(buildContent())
        render()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ChrootServerService.state.collect { next ->
                    state = next
                    if (next is ServerState.Running && openWhenReady) {
                        openWhenReady = false
                        openEditor()
                    }
                    if (next is ServerState.Failed) openWhenReady = false
                    render()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            detectedElsewhere = withContext(Dispatchers.IO) { PortProbe.isOpen(settings.port) }
            render()
        }
    }

    // ---- content ------------------------------------------------------------------------

    private fun buildContent(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        val textColor = ContextCompat.getColor(this, R.color.colorOnSurface)

        column.addView(
            TextView(this).apply {
                setText(R.string.app_name)
                textSize = 28f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(textColor)
            },
        )
        column.addView(
            TextView(this).apply {
                setText(R.string.subtitle)
                textSize = 14f
                setTextColor(textColor)
                alpha = 0.7f
                setPadding(0, dp(4), 0, dp(24))
            },
        )
        statusView = TextView(this).apply {
            textSize = 16f
            setTextColor(textColor)
            setPadding(0, 0, 0, dp(24))
        }
        column.addView(statusView)

        primaryButton = MaterialButton(this).apply { setOnClickListener { onPrimary() } }
        column.addView(primaryButton, buttonParams())

        stopButton = outlinedButton(R.string.btn_stop) { stopServer() }
        column.addView(stopButton, buttonParams())
        column.addView(outlinedButton(R.string.btn_settings) { showSettings() }, buttonParams())
        column.addView(outlinedButton(R.string.btn_log) { showLog() }, buttonParams())
        column.addView(outlinedButton(R.string.btn_help) { showHelp() }, buttonParams())

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(column)
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return scroll
    }

    private fun outlinedButton(textRes: Int, onClick: () -> Unit): MaterialButton =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            setText(textRes)
            setOnClickListener { onClick() }
        }

    private fun buttonParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { bottomMargin = dp(12) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ---- state --------------------------------------------------------------------------

    private fun serverIsUp(): Boolean =
        state is ServerState.Running || (state is ServerState.Stopped && detectedElsewhere)

    private fun render() {
        statusView.text = when (val current = state) {
            ServerState.Stopped ->
                if (detectedElsewhere) getString(R.string.status_detected, settings.port)
                else getString(R.string.status_stopped)
            ServerState.Starting -> getString(R.string.status_starting)
            ServerState.Running -> getString(R.string.status_running, settings.port)
            is ServerState.Failed -> getString(R.string.status_failed, current.reason)
        }
        primaryButton.setText(if (serverIsUp()) R.string.btn_open_editor else R.string.btn_start_open)
        primaryButton.isEnabled = state !is ServerState.Starting
        stopButton.isEnabled = state is ServerState.Starting || serverIsUp()
    }

    private fun onPrimary() {
        if (serverIsUp()) openEditor() else startServer()
    }

    private fun startServer() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        openWhenReady = true
        ContextCompat.startForegroundService(
            this,
            Intent(this, ChrootServerService::class.java).setAction(ChrootServerService.ACTION_START),
        )
    }

    private fun stopServer() {
        openWhenReady = false
        detectedElsewhere = false
        startService(
            Intent(this, ChrootServerService::class.java).setAction(ChrootServerService.ACTION_STOP),
        )
        render()
    }

    private fun openEditor() {
        startActivity(Intent(this, EditorActivity::class.java))
    }

    // ---- dialogs ------------------------------------------------------------------------

    private fun showSettings() {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }

        fun field(labelRes: Int, value: String, numeric: Boolean = false): EditText {
            form.addView(
                TextView(this).apply {
                    setText(labelRes)
                    textSize = 12f
                    alpha = 0.7f
                    setPadding(0, dp(12), 0, 0)
                },
            )
            val input = EditText(this).apply {
                setText(value)
                inputType = if (numeric) {
                    InputType.TYPE_CLASS_NUMBER
                } else {
                    InputType.TYPE_CLASS_TEXT or
                        InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
                        InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
            }
            form.addView(
                input,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            return input
        }

        val distro = field(R.string.label_distro, settings.distro)
        val port = field(R.string.label_port, settings.port.toString(), numeric = true)
        val folder = field(R.string.label_folder, settings.folder)
        val template = field(R.string.label_launch_template, settings.launchTemplate)
        val hostSetup = field(R.string.label_host_setup, settings.hostSetup)
        val command = field(R.string.label_server_command, settings.serverCommand)
        val stopPattern = field(R.string.label_stop_pattern, settings.stopPattern)
        form.addView(
            TextView(this).apply {
                setText(R.string.settings_placeholders_note)
                textSize = 12f
                alpha = 0.7f
                setPadding(0, dp(16), 0, dp(8))
            },
        )

        val dialog: AlertDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_title)
            .setView(ScrollView(this).apply { addView(form) })
            .setPositiveButton(R.string.action_save, null)
            .setNegativeButton(R.string.action_cancel, null)
            .setNeutralButton(R.string.action_reset, null)
            .create()
        dialog.show()

        // Set after show() so a rejected value keeps the dialog open instead of closing it.
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val portValue = port.text.toString().trim().toIntOrNull()
            when {
                portValue == null || portValue !in 1024..65535 ->
                    Toast.makeText(this, R.string.settings_port_invalid, Toast.LENGTH_LONG).show()
                distro.text.isBlank() || template.text.isBlank() || command.text.isBlank() ->
                    Toast.makeText(this, R.string.settings_required, Toast.LENGTH_LONG).show()
                else -> {
                    settings.distro = distro.text.toString()
                    settings.port = portValue
                    settings.folder = folder.text.toString().ifBlank { ChrootSettings.DEFAULT_FOLDER }
                    settings.launchTemplate = template.text.toString()
                    settings.hostSetup = hostSetup.text.toString()
                    settings.serverCommand = command.text.toString()
                    settings.stopPattern = stopPattern.text.toString()
                    Toast.makeText(this, R.string.settings_saved, Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                    render()
                }
            }
        }
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            settings.resetToDefaults()
            Toast.makeText(this, R.string.settings_reset_done, Toast.LENGTH_LONG).show()
            dialog.dismiss()
            render()
        }
    }

    private fun showLog() {
        val body = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11f
            setTextIsSelectable(true)
            setPadding(dp(16), dp(8), dp(16), dp(8))
            text = ServerLog.text().ifEmpty { getString(R.string.log_empty) }
        }
        val scroll = ScrollView(this).apply { addView(body) }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.log_title)
            .setView(scroll)
            .setPositiveButton(R.string.action_close, null)
            .setNeutralButton(R.string.action_copy) { _, _ ->
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("server log", ServerLog.text()))
                Toast.makeText(this, R.string.log_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.action_clear) { _, _ -> ServerLog.clear() }
            .show()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showHelp() {
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.help_title)
            .setMessage(R.string.help_text)
            .setPositiveButton(R.string.action_close, null)
            .show()
        // Selectable, so the commands can be copied into a chroot shell.
        dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
    }
}
