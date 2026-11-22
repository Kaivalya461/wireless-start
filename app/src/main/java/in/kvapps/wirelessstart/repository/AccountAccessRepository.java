package in.kvapps.wirelessstart.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.kvapps.wirelessstart.dao.AccountAccessDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.model.AccountAccessEntity;

public class AccountAccessRepository {

    @FunctionalInterface
    public interface Callback<T> {
        void onResult(@Nullable T result);
    }

    private static volatile AccountAccessRepository instance;

    private final AccountAccessDao accountAccessDao;
    private final ExecutorService executorService;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public AccountAccessRepository(Context context) {
        Context appContext = context.getApplicationContext();
        AppDatabase db = AppDatabase.getInstance(appContext);
        this.accountAccessDao = db.accountAccessDao();
        this.executorService = Executors.newSingleThreadExecutor();
    }

    public static AccountAccessRepository getInstance(Context context) {
        if (instance == null) {
            synchronized (AccountAccessRepository.class) {
                if (instance == null) {
                    instance = new AccountAccessRepository(context);
                }
            }
        }
        return instance;
    }

    // --- Private Synchronous / Background-thread calls ---

    public AccountAccessEntity getActiveAccount() {
        return accountAccessDao.getActiveAccount();
    }

    private void upsertSync(AccountAccessEntity entity) {
        accountAccessDao.upsert(entity);
    }

    private void clearAllSync() {
        accountAccessDao.clearAll();
    }

    // --- Asynchronous / Off-main-thread helpers ---

    public void getActiveAccountAsync(@NonNull Callback<AccountAccessEntity> callback) {
        executorService.execute(() -> {
            AccountAccessEntity account = getActiveAccount();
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