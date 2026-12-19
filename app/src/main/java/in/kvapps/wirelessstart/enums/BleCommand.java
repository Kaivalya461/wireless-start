package in.kvapps.wirelessstart.enums;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public enum BleCommand {
    UNLOCK((byte) 0x01, "Unlock / Start", true, BleResponseCommand.NONE),
    LOCK((byte) 0x02, "Lock / Stop", true, BleResponseCommand.NONE),
    POWER_STATE((byte) 0x03, "Command: Power State ON/OFF", true, BleResponseCommand.PWR_STATUS),
    TIME_SYNC((byte) 0x10, "Time Sync", true, BleResponseCommand.NONE),
    FAILSAFE_STATE((byte) 0x11, "Failsafe State", true, BleResponseCommand.NONE),
    SCHEDULED_RUN((byte) 0x12, "Scheduled Run", true, BleResponseCommand.NONE),
    GET_SCHEDULE((byte) 0x13, "GET_ENG_SCH", true, BleResponseCommand.SCHEDULE),
    GET_CONFIG((byte) 0x14, "Get Config", true, BleResponseCommand.CONF),
    GENERIC_TEXT((byte) 0x15, "Generic Text", false, BleResponseCommand.NONE),
    GET_PWR_STATE((byte) 0x16, "Get Power State", true, BleResponseCommand.PWR_STATUS),
    TELEMETRY_STATE((byte) 0x17, "Telemetry State", true, BleResponseCommand.NONE),
    ADD_TRUSTED_USER((byte) 0x21, "Add Trusted User", true, BleResponseCommand.SLOT_PROVISIONED),
    REVOKE_SLOT((byte) 0x22, "Revoke Slot", true, BleResponseCommand.NONE),
    GET_ALL_SLOTS((byte) 0x23, "Get All Slots", true, BleResponseCommand.SLOT),
    RESET_ALL_SLOTS((byte) 0x24, "Reset All Slots", true, BleResponseCommand.NONE);

    private final byte commandId;
    private final String displayText;
    private final boolean expectsAck;
    private final BleResponseCommand followUpResponse;

    BleCommand(byte commandId,
               @NonNull String displayText,
               boolean expectsAck,
               @NonNull BleResponseCommand followUpResponse) {
        this.commandId = commandId;
        this.displayText = displayText;
        this.expectsAck = expectsAck;
        this.followUpResponse = followUpResponse;
    }

    public byte getCommandId() {
        return commandId;
    }

    @NonNull
    public String getDisplayText() {
        return displayText;
    }

    public boolean expectsAck() {
        return expectsAck;
    }

    @NonNull
    public BleResponseCommand getFollowUpResponse() {
        return followUpResponse;
    }

    @NonNull
    public static BleCommand resolve(@Nullable String commandText) {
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