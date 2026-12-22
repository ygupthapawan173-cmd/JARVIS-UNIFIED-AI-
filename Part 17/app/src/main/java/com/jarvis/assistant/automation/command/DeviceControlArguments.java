package com.jarvis.assistant.automation.command;

import java.math.BigDecimal;

/** Strict decoder for Gemini device-control arguments. No coercion or default mutations. */
public final class DeviceControlArguments {
    private DeviceControlArguments() {}

    public enum Kind { VOLUME, BRIGHTNESS, FLASHLIGHT }
    public enum Operation { SET, INCREASE, DECREASE }

    public static final class Control {
        public final Kind kind;
        public final Operation operation;
        public final int percentage;
        public final boolean enabled;

        private Control(Kind kind, Operation operation, int percentage, boolean enabled) {
            this.kind = kind;
            this.operation = operation;
            this.percentage = percentage;
            this.enabled = enabled;
        }
    }

    public static Control decode(String tool, Object action, Object percentage, Object enabled) {
        if ("set_flashlight".equals(tool)) {
            if (!(enabled instanceof Boolean)) return null;
            return new Control(Kind.FLASHLIGHT, Operation.SET, 0, (Boolean) enabled);
        }
        Kind kind;
        if ("set_volume".equals(tool)) kind = Kind.VOLUME;
        else if ("set_brightness".equals(tool)) kind = Kind.BRIGHTNESS;
        else return null;

        if (!(action instanceof String)) return null;
        switch (((String) action).trim()) {
            case "set":
                if (!(percentage instanceof Number)) return null;
                try {
                    int value = new BigDecimal(percentage.toString()).intValueExact();
                    if (value < 0 || value > 100) return null;
                    return new Control(kind, Operation.SET, value, false);
                } catch (NumberFormatException | ArithmeticException e) {
                    return null;
                }
            case "increase":
                if (percentage != null) return null;
                return new Control(kind, Operation.INCREASE, 0, false);
            case "decrease":
                if (percentage != null) return null;
                return new Control(kind, Operation.DECREASE, 0, false);
            default:
                return null;
        }
    }
}
