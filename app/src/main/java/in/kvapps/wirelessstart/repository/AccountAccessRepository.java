package in.kvapps.wirelessstart.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.dao.AccountAccessDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.model.AccountAccessEntity;

@Singleton
public class AccountAccessRepository {

    @FunctionalInterface
    public interface Callback<T> {
        void onResult(@Nullable T result);
    }

    private final AccountAccessDao accountAccessDao;
    private final ExecutorService executorService;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Inject
    public AccountAccessRepository(@ApplicationContext @NonNull Context context) {
        Context appContext = context.getApplicationContext();
        AppDatabase db = AppDatabase.getInstance(appContext);
        this.accountAccessDao = db.accountAccessDao();
        this.executorService = Executors.newSingleThreadExecutor();
    }

    // --- Private Synchronous / Background-thread calls ---

    public AccountAccessEntity getOwnerAccount() {
        return accountAccessDao.getOwnerAccount();
    }

    private void upsertSync(AccountAccessEntity entity) {
        accountAccessDao.upsert(entity);
    }

    private void clearAllSync() {
        accountAccessDao.clearAll();
    }

    // --- Asynchronous / Off-main-thread helpers ---

    public void getOwnerAccountAsync(@NonNull Callback<AccountAccessEntity> callback) {
        executorService.execute(() -> {
            AccountAccessEntity account = getOwnerAccount();
            mainHandler.post(() -> callback.onResult(account));
        });
    }

    public void upsert(AccountAccessEntity entity) {
        executorService.execute(() -> upsertSync(entity));
    }

    public void upsert(AccountAccessEntity entity, @Nullable Runnable onComplete) {
        executorService.execute(() -> {
            upsertSync(entity);
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }

    public AccountAccessEntity getByEmail(@NonNull String email) {
        return accountAccessDao.getByEmail(email);
    }

    public void getByEmailAsync(@NonNull String email, @NonNull Callback<AccountAccessEntity> callback) {
        executorService.execute(() -> {
            AccountAccessEntity account = getByEmail(email);
            mainHandler.post(() -> callback.onResult(account));
        });
    }

    public void clearAll() {
        executorService.execute(this::clearAllSync);
    }

    public void clearAll(@Nullable Runnable onComplete) {
        executorService.execute(() -> {
            clearAllSync();
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }
}