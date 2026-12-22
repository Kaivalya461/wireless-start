package in.kvapps.wirelessstart.viewmodel;

import androidx.annotation.Nullable;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.Transformations;
import androidx.lifecycle.ViewModel;

import java.util.Collections;
import java.util.List;

import javax.inject.Inject;

import dagger.hilt.android.lifecycle.HiltViewModel;
import in.kvapps.wirelessstart.VehicleCommandLogActivity;
import in.kvapps.wirelessstart.model.CommandLogEntity;
import in.kvapps.wirelessstart.repository.CommandLogsRepository;
import in.kvapps.wirelessstart.shared.constant.Constants;

@HiltViewModel
public class VehicleCommandLogViewModel extends ViewModel {
    private final LiveData<List<CommandLogEntity>> logList;
    private final LiveData<Long> averageLastTenTimeTaken;
    private final CommandLogsRepository repository;
    @Nullable
    private final String macAddress;

    @Inject
    public VehicleCommandLogViewModel(SavedStateHandle savedStateHandle,
                                      CommandLogsRepository repository) {
        this.repository = repository;
        this.macAddress = savedStateHandle.get(VehicleCommandLogActivity.EXTRA_MAC_ADDRESS);
        if (macAddress != null) {
            this.logList = repository.getLogsForVehicle(macAddress);
        } else {
            this.logList = new MutableLiveData<>(Collections.emptyList());
        }

        this.averageLastTenTimeTaken = Transformations.map(this.logList, logs -> {
            if (logs == null || logs.isEmpty()) {
                return null;
            }
            long sum = 0L;
            int validCount = 0;
            for (CommandLogEntity log : logs) {
                if (log != null && Constants.COMMAND_SUCCESS.equals(log.getResult())) {
                    sum += log.getTimeTaken();
                    validCount++;
                    if (validCount == 10) {
                        break;
                    }
                }
            }
            return validCount > 0 ? sum / validCount : null;
        });
    }

    public LiveData<List<CommandLogEntity>> getLogList() {
        return logList;
    }

    public LiveData<Long> getAverageLastTenTimeTaken() {
        return averageLastTenTimeTaken;
    }

    public void clearLogs() {
        if (macAddress != null) {
            repository.clearLogsForVehicle(macAddress);
        }
    }
}