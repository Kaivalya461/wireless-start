package in.kvapps.wirelessstart.repository;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.dao.TrustedInviteDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.model.TrustedInviteEntity;

@Singleton
public class TrustedInviteRepository {

    public interface Callback<T> {
        void onComplete(@Nullable T result);
    }

    private final TrustedInviteDao inviteDao;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();

    @Inject
    public TrustedInviteRepository(@ApplicationContext Context context) {
        AppDatabase db = AppDatabase.getInstance(context);
        this.inviteDao = db.trustedInviteDao();
    }

    public LiveData<List<TrustedInviteEntity>> observeAllInvites() {
        return inviteDao.observeAllInvites();
    }

    public void getByInviteId(@NonNull String inviteId, @NonNull Callback<TrustedInviteEntity> callback) {
        dbExecutor.execute(() -> callback.onComplete(inviteDao.getByInviteIdSync(inviteId)));
    }

    public void upsertInvite(@NonNull TrustedInviteEntity invite, @Nullable Runnable onDone) {
        dbExecutor.execute(() -> {
            inviteDao.upsert(invite);
            if (onDone != null) {
                onDone.run();
            }
        });
    }

    public void deleteInviteById(@NonNull String inviteId, @Nullable Runnable onDone) {
        dbExecutor.execute(() -> {
            inviteDao.deleteByInviteId(inviteId);
            if (onDone != null) {
                onDone.run();
            }
        });
    }

    public void clearAll(@Nullable Runnable onDone) {
        dbExecutor.execute(() -> {
            inviteDao.deleteAll();
            if (onDone != null) {
                onDone.run();
            }
        });
    }
}