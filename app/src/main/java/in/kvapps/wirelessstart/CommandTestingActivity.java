package in.kvapps.wirelessstart;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import javax.inject.Inject;

import dagger.hilt.android.AndroidEntryPoint;
import in.kvapps.wirelessstart.ble.BleDeviceSession;
import in.kvapps.wirelessstart.ble.BleManager;
import in.kvapps.wirelessstart.enums.AckStatus;
import in.kvapps.wirelessstart.enums.BleCommand;
import in.kvapps.wirelessstart.enums.BleResponseCommand;
import in.kvapps.wirelessstart.util.CommandTestingUtils;
import in.kvapps.wirelessstart.util.VehicleCloudSync;

@AndroidEntryPoint
public class CommandTestingActivity extends AppCompatActivity {
    private static final String TAG = "CommandTestingActivity";

    @Inject BleManager bleManager;

    private TextView txtTargetInfo;
    private TextView txtBleStatus;
    private TextView txtConsoleLog;
    private RecyclerView recyclerCommands;
    private CommandTestAdapter commandAdapter;

    @Nullable private String vehicleId;
    @Nullable private String vehicleName;
    @Nullable private String normalizedMac;
    private int activeRowPosition = RecyclerView.NO_POSITION;

    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private final BleManager.BleListener bleDataListener = (macAddress, rawData) -> {
        String incomingMac = VehicleCloudSync.normalizeMac(macAddress);
        if (normalizedMac != null && !normalizedMac.equals(incomingMac)) {
            return;
        }
        String decoded = rawData != null ? new String(rawData, StandardCharsets.UTF_8).trim() : "";
        String hex = formatHex(rawData);
        String summary = decoded.isEmpty() ? hex : decoded + " [" + hex + "]";

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            handleIncomingBleData(decoded, summary);
        });
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_command_testing);

        vehicleId = getIntent().getStringExtra(AccountAccessActivity.EXTRA_VEHICLE_ID);
        vehicleName = getIntent().getStringExtra(AccountAccessActivity.EXTRA_VEHICLE_NAME);
        String rawAddress = getIntent().getStringExtra(AccountAccessActivity.EXTRA_DEVICE_ADDRESS);
        normalizedMac = rawAddress != null ? VehicleCloudSync.normalizeMac(rawAddress) : null;

        ImageButton btnBack = findViewById(R.id.btn_back);
        Button btnClearLog = findViewById(R.id.btn_clear_log);
        txtTargetInfo = findViewById(R.id.txt_target_info);
        txtBleStatus = findViewById(R.id.txt_ble_status);
        txtConsoleLog = findViewById(R.id.txt_console_log);
        recyclerCommands = findViewById(R.id.recycler_commands);

        btnBack.setOnClickListener(v -> finish());
        btnClearLog.setOnClickListener(v -> txtConsoleLog.setText(""));

        String label = (vehicleName != null && !vehicleName.isEmpty())
                ? vehicleName + (normalizedMac != null ? " (" + normalizedMac + ")" : "")
                : (normalizedMac != null ? normalizedMac : "nRF52 Target");
        txtTargetInfo.setText(label);

        commandAdapter = new CommandTestAdapter(buildCommandRows(), this::sendCommandRow);
        recyclerCommands.setLayoutManager(new LinearLayoutManager(this));
        recyclerCommands.setAdapter(commandAdapter);

        refreshConnectionStatus();
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (bleManager != null) {
            bleManager.addListener(bleDataListener);
        }
        refreshConnectionStatus();
    }

    @Override
    protected void onStop() {
        if (bleManager != null) {
            bleManager.removeListener(bleDataListener);
        }
        super.onStop();
    }

    private void refreshConnectionStatus() {
        boolean connected = normalizedMac != null
                && bleManager != null
                && bleManager.isConnected(normalizedMac);
        setBleStatus(connected ? "Connected" : "Disconnected", connected);
    }

    private void handleIncomingBleData(@NonNull String decoded, @NonNull String summary) {
        int targetPos = activeRowPosition;
        CommandRow row = (targetPos != RecyclerView.NO_POSITION)
                ? commandAdapter.getItem(targetPos)
                : null;

        if (row == null) {
            appendLog("RX (unsolicited): " + summary, "RX");
            return;
        }

        BleResponseCommand expectedFollowUp = row.command.getFollowUpResponse();
        if (expectedFollowUp != BleResponseCommand.NONE) {
            if (expectedFollowUp.matches(decoded)) {
                row.followUpReceived = true;
                activeRowPosition = RecyclerView.NO_POSITION;
                onCommandResponse(targetPos, true, summary);
            } else {
                appendLog("RX (other while awaiting " + expectedFollowUp.getPrefix() + "): " + summary, "RX");
            }
            return;
        }

        if (!row.command.expectsAck()) {
            activeRowPosition = RecyclerView.NO_POSITION;
            onCommandResponse(targetPos, true, summary);
        } else {
            appendLog("RX (notification): " + summary, "RX");
        }
    }

    private void sendCommandRow(@NonNull CommandRow row, int position) {
        refreshConnectionStatus();
        if (normalizedMac == null || bleManager == null || !bleManager.isConnected(normalizedMac)) {
            row.statusText = "FAIL (OFFLINE)";
            row.lastResponse = "Target device is not connected";
            row.lastLatencyMs = -1L;
            row.isPassed = Boolean.FALSE;
            commandAdapter.notifyItemChanged(position);
            appendLog("Cannot send [" + row.command.name() + "]: device not connected", row.statusText);
            return;
        }

        BleDeviceSession session = bleManager.getSession(normalizedMac);
        if (session == null) {
            row.statusText = "FAIL (NO SESSION)";
            row.lastResponse = "Active BleDeviceSession not found";
            row.lastLatencyMs = -1L;
            row.isPassed = Boolean.FALSE;
            commandAdapter.notifyItemChanged(position);
            appendLog("No active BleDeviceSession for " + normalizedMac, row.statusText);
            return;
        }

        BleCommand resolved = BleCommand.resolve(row.payload);
        String hexId = String.format(Locale.US, "0x%02X", row.command.getCommandId() & 0xFF);
        byte[] payloadBytes = CommandTestingUtils.encodePayloadForCommand(row.command, row.payload);

        activeRowPosition = position;
        row.sentAtMs = System.currentTimeMillis();
        row.lastLatencyMs = -1L;
        row.followUpReceived = false;
        row.isPassed = null;

        row.statusText = "SENT (" + resolved.name() + ")";
        row.lastResponse = buildAwaitingMessage(row.command);
        commandAdapter.notifyItemChanged(position);
        appendLog(
                "TX [" + hexId + " / " + row.command.name() + "]: " + row.payload + " [" + formatHex(payloadBytes) + "]",
                row.statusText
        );

        session.sendCommandWithStatus(
                row.command.getCommandId(),
                payloadBytes,
                new BleDeviceSession.AckStatusCallback() {
                    @Override
                    public void onSuccess(AckStatus ackStatus) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            handleAckSuccess(position, row, ackStatus);
                        });
                    }

                    @Override
                    public void onFailure(AckStatus ackStatus) {
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            handleAckFailure(position, row, ackStatus);
                        });
                    }
                }
        );
    }

    private void handleAckSuccess(int position, @NonNull CommandRow row, @Nullable AckStatus ackStatus) {
        String statusLabel = ackStatus != null ? ackStatus.name() : "SUCCESS";
        BleResponseCommand expectedFollowUp = row.command.getFollowUpResponse();

        if (expectedFollowUp != BleResponseCommand.NONE) {
            if (row.followUpReceived) {
                appendLog("ACK [" + row.command.name() + "]: " + statusLabel + " (follow-up already received)", "PASS");
            } else {
                row.lastResponse = "ACK: " + statusLabel + " (awaiting " + expectedFollowUp.getPrefix() + ")";
                commandAdapter.notifyItemChanged(position);
                appendLog("ACK [" + row.command.name() + "]: " + statusLabel + ", awaiting " + expectedFollowUp.getPrefix(), row.statusText);
            }
            return;
        }

        activeRowPosition = RecyclerView.NO_POSITION;
        onCommandResponse(position, true, "ACK: " + statusLabel);
    }

    private void handleAckFailure(int position, @NonNull CommandRow row, @Nullable AckStatus ackStatus) {
        String codeInfo = ackStatus != null
                ? ackStatus.name() + " (0x" + Integer.toHexString(ackStatus.getCode() & 0xFF) + ")"
                : "FAILED/TIMEOUT";

        if (row.followUpReceived) {
            appendLog("ACK note [" + row.command.name() + "]: " + codeInfo + " (follow-up already received)", "PASS");
            return;
        }

        if (!row.command.expectsAck() && row.command.getFollowUpResponse() != BleResponseCommand.NONE) {
            appendLog("No ACK expected for [" + row.command.name() + "]; awaiting " + row.command.getFollowUpResponse().getPrefix(), row.statusText);
            return;
        }

        if (activeRowPosition == position) {
            activeRowPosition = RecyclerView.NO_POSITION;
        }
        onCommandResponse(position, false, "NACK/ERR: " + codeInfo);
    }

    @NonNull
    private static String buildAwaitingMessage(@NonNull BleCommand command) {
        BleResponseCommand followUp = command.getFollowUpResponse();
        if (command.expectsAck() && followUp != BleResponseCommand.NONE) {
            return "Awaiting ACK + " + followUp.getPrefix();
        }
        if (command.expectsAck()) {
            return "Awaiting nRF52 ACK...";
        }
        if (followUp != BleResponseCommand.NONE) {
            return "Awaiting " + followUp.getPrefix() + "...";
        }
        return "Sent";
    }

    public void onCommandResponse(int position, boolean success, @NonNull String responsePayload) {
        CommandRow row = commandAdapter.getItem(position);
        if (row == null) return;

        if (row.sentAtMs > 0L) {
            row.lastLatencyMs = System.currentTimeMillis() - row.sentAtMs;
        }
        row.isPassed = success;
        row.statusText = success ? "PASS" : "FAIL";
        row.lastResponse = responsePayload + (row.lastLatencyMs >= 0 ? " (" + row.lastLatencyMs + " ms)" : "");
        commandAdapter.notifyItemChanged(position);
        appendLog("RX [" + row.command.name() + "]: " + row.lastResponse, row.statusText);
    }

    private void setBleStatus(@NonNull String status, boolean connected) {
        txtBleStatus.setText(status);
        txtBleStatus.setTextColor(getColor(connected ? R.color.status_connected : R.color.status_disconnected));
    }

    private void appendLog(@NonNull String message, @NonNull String statusText) {
        String timestamp = timeFormat.format(new Date());
        String line = "[" + timestamp + "] [" + statusText + "] " + message;

        Log.d(TAG, line);

        String current = txtConsoleLog.getText().toString();
        txtConsoleLog.setText(current.isEmpty() ? line : current + "\n" + line);
    }

    private static String formatHex(@Nullable byte[] data) {
        if (data == null || data.length == 0) return "";
        StringBuilder sb = new StringBuilder(data.length * 3);
        for (int i = 0; i < data.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", data[i] & 0xFF));
        }
        return sb.toString();
    }

    private List<CommandRow> buildCommandRows() {
        long nowEpochSeconds = System.currentTimeMillis() / 1000L;
        long scheduledEpochSeconds = (System.currentTimeMillis() / 1000L) + 60L;

        List<CommandRow> rows = new ArrayList<>();
        rows.add(new CommandRow(BleCommand.TIME_SYNC, "TIME:" + nowEpochSeconds));
        rows.add(new CommandRow(BleCommand.GET_CONFIG, "GET_CONFIG"));
        rows.add(new CommandRow(BleCommand.UNLOCK, "UNLOCK"));
        rows.add(new CommandRow(BleCommand.GET_PWR_STATE, "GET_PWR_STATE"));
        rows.add(new CommandRow(BleCommand.GET_ALL_SLOTS, "GET_ALL_SLOTS"));
        rows.add(new CommandRow(BleCommand.SCHEDULED_RUN, String.valueOf(scheduledEpochSeconds)));
        rows.add(new CommandRow(BleCommand.GET_SCHEDULE, "GET_ENG_SCH"));
        return rows;
    }

    public static class CommandRow {
        public final BleCommand command;
        public String payload;
        public String statusText = "UNTESTED";
        public String lastResponse = "-";
        public long sentAtMs = -1L;
        public long lastLatencyMs = -1L;
        public boolean followUpReceived = false;
        @Nullable public Boolean isPassed = null;

        CommandRow(BleCommand command, String payload) {
            this.command = command;
            this.payload = payload;
        }
    }

    private interface OnSendCommandListener {
        void onSend(@NonNull CommandRow row, int position);
    }

    private static class CommandTestAdapter extends RecyclerView.Adapter<CommandTestAdapter.CommandViewHolder> {
        private final List<CommandRow> items;
        private final OnSendCommandListener sendListener;

        CommandTestAdapter(List<CommandRow> items, OnSendCommandListener sendListener) {
            this.items = items;
            this.sendListener = sendListener;
        }

        CommandRow getItem(int position) {
            return (position >= 0 && position < items.size()) ? items.get(position) : null;
        }

        @NonNull
        @Override
        public CommandViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_command_test, parent, false);
            return new CommandViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull CommandViewHolder holder, int position) {
            CommandRow row = items.get(position);
            String hexId = String.format(Locale.US, "0x%02X", row.command.getCommandId() & 0xFF);

            holder.txtCommandHeader.setText(hexId + "  •  " + row.command.getDisplayText());
            int statusColorRes;
            if (Boolean.TRUE.equals(row.isPassed)) {
                statusColorRes = R.color.success;
            } else if (Boolean.FALSE.equals(row.isPassed)) {
                statusColorRes = R.color.failure;
            } else {
                statusColorRes = R.color.accent_blue;
            }
            holder.txtStatus.setTextColor(holder.itemView.getContext().getColor(statusColorRes));
            holder.txtStatus.setText(row.statusText);
            holder.txtResponse.setText("Last RX: " + row.lastResponse);

            if (holder.edtPayload.getTag() instanceof android.text.TextWatcher) {
                holder.edtPayload.removeTextChangedListener((android.text.TextWatcher) holder.edtPayload.getTag());
            }
            holder.edtPayload.setText(row.payload);

            android.text.TextWatcher watcher = new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    row.payload = s.toString();
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            };
            holder.edtPayload.addTextChangedListener(watcher);
            holder.edtPayload.setTag(watcher);

            holder.btnSend.setOnClickListener(v -> {
                int adapterPos = holder.getBindingAdapterPosition();
                if (adapterPos != RecyclerView.NO_POSITION && sendListener != null) {
                    row.payload = holder.edtPayload.getText().toString();
                    sendListener.onSend(row, adapterPos);
                }
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class CommandViewHolder extends RecyclerView.ViewHolder {
            final TextView txtCommandHeader;
            final TextView txtStatus;
            final TextView txtResponse;
            final EditText edtPayload;
            final Button btnSend;

            CommandViewHolder(@NonNull View itemView) {
                super(itemView);
                txtCommandHeader = itemView.findViewById(R.id.txt_command_header);
                txtStatus = itemView.findViewById(R.id.txt_command_status);
                txtResponse = itemView.findViewById(R.id.txt_command_response);
                edtPayload = itemView.findViewById(R.id.edt_command_payload);
                btnSend = itemView.findViewById(R.id.btn_send_command);
            }
        }
    }
}