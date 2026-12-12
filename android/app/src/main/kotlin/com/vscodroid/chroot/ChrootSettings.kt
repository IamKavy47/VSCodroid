package com.vscodroid.chroot

import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import java.security.SecureRandom

/**
 * Everything the user can configure, stored in the app's private preferences.
 *
 * Defaults match the setup in docs/CHROOT.md: Debian under chroot-distro, with
 * openvscode-server unpacked in /opt/openvscode-server inside it.
 */
class ChrootSettings(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var distro: String
        get() = prefs.getString(KEY_DISTRO, DEFAULT_DISTRO) ?: DEFAULT_DISTRO
        set(value) = prefs.edit { putString(KEY_DISTRO, value.trim()) }

    var port: Int
        get() = prefs.getInt(KEY_PORT, DEFAULT_PORT)
        set(value) = prefs.edit { putInt(KEY_PORT, value) }

    /** Folder opened in the editor, as a path inside the chroot. */
    var folder: String
        get() = prefs.getString(KEY_FOLDER, DEFAULT_FOLDER) ?: DEFAULT_FOLDER
        set(value) = prefs.edit { putString(KEY_FOLDER, value.trim()) }

    /**
     * The host command that runs one command inside the chroot. `{command}` stands for the
     * server command, already quoted as a single argument.
     */
    var launchTemplate: String
        get() = prefs.getString(KEY_LAUNCH_TEMPLATE, DEFAULT_LAUNCH_TEMPLATE) ?: DEFAULT_LAUNCH_TEMPLATE
        set(value) = prefs.edit { putString(KEY_LAUNCH_TEMPLATE, value.trim()) }

    /** Shell snippet run on the host just before [launchTemplate], for PATH and the like. */
    var hostSetup: String
        get() = prefs.getString(KEY_HOST_SETUP, DEFAULT_HOST_SETUP) ?: DEFAULT_HOST_SETUP
        set(value) = prefs.edit { putString(KEY_HOST_SETUP, value.trim()) }

    /** The command that runs the editor server inside the chroot. */
    var serverCommand: String
        get() = prefs.getString(KEY_SERVER_COMMAND, DEFAULT_SERVER_COMMAND) ?: DEFAULT_SERVER_COMMAND
        set(value) = prefs.edit { putString(KEY_SERVER_COMMAND, value.trim()) }

    /** Regular expression `pkill -f` uses to find the server when Stop is pressed. */
    var stopPattern: String
        get() = prefs.getString(KEY_STOP_PATTERN, DEFAULT_STOP_PATTERN) ?: DEFAULT_STOP_PATTERN
        set(value) = prefs.edit { putString(KEY_STOP_PATTERN, value.trim()) }

    /**
     * The access token the server is started with and the WebView presents.
     *
     * Generated once per install and kept, so a server that outlives the app is still
     * reachable the next time it opens. Hex only, so it is safe as a command-line
     * argument and cannot be read as an option.
     */
    val token: String
        get() {
            prefs.getString(KEY_TOKEN, null)?.takeIf { it.length >= MIN_TOKEN_LENGTH }?.let { return it }
            val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val fresh = bytes.joinToString("") { "%02x".format(it) }
            prefs.edit { putString(KEY_TOKEN, fresh) }
            return fresh
        }

    /** A plain snapshot for [LaunchCommand]. */
    fun toLaunchConfig() = LaunchConfig(
        distro = distro,
        port = port,
        token = token,
        folder = folder,
        launchTemplate = launchTemplate,
        hostSetup = hostSetup,
        serverCommand = serverCommand,
        stopPattern = stopPattern,
    )

    /** The address the WebView loads. */
    fun editorUrl(): String =
        "http://127.0.0.1:$port/?tkn=$token&folder=${Uri.encode(folder)}"

    /** Restores every editable field to its default. The access token is kept. */
    fun resetToDefaults() {
        prefs.edit {
            remove(KEY_DISTRO)
            remove(KEY_PORT)
            remove(KEY_FOLDER)
            remove(KEY_LAUNCH_TEMPLATE)
            remove(KEY_HOST_SETUP)
            remove(KEY_SERVER_COMMAND)
            remove(KEY_STOP_PATTERN)
        }
    }

    companion object {
        private const val PREFS_NAME = "chroot_settings"
        private const val KEY_DISTRO = "distro"
        private const val KEY_PORT = "port"
        private const val KEY_FOLDER = "folder"
        // A new key on purpose: the earlier "launch_prefix" setting had a different shape
        // (`... login <distro> --`) and must not be read as a template.
        private const val KEY_LAUNCH_TEMPLATE = "launch_template"
        private const val KEY_HOST_SETUP = "host_setup"
        private const val KEY_SERVER_COMMAND = "server_command"
        private const val KEY_STOP_PATTERN = "stop_pattern"
        private const val KEY_TOKEN = "token"
        private const val MIN_TOKEN_LENGTH = 32

        const val DEFAULT_DISTRO = "debian"
        const val DEFAULT_PORT = 3000
        const val DEFAULT_FOLDER = "/root"

        /**
         * chroot-distro 2.x: `chroot-distro command <distro> <command>`, which takes exactly one
         * quoted command string and runs it through `su - root -c` inside the chroot.
         */
        const val DEFAULT_LAUNCH_TEMPLATE = "chroot-distro command {distro} {command}"

        /** chroot-distro is usually installed in Termux, whose binaries root does not have on PATH. */
        const val DEFAULT_HOST_SETUP =
            "export PATH=/data/data/com.termux/files/usr/bin:\$PATH"

        const val DEFAULT_SERVER_COMMAND =
            "/opt/openvscode-server/bin/openvscode-server --host 127.0.0.1 --port {port} --connection-token {token}"

        /** Matches the node process openvscode-server (and VS Code's own server) ends up as. */
        const val DEFAULT_STOP_PATTERN = "server-main.js.*--port {port}"
    }
}
