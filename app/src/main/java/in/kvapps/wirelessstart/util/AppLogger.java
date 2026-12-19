package in.kvapps.wirelessstart.util;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import in.kvapps.wirelessstart.db.VoltageDbHelper;

public class AppLogger {
    private static final String SOFT_RED = "#FF6B6B";
    private static final String SOFT_GOLD = "#F4D03F";
    private static final String LIGHT_BLUE = "#00E5FF";

    private static final List<String> ERROR_KEYWORDS = List.of("System Alert", "Failure", "Error", "Disconnected");
    private static final ExecutorService LOG_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final ThreadLocal<SimpleDateFormat> TIME_FORMATTER =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("HH:mm:ss", Locale.getDefault()));

    @Nullable
    private static VoltageDbHelper dbHelperInstance;

    @NonNull
    private static VoltageDbHelper getOrCreateDbHelper(@NonNull Context appContext) {
        if (dbHelperInstance == null) {
            dbHelperInstance = new VoltageDbHelper(appContext);
        }
        return dbHelperInstance;
    }

    public static void logToDatabaseAndLogcat(Context context, String tag, String message) {
        long currentTime = System.currentTimeMillis();
        SimpleDateFormat formatter = TIME_FORMATTER.get();
        String timeStamp = formatter != null
                ? formatter.format(new Date(currentTime))
                : new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(currentTime));

        // 1. Standard Logcat output immediately
        Log.d(tag, "[" + timeStamp + "] " + message);

        // 2. Persistent Database storage off the calling/main thread using a reused helper
        if (context == null) {
            return;
        }
        final Context appContext = context.getApplicationContext();
        LOG_EXECUTOR.execute(() -> {
            try {
                VoltageDbHelper helper = getOrCreateDbHelper(appContext);
                helper.insertLog(currentTime, message);
            } catch (Exception e) {
                Log.e(tag, "Failed to write log to database: " + e.getMessage());
                if (dbHelperInstance != null) {
                    try {
                        dbHelperInstance.close();
                    } catch (Exception ignored) {
                    }
                    dbHelperInstance = null;
                }
            }
        });
    }

    public static SpannableString formatLogLine(String logLine) {
        SpannableString spannableLine = new SpannableString(logLine);

        // Apply Soft Red for safety/errors/denied
        var isRedLogLine = ERROR_KEYWORDS.stream().anyMatch(logLine::contains);
        if (isRedLogLine) {
            spannableLine.setSpan(
                    new ForegroundColorSpan(Color.parseColor(SOFT_RED)),
                    0,
                    logLine.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
        }
        // Apply Soft Golden for Command Results
        else if (logLine.contains("TimeTaken")) {
            spannableLine.setSpan(
                    new ForegroundColorSpan(Color.parseColor(SOFT_GOLD)),
                    0,
                    logLine.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
        }
        // Apply Soft Blue for Ready status
        else if (logLine.contains("Ready")) {
            spannableLine.setSpan(
                    new ForegroundColorSpan(Color.parseColor(LIGHT_BLUE)),
                    0,
                    logLine.length(),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
        }

        return spannableLine;
    }
}