package in.kvapps.wirelessstart.repository;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

import javax.inject.Inject;
import javax.inject.Singleton;

// Maintains Vehicle Command Events -> START, STOP engine, LOCK/UNLOCK
@Singleton
public class CommandEventRepository {

    private final Set<CommandEventListener> listeners = new CopyOnWriteArraySet<>();

    public interface CommandEventListener {
        void onCommandEvent(@NonNull String macAddress,
                            @Nullable String command,
                            @Nullable String result);
    }

    @Inject
    public CommandEventRepository() {
    }

    public void addListener(@Nullable CommandEventListener listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(@Nullable CommandEventListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public void emitCommandEvent(@NonNull String macAddress,
                                 @Nullable String command,
                                 @Nullable String result) {
        if (macAddress == null || macAddress.trim().isEmpty()) {
            return;
        }

        for (CommandEventListener listener : listeners) {
            try {
                listener.onCommandEvent(macAddress, command, result);
            } catch (Exception ignored) {
            }
        }
    }
}