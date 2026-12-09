package in.kvapps.wirelessstart.enums;

public enum BleCommand {
    UNLOCK((byte) 0x01, "Unlock / Start"),
    LOCK((byte) 0x02, "Lock / Stop"),
    POWER_STATE((byte) 0x03, "Power State"),
    TIME_SYNC((byte) 0x10, "Time Sync"),
    FAILSAFE_STATE((byte) 0x11, "Failsafe State"),
    SCHEDULED_RUN((byte) 0x12, "Scheduled Run"),
    GET_SCHEDULE((byte) 0x13, "GET_ENG_SCH"),
    GET_CONFIG((byte) 0x14, "Get Config"),
    GENERIC_TEXT((byte) 0x15, "Generic Text"),
    GET_PWR_STATE((byte) 0x16, "Get Power State"),
    TELEMETRY_STATE((byte) 0x17, "Telemetry State"),
    ADD_TRUSTED_USER((byte) 0x21, "Add Trusted User"),
    REVOKE_SLOT((byte) 0x22, "Revoke Slot"),
    GET_ALL_SLOTS((byte) 0x23, "Get All Slots");

    private final byte commandId;
    private final String displayText;

    BleCommand(byte commandId, String displayText) {
        this.commandId = commandId;
        this.displayText = displayText;
    }

    public byte getCommandId() {
        return commandId;
    }

    public String getDisplayText() {
        return displayText;
    }

    public static BleCommand resolve(String commandText) {
        if (commandText == null || commandText.isEmpty()) {
            return GENERIC_TEXT;
        }

        if (commandText.startsWith("UNLOCK") || commandText.startsWith("START")) {
            return UNLOCK;
        } else if (commandText.startsWith("LOCK") || commandText.startsWith("STOP")) {
            return LOCK;
        } else if (commandText.equals("PWR:ON") || commandText.equals("PWR:OFF")) {
            return POWER_STATE;
        } else if (commandText.equals("GET_PWR_STATE")) {
            return GET_PWR_STATE;
        } else if (commandText.startsWith("TIME:")) {
            return TIME_SYNC;
        } else if (commandText.equals("GET_CONFIG")) {
            return GET_CONFIG;
        } else if (commandText.startsWith("SCHED_RUN:")) {
            return SCHEDULED_RUN;
        } else if (commandText.equals("GET_ENG_SCH")) {
            return GET_SCHEDULE;
        } else if (commandText.startsWith("FAILSAFE:")) {
            return FAILSAFE_STATE;
        } else if (commandText.startsWith("TELEMETRY:")) {
            return TELEMETRY_STATE;
        } else if (commandText.equals("ADD_TRUSTED_USER")) {
            return ADD_TRUSTED_USER;
        } else if (commandText.startsWith("REVOKE_SLOT:")) {
            return REVOKE_SLOT;
        } else if (commandText.equals("GET_ALL_SLOTS")) {
            return GET_ALL_SLOTS;
        }

        return GENERIC_TEXT;
    }
}