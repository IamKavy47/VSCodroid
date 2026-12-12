package com.vscodroid.chroot

/**
 * Pure string building for the two shell scripts the app hands to `su -c`.
 *
 * Kept free of Android types so it can be read, and tested, on its own. Everything the
 * user can edit in Settings ends up here, so everything that reaches a shell is quoted
 * with [shellQuote] or comes from the user's own configuration, which is theirs to run.
 */

/** Quotes [value] so a POSIX shell reads it back as exactly one literal word. */
fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

/** Replaces `{name}` with the matching value. Unknown placeholders are left as written. */
fun expandPlaceholders(template: String, values: Map<String, String>): String {
    var out = template
    for ((name, value) in values) out = out.replace("{$name}", value)
    return out
}

/**
 * Turns a `pkill -f` pattern into one that cannot match the shell running `pkill`.
 *
 * `pkill -f` compares the pattern with every process's full command line, and the
 * `sh -c` that runs it has the pattern in its own command line. Without this, the stop
 * script kills itself before it reaches the editor server. Writing the first character
 * as a one-character bracket expression (`[s]erver`) matches the same text but no longer
 * matches its own spelling.
 */
fun selfExcludingPattern(pattern: String): String {
    val first = pattern.firstOrNull() ?: return pattern
    val safe = first.isLetterOrDigit() || first == '-' || first == '/' || first == '_'
    return if (safe) "[" + first + "]" + pattern.substring(1) else pattern
}

/** A plain snapshot of the settings the scripts are built from. No Android types, so it can be tested. */
data class LaunchConfig(
    val distro: String,
    val port: Int,
    val token: String,
    val folder: String,
    val launchTemplate: String,
    val hostSetup: String,
    val serverCommand: String,
    val stopPattern: String,
)

/** The values a [LaunchConfig] offers to `{placeholders}` in its templates. */
fun placeholderValues(config: LaunchConfig): Map<String, String> = mapOf(
    "distro" to config.distro,
    "port" to config.port.toString(),
    "token" to config.token,
    "folder" to config.folder,
)

object LaunchCommand {

    private const val COMMAND_PLACEHOLDER = "{command}"

    /**
     * The script that starts the editor server.
     *
     * Shape: `<host setup>; <launch template>`, where the template's `{command}` is replaced by
     * the server command prefixed with `exec` and quoted as one shell word.
     *
     * One word, because chroot-distro's `command <distro> <command>` takes exactly one command
     * string and hands it to `su - root -c` inside the chroot. The `exec` makes the server
     * replace that inner shell instead of running beside it. If the template has no `{command}`
     * the quoted command is appended as its last argument.
     */
    fun startScript(config: LaunchConfig): String {
        val values = placeholderValues(config)
        val inner = expandPlaceholders(config.serverCommand, values).trim()
        val host = expandPlaceholders(config.hostSetup, values).trim()
        val quoted = shellQuote("exec $inner")
        // {command} is filled in last, so nothing inside the server command is expanded twice.
        val template = expandPlaceholders(config.launchTemplate, values).trim()
        val run = if (template.contains(COMMAND_PLACEHOLDER)) {
            template.replace(COMMAND_PLACEHOLDER, quoted)
        } else {
            "$template $quoted"
        }
        return if (host.isEmpty()) run else "$host; $run"
    }

    /**
     * The script that stops it: TERM, wait up to eight seconds for the process to go,
     * then KILL whatever is left. Always exits 0 so a server that was already gone is
     * not reported as a failure.
     */
    fun stopScript(config: LaunchConfig): String {
        val values = placeholderValues(config)
        val pattern = selfExcludingPattern(expandPlaceholders(config.stopPattern, values).trim())
        val quoted = shellQuote(pattern)
        return "pkill -TERM -f $quoted; " +
            "i=0; while pgrep -f $quoted >/dev/null 2>&1 && [ \$i -lt 8 ]; do sleep 1; i=\$((i+1)); done; " +
            "pkill -KILL -f $quoted; true"
    }

    /** Removes the access token from text that is about to be shown or logged. */
    fun redact(text: String, token: String): String =
        if (token.isEmpty()) text else text.replace(token, "***")
}
