package com.jarvis.assistant.automation.command

import org.json.JSONObject

/** Both direct transcripts and model fallback dispatch through CommandExecutor. */
internal object DeviceControlRouter {
    /** Normalize by actual executor semantics, not by the model's argument spelling. */
    fun actionKey(command: JarvisCommand): String? = when (command) {
        is JarvisCommand.Flash -> "flash:${command.enabled}"
        is JarvisCommand.Volume -> if (command.isRelative) "volume:relative:${command.delta > 0}"
            else "volume:set:${command.level.coerceIn(0, 100)}"
        is JarvisCommand.Brightness -> if (command.isRelative) "brightness:relative:${command.delta > 0}"
            else "brightness:set:${command.level.coerceIn(0, 100)}"
        is JarvisCommand.OpenApp -> "app:${command.packageName.trim().lowercase(java.util.Locale.ROOT)}"
        is JarvisCommand.Scroll -> "scroll:${command.direction.trim().lowercase(java.util.Locale.ROOT)}"
        JarvisCommand.Back -> "back"
        else -> null
    }

    fun decode(tool: String, args: JSONObject): JarvisCommand? {
        val control = DeviceControlArguments.decode(
            tool, args.opt("action"), args.opt("percentage"), args.opt("enabled")
        ) ?: return null
        val relative = control.operation != DeviceControlArguments.Operation.SET
        val direction = if (control.operation == DeviceControlArguments.Operation.INCREASE) 1 else -1
        return when (control.kind) {
            DeviceControlArguments.Kind.FLASHLIGHT -> JarvisCommand.Flash(control.enabled)
            DeviceControlArguments.Kind.VOLUME -> JarvisCommand.Volume(
                control.percentage, relative, if (relative) direction else 0
            )
            DeviceControlArguments.Kind.BRIGHTNESS -> JarvisCommand.Brightness(
                control.percentage, relative, if (relative) direction * 20 else 0
            )
        }
    }
}
