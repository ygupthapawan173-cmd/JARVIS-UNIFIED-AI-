package com.jarvis.assistant.automation.command

import org.json.JSONObject

/** Both direct transcripts and model fallback dispatch through CommandExecutor. */
internal object DeviceControlRouter {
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
