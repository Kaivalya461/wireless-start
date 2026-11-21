package in.kvapps.wirelessstart.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import in.kvapps.wirelessstart.model.AccountAccessEntity;

@Dao
public interface AccountAccessDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsert(AccountAccessEntity entity);

    @Query("SELECT * FROM account_access ORDER BY updatedAt DESC LIMIT 1")
    AccountAccessEntity getActiveAccount();

    @Query("DELETE FROM account_access")
    void clearAll();
}