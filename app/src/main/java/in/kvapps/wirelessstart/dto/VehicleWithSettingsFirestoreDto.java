package in.kvapps.wirelessstart.dto;

import androidx.annotation.Nullable;

import java.util.List;

public class VehicleWithSettingsFirestoreDto {

    @Nullable
    private String macAddress;

    @Nullable
    private String name;

    @Nullable
    private String ownerUid;

    @Nullable
    private String ownerEmail;

    @Nullable
    private List<String> memberUids;

    private long updatedAt;

    @Nullable
    private VehicleSettingsFirestoreDto settings;

    @Nullable
    private List<AccessSlot> slots;

    public VehicleWithSettingsFirestoreDto() {
    }

    public VehicleWithSettingsFirestoreDto(@Nullable String macAddress,
                                           @Nullable String name,
                                           @Nullable String ownerUid,
                                           @Nullable String ownerEmail,
                                           @Nullable List<String> memberUids,
                                           long updatedAt,
                                           @Nullable VehicleSettingsFirestoreDto settings,
                                           @Nullable List<AccessSlot> slots) {
        this.macAddress = macAddress;
        this.name = name;
        this.ownerUid = ownerUid;
        this.ownerEmail = ownerEmail;
        this.memberUids = memberUids;
        this.updatedAt = updatedAt;
        this.settings = settings;
        this.slots = slots;
    }

    @Nullable
    public String getMacAddress() { return macAddress; }
    public void setMacAddress(@Nullable String macAddress) { this.macAddress = macAddress; }

    @Nullable
    public String getName() { return name; }
    public void setName(@Nullable String name) { this.name = name; }

    @Nullable
    public String getOwnerUid() { return ownerUid; }
    public void setOwnerUid(@Nullable String ownerUid) { this.ownerUid = ownerUid; }

    @Nullable
    public String getOwnerEmail() { return ownerEmail; }
    public void setOwnerEmail(@Nullable String ownerEmail) { this.ownerEmail = ownerEmail; }

    @Nullable
    public List<String> getMemberUids() { return memberUids; }
    public void setMemberUids(@Nullable List<String> memberUids) { this.memberUids = memberUids; }

    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }

    @Nullable
    public VehicleSettingsFirestoreDto getSettings() { return settings; }
    public void setSettings(@Nullable VehicleSettingsFirestoreDto settings) { this.settings = settings; }

    @Nullable
    public List<AccessSlot> getSlots() { return slots; }
    public void setSlots(@Nullable List<AccessSlot> slots) { this.slots = slots; }
}