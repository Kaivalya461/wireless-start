package in.kvapps.wirelessstart.repository;

import android.content.Context;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.kvapps.wirelessstart.dao.AccountAccessDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.model.AccountAccessEntity;

public class AccountAccessRepository {

    private static volatile AccountAccessRepository instance;

    private final AccountAccessDao accountAccessDao;
    private final ExecutorService executorService;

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

    // --- Synchronous / Background-safe calls ---

    public AccountAccessEntity getActiveAccount() {
        return accountAccessDao.getActiveAccount();
    }

    public void upsertSync(AccountAccessEntity entity) {
        accountAccessDao.upsert(entity);
    }

    public void clearAllSync() {
        accountAccessDao.clearAll();
    }

    // --- Asynchronous / Off-main-thread helpers ---

    public void upsert(AccountAccessEntity entity) {
        executorService.execute(() -> accountAccessDao.upsert(entity));
    }

    public void upsert(AccountAccessEntity entity, Runnable onComplete) {
        executorService.execute(() -> {
            accountAccessDao.upsert(entity);
            if (onComplete != null) {
                onComplete.run();
            }
        });
    }

    public void clearAll() {
        executorService.execute(accountAccessDao::clearAll);
    }

    public void clearAll(Runnable onComplete) {
        executorService.execute(() -> {
            accountAccessDao.clearAll();
            if (onComplete != null) {
                onComplete.run();
            }
        });
    }
}