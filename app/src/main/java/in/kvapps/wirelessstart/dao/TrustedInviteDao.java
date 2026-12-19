package in.kvapps.wirelessstart.dao;

import androidx.annotation.NonNull;
import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import in.kvapps.wirelessstart.model.TrustedInviteEntity;

@Dao
public interface TrustedInviteDao {

    @Query("SELECT * FROM trusted_invites ORDER BY vehicleName ASC")
    LiveData<List<TrustedInviteEntity>> observeAllInvites();

    @Query("SELECT * FROM trusted_invites WHERE inviteId = :inviteId LIMIT 1")
    TrustedInviteEntity getByInviteIdSync(@NonNull String inviteId);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsert(@NonNull TrustedInviteEntity invite);

    @Query("DELETE FROM trusted_invites WHERE inviteId = :inviteId")
    void deleteByInviteId(@NonNull String inviteId);

    @Query("DELETE FROM trusted_invites")
    void deleteAll();
}