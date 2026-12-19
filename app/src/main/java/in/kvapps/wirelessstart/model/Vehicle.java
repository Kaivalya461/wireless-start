package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.PrimaryKey;
import java.util.Objects;

@Entity(tableName = "vehicles")
public class Vehicle {
    @PrimaryKey
    @NonNull
    private String id;
    private String name;
    private String macAddress;

    @ColumnInfo(name = "is_default", defaultValue = "0")
    private boolean isDefault;

    @ColumnInfo(name = "is_active", defaultValue = "0")
    private boolean isActive;

    @ColumnInfo(name = "pending_initial_config", defaultValue = "0")
    @Deprecated()
    private boolean pendingInitialConfig;

    @ColumnInfo(name = "initial_config_complete", defaultValue = "0")
    private boolean initialConfigComplete = false;

    // Transient runtime UI states (ignored by Room database)
    @Ignore
    private boolean isConnected;
    @Ignore
    private String statusText = "SYSTEMS: OFFLINE";
    @Ignore
    private String voltage = "--.--V";
    @Ignore
    private boolean isBusy = false;
    @Ignore
    private boolean isPoweredOn = false;

    // Primary constructor for Room
    public Vehicle(@NonNull String id, String name, String macAddress) {
        this.id = id;
        this.name = name;
        this.macAddress = macAddress;
        this.isDefault = false;
        this.isConnected = false;
    }

    @NonNull
    public String getId() { return id; }
    public void setId(@NonNull String id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getMacAddress() { return macAddress; }
    public void setMacAddress(String macAddress) { this.macAddress = macAddress; }

    public boolean isDefault() { return isDefault; }
    public void setDefault(boolean aDefault) { isDefault = aDefault; }

    // Getters and Setters for UI Runtime States
    public boolean isConnected() { return isConnected; }
    public void setConnected(boolean connected) { isConnected = connected; }

    public String getStatusText() { return statusText; }
    public void setStatusText(String statusText) { this.statusText = statusText; }

    public String getVoltage() { return voltage; }
    public void setVoltage(String voltage) { this.voltage = voltage; }

    public boolean isBusy() { return isBusy; }
    public void setBusy(boolean busy) { isBusy = busy; }

    public boolean isPoweredOn() { return isPoweredOn; }
    public void setPoweredOn(boolean poweredOn) { isPoweredOn = poweredOn; }

    public boolean isActive() { return isActive; }
    public void setActive(boolean active) { isActive = active; }

    @Deprecated()
    public boolean isPendingInitialConfig() { return pendingInitialConfig; }
    @Deprecated()
    public void setPendingInitialConfig(boolean pendingInitialConfig) {
        this.pendingInitialConfig = pendingInitialConfig;
    }

    public boolean isInitialConfigComplete() { return initialConfigComplete; }
    public void setInitialConfigComplete(boolean initialConfigComplete) {
        this.initialConfigComplete = initialConfigComplete;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        Vehicle vehicle = (Vehicle) o;
        return id.equals(vehicle.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}