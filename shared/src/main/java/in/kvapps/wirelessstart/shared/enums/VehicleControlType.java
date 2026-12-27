package in.kvapps.wirelessstart.shared.enums;

public enum VehicleControlType {
    START_STOP("START", "STOP", null),
    LOCK_UNLOCK("UNLOCK", "LOCK", "PWR"),
    UNKNOWN(null, null, null);

    private final String primaryActionText;
    private final String secondaryActionText;
    private final String tertiaryActionText;

    VehicleControlType(String primaryActionText, String secondaryActionText, String tertiaryActionText) {
        this.primaryActionText = primaryActionText;
        this.secondaryActionText = secondaryActionText;
        this.tertiaryActionText = tertiaryActionText;
    }

    public String getPrimaryActionText() {
        return primaryActionText;
    }

    public String getSecondaryActionText() {
        return secondaryActionText;
    }

    public String getTertiaryActionText() {
        return tertiaryActionText;
    }

    public boolean hasTertiaryAction() {
        return tertiaryActionText != null;
    }
}