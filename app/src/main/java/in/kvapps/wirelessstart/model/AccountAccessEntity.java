package in.kvapps.wirelessstart.model;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Ignore;
import androidx.room.PrimaryKey;

import in.kvapps.wirelessstart.enums.AuthRole;

@Entity(tableName = "account_access")
public class AccountAccessEntity {

    @PrimaryKey
    @NonNull
    private String email;

    private String displayName;
    private String role; // Stored as "OWNER" only for the first time sign in, null for all others
    private long updatedAt;

    public AccountAccessEntity() {
        this.email = "";
        this.role = AuthRole.UNKNOWN.name();
    }

    @Ignore
    public AccountAccessEntity(
            @NonNull String email,
            @NonNull String displayName,
            AuthRole role,
            long updatedAt
    ) {
        this.email = email;
        this.displayName = displayName;
        setRoleEnum(role);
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

    @NonNull
    public AuthRole getRoleEnum() {
        if (role == null || role.isEmpty()) {
            return AuthRole.UNKNOWN;
        }
        try {
            return AuthRole.valueOf(role);
        } catch (IllegalArgumentException ex) {
            return AuthRole.UNKNOWN;
        }
    }

    public void setRoleEnum(AuthRole roleEnum) {
        this.role = (roleEnum == null ? AuthRole.UNKNOWN : roleEnum).name();
    }

    public static String deriveNameFromEmail(@NonNull String email) {
        int atIndex = email.indexOf('@');
        String prefix = atIndex > 0 ? email.substring(0, atIndex) : email;
        if (prefix.isEmpty()) return "Owner";
        return Character.toUpperCase(prefix.charAt(0)) + prefix.substring(1);
    }
}