package in.kvapps.wirelessstart.enums;

public enum AccessStatus {
    OWNER("Owner"),
    TRUSTED("Trusted"),
    REVOKED("Revoked");

    private final String label;

    AccessStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
