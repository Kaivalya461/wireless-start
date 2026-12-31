package in.kvapps.wirelessstart.repository;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.inject.Inject;
import javax.inject.Singleton;

import dagger.hilt.android.qualifiers.ApplicationContext;
import in.kvapps.wirelessstart.db.VoltageDbHelper;
import in.kvapps.wirelessstart.model.VoltageEntry;

@Singleton
public class VoltageRepository {

    @FunctionalInterface
    public interface Callback<T> {
        void onResult(@Nullable T result);
    }

    private final VoltageDbHelper dbHelper;
    private final ExecutorService dbExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Inject
    public VoltageRepository(@ApplicationContext Context context) {
        this.dbHelper = new VoltageDbHelper(context.getApplicationContext());
    }

    private <T> void postResult(@Nullable Callback<T> callback, @Nullable T result) {
        if (callback == null) return;
        mainHandler.post(() -> callback.onResult(result));
    }

    public void insertReadingAsync(@NonNull String macAddress, long timestampMillis, float voltage) {
        dbExecutor.execute(() -> dbHelper.insertReading(macAddress, timestampMillis, voltage));
    }

    public void getTodayLogsAsync(@NonNull Callback<List<String>> callback) {
        dbExecutor.execute(() -> postResult(callback, dbHelper.getTodayLogs()));
    }

    public void deleteOldRecordsAsync(long cutoffMillis, @Nullable Runnable onComplete) {
        dbExecutor.execute(() -> {
            dbHelper.deleteOldRecords(cutoffMillis);
            if (onComplete != null) {
                mainHandler.post(onComplete);
            }
        });
    }

    public void insertReadingsAsync(@NonNull List<VoltageEntry> entries) {
        if (entries.isEmpty()) return;
        List<VoltageEntry> copy = new ArrayList<>(entries);
        dbExecutor.execute(() -> dbHelper.insertReadings(copy));
    }
}