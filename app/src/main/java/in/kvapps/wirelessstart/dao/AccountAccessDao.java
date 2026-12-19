package in.kvapps.wirelessstart.dao;

import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Query;
import androidx.room.Upsert;

import in.kvapps.wirelessstart.model.AccountAccessEntity;

@Dao
public interface AccountAccessDao {

    @Upsert
    void upsert(AccountAccessEntity entity);

    @Query("SELECT * FROM account_access WHERE role = 'OWNER' LIMIT 1")
    AccountAccessEntity getOwnerAccount();

    @Query("SELECT * FROM account_access WHERE email = :email LIMIT 1")
    AccountAccessEntity getByEmail(@NonNull String email);

    @Query("DELETE FROM account_access")
    void clearAll();
}