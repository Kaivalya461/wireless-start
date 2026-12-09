package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "account_access")
public class AccountAccessEntity {

    @PrimaryKey
    @NonNull
    private String email;

    private String displayName;
    private String role; // OWNER only for the first sign-in time. null for rest of the entries.
    private long updatedAt;

    public AccountAccessEntity(@NonNull String email, String displayName, long updatedAt) {
        this.email = email;
        this.displayName = displayName;
        this.updatedAt = updatedAt;
    }

    @NonNull
    public String getEmail() {
        return email;
    }

    public void setEmail(@NonNull String email) {
        this.email = email;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String displayName) {
        this.displayName = displayName;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(long updatedAt) {
        this.updatedAt = updatedAt;
    }
}