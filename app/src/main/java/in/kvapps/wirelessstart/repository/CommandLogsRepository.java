package in.kvapps.wirelessstart.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.dao.CommandLogDao;
import in.kvapps.wirelessstart.db.AppDatabase;
import in.kvapps.wirelessstart.model.CommandLogEntity;
import in.kvapps.wirelessstart.shared.constant.Constants;

@Singleton
public class CommandLogsRepository {

    @FunctionalInterface
    public interface Callback<T> {
        void onResult(@Nullable T result);
    }

    private static final long THIRTY_DAYS_IN_MILLIS = 30L * 24L * 60L * 60L * 1000L;

    private final CommandLogDao commandLogDao;
    private final ExecutorService dbExecutor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Inject
    public CommandLogsRepository(@ApplicationContext Context context) {
        AppDatabase db = AppDatabase.getInstance(context);
        this.commandLogDao = db.commandLogDao();
        this.dbExecutor = Executors.newSingleThreadExecutor();
    }

    public void insertCommandLogAsync(String macAddress,
                                      String command,
                                      String result,
                                      long timestamp,
                                      long timeTaken,
                                      @Nullable Callback<Long> onComplete) {
        CommandLogEntity log = new CommandLogEntity(macAddress, command, result, timestamp, timeTaken);
        dbExecutor.execute(() -> {
            long commandLogId = commandLogDao.insert(log);
            if (onComplete != null) {
                mainHandler.post(() -> onComplete.onResult(commandLogId));
            }
        });
    }

    public LiveData<List<CommandLogEntity>> getLogsForVehicle(String macAddress) {
        return commandLogDao.getLogsForVehicle(macAddress);
    }

    public void clearLogsForVehicle(String macAddress) {
        dbExecutor.execute(() -> commandLogDao.clearLogsForVehicle(macAddress));
    }

    public void clearLogsForVehicle(String macAddress, @Nullable Runnable onComplete) {
        dbExecutor.execute(() -> {
            commandLogDao.clearLogsForVehicle(macAddress);
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }

    /**
     * Automatically prunes/deletes command logs older than 30 days off the main thread.
     */
    public void pruneOldLogs() {
        long cutoffTimestamp = System.currentTimeMillis() - THIRTY_DAYS_IN_MILLIS;
        dbExecutor.execute(() -> commandLogDao.deleteLogsOlderThan(cutoffTimestamp));
    }

    /**
     * Synchronous lookup for background threads only.
     */
    @Nullable
    public CommandLogEntity getLatestSuccessfulLog(String macAddress) {
        return commandLogDao.getLatestSuccessfulLog(macAddress, Constants.COMMAND_SUCCESS);
    }

    /**
     * Asynchronous lookup that posts the result back on the main thread.
     */
    public void getLatestSuccessfulLogAsync(String macAddress, @NonNull Callback<CommandLogEntity> callback) {
        dbExecutor.execute(() -> {
            CommandLogEntity latest = getLatestSuccessfulLog(macAddress);
            mainHandler.post(() -> callback.onResult(latest));
        });
    }

    public void updateTimeTakenAsync(long logId, long timeTaken) {
        final long safeTimeTaken = Math.max(0L, timeTaken);
        dbExecutor.execute(() -> commandLogDao.updateTimeTakenById(logId, safeTimeTaken));
    }

    public void updateCommandLogAsync(long logId,
                                      @NonNull String command,
                                      @NonNull String result,
                                      long timeTaken,
                                      @Nullable Runnable onComplete) {
        final long safeTimeTaken = Math.max(0L, timeTaken);
        dbExecutor.execute(() -> {
            commandLogDao.updateCommandResultAndTimeById(logId, command, result, safeTimeTaken);
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }
}